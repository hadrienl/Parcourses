package fr.parcourses.app

import android.media.AudioAttributes
import android.media.AudioManager
import android.view.SurfaceHolder
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.parcourses.core.designsystem.KitchenTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Vidéo de [client] en plein écran, ouverte par un appui (#385), avec les commandes du système. Une page et non une
 * boîte de dialogue : les commandes d'Android s'y afficheraient dessous. [onFailed] : vidéo illisible, ou toujours pas
 * prête après [VIDEO_WAIT_MS] ; la page de l'agent le dit et garde son pas à pas.
 */
@Composable
internal fun AgentVideoScreen(
    client: AgentClient,
    video: AgentVideo,
    onClose: () -> Unit,
    onFailed: () -> Unit,
    player: @Composable (AgentVideo, String, (Boolean) -> Unit, () -> Unit) -> Unit = { shown, label, ready, failed ->
        SystemVideo(shown, label, ready, failed)
    },
) = KitchenTheme {
    LightSystemBarIcons()
    var ready by remember { mutableStateOf(false) }
    val failed by rememberUpdatedState(onFailed)
    // Suivi hors composition : Android la fige dès que l'activité s'arrête.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ready, lifecycle) {
        if (!ready) waitForVideo(lifecycle.currentStateFlow) { failed() }
    }
    val picture: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier, Alignment.Center) {
            Box(Modifier.aspectRatio(VIDEO_RATIO).testTag(TAG_AGENTS_VIDEO_PLAYER)) {
                player(
                    video,
                    "Vidéo sans paroles : connecter ${client.title} à Parcourses",
                    { ready = it },
                ) {
                    failed()
                }
            }
            if (!ready) CircularProgressIndicator(color = Color.White)
        }
    }
    Column(Modifier.fillMaxSize().background(playerBackground).windowInsetsPadding(WindowInsets.safeDrawing)) {
        PlayerBar(client.title, onClose)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    picture(Modifier.weight(1f))
                    PlayerNote(client.title, Modifier.weight(1f))
                }
            } else {
                // La phrase garde sa place, même en très grand texte ; la vidéo prend le reste.
                val noteHeight = maxHeight * NOTE_SHARE
                Column {
                    picture(Modifier.weight(1f).fillMaxWidth())
                    PlayerNote(client.title, Modifier.fillMaxWidth().heightIn(max = noteHeight))
                }
            }
        }
    }
}

/**
 * Appelle [onTimeout] après [VIDEO_WAIT_MS] passées à l'écran. En arrière-plan, la vidéo ne peut pas se préparer :
 * l'attente s'arrête, et reprend du début au retour.
 */
internal suspend fun waitForVideo(
    states: Flow<Lifecycle.State>,
    onTimeout: () -> Unit,
) = states
    .map { it.isAtLeast(Lifecycle.State.STARTED) }
    .distinctUntilChanged()
    .collectLatest { shown ->
        if (shown) {
            delay(VIDEO_WAIT_MS)
            onTimeout()
        }
    }

