package fr.parcourses.core.designsystem

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import fr.parcourses.core.model.MenuImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Cache des photos privées, donné par l'app ; `null` (aperçus, tests, sans Supabase) : le repli est affiché. */
val LocalMenuImages = staticCompositionLocalOf<MenuImageCache?> { null }

/**
 * Photos privées des recettes (#182), rangées par compte et par variante : `<root>/<compte>/<empreinte>-thumb.webp`.
 * Même nom et mêmes règles qu'iOS : [purge] à la déconnexion, [reconcile] à la perte d'accès, 100 Mo au plus.
 *
 * [download] : octets d'un chemin du bucket pour un compte, `null` si le serveur refuse cette photo ; toute exception
 * est une panne passagère. [isClosed] : une déconnexion ou une suppression est en cours, aucun compte ne s'ouvre.
 */
@Suppress("TooManyFunctions") // une seule règle d'accès : chaque lecture et chaque écriture passe par le même verrou
class MenuImageCache(
    private val root: File,
    private val scope: CoroutineScope,
    private val isClosed: () -> Boolean = { false },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val maxBytes: Long = MAX_BYTES,
    private val download: suspend (path: String, account: String) -> ByteArray?,
) {
    enum class Variant(
        internal val file: String,
        /** Grand côté du fichier, en pixels. */
        internal val side: Int,
    ) {
        Thumb("thumb", THUMB_SIDE),
        Full("full", FULL_SIDE),
    }

    /** Change quand des photos affichées ne sont plus lisibles : compte fermé ou changé, accès perdu. */
    var generation by mutableIntStateOf(0)
        private set

    /** Photos téléchargées : une photo en échec se relit alors, sans nouvelle requête. */
    var arrivals by mutableIntStateOf(0)
        private set

    private val lock = Any()

    @Volatile
    private var account: String? = null

    /** Empreintes des recettes encore accessibles ; `null` avant la première réconciliation. */
    private var allowed: Set<String>? = null
    private val prefetches = mutableMapOf<String, Prefetch>()
    private val requests = ConcurrentHashMap<String, Mutex>()
    private val memory =
        object : LruCache<String, ImageBitmap>(MEMORY_BYTES) {
            override fun sizeOf(
                key: String,
                value: ImageBitmap,
            ) = value.width * value.height * BYTES_PER_PIXEL
        }

    /**
     * Ouvre le cache du compte [id] et efface celui des autres. `true` s'il vient d'être ouvert : l'appelant
     * réconcilie. [replaces] à faux : ne remplace pas un compte déjà ouvert.
     */
    suspend fun activate(
        id: String,
        replaces: Boolean = true,
    ): Boolean =
        withContext(io) {
            synchronized(lock) {
                val current = account
                val kept = id == current || (current != null && !replaces)
                if (kept || !id.isSafeName() || isClosed()) return@synchronized false
                forget()
                root
                    .listFiles()
                    .orEmpty()
                    .filter { it.name != id }
                    .forEach { it.deleteRecursively() }
                account = id
                true
            }
        }

    /** Efface tout, tous comptes confondus (déconnexion, suppression du compte). */
    fun purge() =
        synchronized(lock) {
            forget()
            check(!root.exists() || root.deleteRecursively()) { "Les photos des recettes n’ont pas pu être effacées." }
        }

    private fun forget() {
        prefetches.values.forEach { it.job?.cancel() }
        prefetches.clear()
        requests.clear()
        account = null
        allowed = null
        memory.evictAll()
        generation++
    }

    /** Photo déjà décodée, sans rien lire : la première image ne montre pas de place vide. */
    fun remembered(
        photo: MenuImage,
        variant: Variant,
        pixels: Int,
    ): ImageBitmap? = photo.hash?.let { memory.get(memoryKey(it, variant, sample(photo, variant, pixels))) }

    /** Photo d'au moins [pixels] de large, lue sur l'appareil, sinon téléchargée ; `null` en échec ou sans accès. */
    suspend fun image(
        photo: MenuImage,
        variant: Variant,
        pixels: Int,
    ): ImageBitmap? = read(photo, variant, pixels, fetches = true)

    /** Comme [image], sans jamais demander au serveur. */
    suspend fun stored(
        photo: MenuImage,
        variant: Variant,
        pixels: Int,
    ): ImageBitmap? = read(photo, variant, pixels, fetches = false)

    @Suppress("ReturnCount") // Mémoire, appareil, serveur : chaque niveau rend ce qu'il a.
    private suspend fun read(
        photo: MenuImage,
        variant: Variant,
        pixels: Int,
        fetches: Boolean,
    ): ImageBitmap? {
        val hash = photo.hash ?: return null
        val owner = account ?: return null
        remembered(photo, variant, pixels)?.let { return it }
        return withContext(io) {
            val file = file(owner, hash, variant)
            val bytes =
                bytes(file)
                    ?: (if (fetches) (fetch(owner, hash, variant) as? Fetch.Done)?.bytes else null)
                    ?: return@withContext null
            val sample = sample(photo, variant, pixels)
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
            synchronized(lock) {
                // Compte fermé ou accès perdu pendant la lecture : la photo n'est ni gardée ni montrée.
                if (account != owner || !isAllowed(hash)) return@withContext null
                if (image == null) file.delete() else memory.put(memoryKey(hash, variant, sample), image)
            }
            image
        }
    }

    /**
     * Après une lecture réussie des menus ou des recettes d'une liste : [hashes] sont les photos des recettes encore
     * accessibles à [id]. Les autres fichiers sont effacés.
     */
    suspend fun reconcile(
        id: String,
        hashes: Set<String>,
    ) = withContext(io) {
        synchronized(lock) {
            if (id != account) return@synchronized
            allowed = hashes
            // Accès perdu puis retrouvé : le préchargement devra repartir.
            prefetches.values.removeAll { prefetch ->
                (!hashes.containsAll(prefetch.hashes)).also { if (it) prefetch.job?.cancel() }
            }
            val files = directory(id).listFiles().orEmpty().filter { it.name.take(HASH_LENGTH) !in hashes }
            val images = memory.snapshot().keys.filter { it.take(HASH_LENGTH) !in hashes }
            files.forEach { it.delete() }
            images.forEach { memory.remove(it) }
            if (files.isNotEmpty() || images.isNotEmpty()) generation++
        }
    }

    /** Photo d'une recette encore accessible, à appeler sous [lock] ; toutes avant la première réconciliation. */
    private fun isAllowed(hash: String) = allowed?.contains(hash) != false

    /** Photos d'un instantané sur le point de s'afficher : gardées dès leur téléchargement, avant [reconcile]. */
    suspend fun expect(
        id: String,
        hashes: Set<String>,
    ) = withContext(io) {
        synchronized(lock) { if (id == account) allowed = allowed?.plus(hashes) }
    }

    /**
     * Télécharge d'avance les deux variantes de [photos], vignettes d'abord. [source] : menus, ou une liste ; une
     * nouvelle demande remplace la précédente de la même source. Rappelée souvent sans effet : une demande identique ne
     * repart qu'après une panne, une minute plus tard.
     */
    fun prefetch(
        source: String,
        photos: Collection<MenuImage>,
    ) {
        val hashes = photos.mapNotNull { it.hash }.toSet()
        synchronized(lock) {
            val owner = account ?: return
            val previous = prefetches[source]
            if (previous?.hashes == hashes && !previous.canRetry(now())) return
            previous?.job?.cancel()
            val prefetch = Prefetch(hashes)
            prefetches[source] = prefetch
            prefetch.job = scope.launch(io) { prefetch.run(owner) }
        }
    }

    private inner class Prefetch(
        val hashes: Set<String>,
    ) {
        var job: Job? = null

        /** Heure de la dernière panne ; `null` : en cours, ou tout est là. */
        @Volatile
        private var failedAt: Long? = null

        fun canRetry(at: Long) = failedAt?.let { at - it >= RETRY_MILLIS } == true

        suspend fun run(owner: String) {
            var failures = 0
            val files = Variant.entries.flatMap { variant -> hashes.map { it to variant } }
            for ((hash, variant) in files) {
                val missing = !file(owner, hash, variant).exists()
                if (missing && fetch(owner, hash, variant) == Fetch.Failed) failures++
                // Réseau coupé : le reste attendra la prochaine demande.
                if (failures >= MAX_FAILURES) break
            }
            if (failures > 0) failedAt = now()
        }
    }

    private sealed interface Fetch {
        class Done(
            val bytes: ByteArray,
        ) : Fetch

        /** Refusée par le serveur, ou compte fermé entre-temps : inutile d'insister. */
        data object Refused : Fetch

        data object Failed : Fetch
    }

    /** Une seule requête à la fois par fichier : l'écran attend celle du préchargement au lieu de la doubler. */
    private suspend fun fetch(
        owner: String,
        hash: String,
        variant: Variant,
    ): Fetch {
        val file = file(owner, hash, variant)
        return requests.getOrPut(file.name) { Mutex() }.withLock {
            bytes(file)?.let { return@withLock Fetch.Done(it) }
            if (!synchronized(lock) { isAllowed(hash) }) return@withLock Fetch.Refused
            try {
                val bytes = download("${hash.take(2)}/$hash/${variant.file}.webp", owner)
                if (bytes == null || !store(owner, hash, file, bytes)) Fetch.Refused else Fetch.Done(bytes)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception,
            ) {
                Fetch.Failed
            }
        }
    }

    /** Range les octets reçus ; faux s'ils ne sont pas une image, ou si l'accès a été perdu pendant la requête. */
    private fun store(
        owner: String,
        hash: String,
        file: File,
        bytes: ByteArray,
    ): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return synchronized(lock) {
            val readable = bounds.outWidth > 0 && account == owner && isAllowed(hash)
            if (readable && write(file, bytes)) {
                trim(directory(owner))
                arrivals++
            }
            readable
        }
    }

    /** Écriture atomique ; stockage plein : la photo s'affiche sans être gardée. */
    private fun write(
        file: File,
        bytes: ByteArray,
    ): Boolean {
        val partial = File(file.parentFile, "${file.name}.tmp")
        return try {
            file.parentFile?.mkdirs()
            partial.writeBytes(bytes)
            partial.setLastModified(now())
            partial.renameTo(file)
        } catch (_: IOException) {
            partial.delete()
            false
        }
    }

    /** Au-delà de la limite, les moins récemment vues partent d'abord. */
    private fun trim(directory: File) {
        val files = directory.listFiles().orEmpty()
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        // Dates lues une fois : une photo affichée pendant le tri change la sienne.
        for ((file, _) in files.map { it to it.lastModified() }.sortedBy { it.second }) {
            if (total <= maxBytes) return
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    private fun bytes(file: File): ByteArray? =
        try {
            file.takeIf { it.exists() }?.readBytes()?.also { file.setLastModified(now()) }
        } catch (_: IOException) {
            null
        }

    private fun directory(owner: String) = File(root, owner)

    private fun file(
        owner: String,
        hash: String,
        variant: Variant,
    ) = File(directory(owner), "$hash-${variant.file}.webp")

    private fun memoryKey(
        hash: String,
        variant: Variant,
        sample: Int,
    ) = "$hash-${variant.file}@$sample"

    /** Puissance de 2 la plus grande qui garde au moins [pixels] de large. */
    private fun sample(
        photo: MenuImage,
        variant: Variant,
        pixels: Int,
    ): Int {
        val longest = maxOf(photo.width, photo.height)
        val width =
            if (variant == Variant.Thumb || longest <= variant.side) {
                if (variant == Variant.Thumb) variant.side else photo.width
            } else {
                photo.width * variant.side / longest
            }
        var sample = 1
        while (width / (sample * 2) >= pixels.coerceAtLeast(1)) sample *= 2
        return sample
    }

    // Identifiant de compte : un UUID ; tout autre nom (séparateur, « .. ») est refusé.
    private fun String.isSafeName() = isNotEmpty() && all { it.isLetterOrDigit() || it == '-' }

    companion object {
        private const val THUMB_SIDE = 256
        private const val FULL_SIDE = 1280
        private const val MAX_BYTES = 100_000_000L

        // Une grande photo pèse 4,4 Mo décodée, une vignette 256 Ko : une recette et un écran de vignettes.
        private const val MEMORY_BYTES = 24 * 1024 * 1024
        private const val BYTES_PER_PIXEL = 4
        private const val HASH_LENGTH = 64
        private const val MAX_FAILURES = 3
        internal const val RETRY_MILLIS = 60_000L
    }
}