@Composable
private fun PlayerBar(
    title: String,
    onClose: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().padding(4.dp),
    Arrangement.spacedBy(4.dp),
    Alignment.CenterVertically,
) {
    IconButton(onClick = onClose, modifier = Modifier.testTag(TAG_AGENTS_VIDEO_CLOSE)) {
        Icon(Icons.Filled.Close, contentDescription = "Fermer la vidéo", tint = Color.White)
    }
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        color = Color.White,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun PlayerNote(
    agent: String,
    modifier: Modifier,
) = Text(
    "Les écrans de $agent peuvent avoir changé. Le pas à pas écrit est sur la page précédente.",
    style = MaterialTheme.typography.bodyMedium,
    color = playerText,
    modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
)

/**
 * Lecteur d'Android. Il ne demande jamais le son, pour ne pas couper la musique du téléphone ; sa propre musique se
 * tait quand [startsSilent].
 */
@Composable
private fun SystemVideo(
    video: AgentVideo,
    description: String,
    onReady: (Boolean) -> Unit,
    onFailed: () -> Unit,
) {
    val activity = LocalActivity.current
    val ready by rememberUpdatedState(onReady)
    val failed by rememberUpdatedState(onFailed)
    // L'appui qui a ouvert la page lance la lecture. Après un passage en arrière-plan, elle attend un nouvel appui.
    var plays by rememberSaveable { mutableStateOf(true) }
    var position by rememberSaveable { mutableIntStateOf(0) }
    var prepared by remember { mutableStateOf(false) }
    // Choisi une fois, et gardé après une rotation : la musique entendue pourrait alors être celle de la vidéo.
    var silent by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) silent = null
    }
    val views = remember { arrayOfNulls<VideoView>(1) }
    val controls = remember { arrayOfNulls<MediaController>(1) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        controls[0]?.hide()
        val view = views[0] ?: return@LifecycleEventEffect
        // Pas encore prête : ni lecture ni position à retenir, l'appui reste à honorer après une rotation.
        plays = (if (prepared) view.isPlaying else plays) && activity?.isChangingConfigurations == true
        // Vidéo finie : elle reprendra du début.
        if (prepared) position = view.currentPosition.takeIf { it < view.duration - VIDEO_END_MS } ?: 0
        view.pause()
    }
    AndroidView(
        factory = { context ->
            VideoView(context).apply {
                views[0] = this
                contentDescription = description
                setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE)
                val controller = MediaController(context).also { controls[0] = it }
                setMediaController(controller)
                // Sans sa surface, la vidéo est libérée ; elle se recharge au retour.
                holder.addCallback(
                    object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Unit

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int,
                        ) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            prepared = false
                            ready(false)
                        }
                    },
                )
                setOnPreparedListener {
                    val muted = silent ?: context.getSystemService(AudioManager::class.java).startsSilent
                    silent = muted
                    if (muted) it.setVolume(0f, 0f)
                    prepared = true
                    ready(true)
                    if (position > 0) seekTo(position)
                    if (plays) start() else controller.show(0)
                }
                setOnCompletionListener { controller.show(0) }
                // Vrai : Android n'affiche pas sa propre alerte.
                setOnErrorListener { _, _, _ ->
                    controller.hide()
                    failed()
                    true
                }
                setVideoURI(video.url.toUri())
            }
        },
        modifier = Modifier.fillMaxSize(),
        onRelease = {
            controls[0]?.hide()
            it.stopPlayback()
        },
    )
}

/**
 * Un autre son est en cours, ou le téléphone est en silencieux ou en vibreur. `isMusicActive` ne suit que la musique :
 * une alarme, dont celle d'un minuteur de recette, et un appel se cherchent à part.
 */
internal val AudioManager.startsSilent: Boolean
    get() =
        isMusicActive ||
            ringerMode != AudioManager.RINGER_MODE_NORMAL ||
            mode != AudioManager.MODE_NORMAL ||
            activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }

/** Fond sombre dans les deux thèmes : icônes du système claires le temps de la vidéo. */
@Composable
private fun LightSystemBarIcons() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val status = bars.isAppearanceLightStatusBars
        val navigation = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = status
            bars.isAppearanceLightNavigationBars = navigation
        }
    }
}

/** Au-delà, la vidéo est dite illisible : un serveur muet ne laisse pas un écran noir. */
internal const val VIDEO_WAIT_MS = 20_000L

/** Marge en deçà de laquelle la vidéo compte comme finie. */
private const val VIDEO_END_MS = 500

/** 720 × 900. */
private const val VIDEO_RATIO = 0.8f

/** Part de la hauteur laissée à la phrase, au plus. */
private const val NOTE_SHARE = 0.35f
private val playerBackground = Color(0xFF140E0A)
private val playerText = Color(0xFFEADFCF)

internal const val TAG_AGENTS_VIDEO_PLAYER = "agentsVideoPlayer"
internal const val TAG_AGENTS_VIDEO_CLOSE = "agentsVideoClose"
