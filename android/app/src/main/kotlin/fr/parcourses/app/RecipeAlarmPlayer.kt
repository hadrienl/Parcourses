package fr.parcourses.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/** Son et vibration d'une alarme, remplacés dans les tests. */
internal interface RecipeAlarmPlaying {
    fun start(sound: RecipeAlarmSound)

    fun stop()
}

/**
 * Sonnerie en boucle sur le volume des alarmes (#308) : elle joue en mode silencieux. Pendant un appel, la vibration
 * seule, puis le son une fois l'appel fini. Volume des alarmes à zéro : vibration seule aussi.
 */
internal class RecipeAlarmPlayer(
    private val context: Context,
    /** Faux pour l'écoute dans les réglages. */
    private val vibrates: Boolean = true,
    /** Écoute interrompue sans qu'on l'ait demandé. */
    private val onSilenced: () -> Unit = {},
) : RecipeAlarmPlaying {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes =
        AudioAttributes
            .Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    private val focus =
        AudioFocusRequest
            .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener(::onFocusChange)
            .build()
    private var player: MediaPlayer? = null
    private var active = false
    private var sound = RecipeAlarmDefaults.sound
    private var retriesFocus = true
    private var retriesSound = true
    private val handler = Handler(Looper.getMainLooper())

    /** Sonnerie d'appel comprise. */
    private val inCall get() = audio.mode != AudioManager.MODE_NORMAL

    override fun start(sound: RecipeAlarmSound) {
        if (active) return
        active = true
        this.sound = sound
        retriesFocus = true
        retriesSound = true
        if (vibrates) vibrate()
        val granted = audio.requestAudioFocus(focus)
        // Refusé sans appel en cours : une alarme sonne quand même.
        if (granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED || !inCall) {
            play()
        } else if (!vibrates) {
            interrupt()
        }
    }

    override fun stop() {
        if (!active) return
        active = false
        handler.removeCallbacksAndMessages(null)
        silence()
        audio.abandonAudioFocusRequest(focus)
        if (vibrates) vibrator().cancel()
    }

    private fun interrupt() {
        stop()
        onSilenced()
    }

    private fun onFocusChange(change: Int) {
        if (!active) return
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                play()
            }

            // Une autre app lance de la musique : l'alarme continue, et redemande la main une fois pour être encore
            // prévenue d'un appel. L'écoute des réglages, elle, se tait.
            AudioManager.AUDIOFOCUS_LOSS -> {
                if (!vibrates) {
                    interrupt()
                } else if (retriesFocus) {
                    retriesFocus = false
                    audio.requestAudioFocus(focus)
                }
            }

            // Seul un appel fait taire l'alarme ; il est parfois annoncé juste après la perte. L'écoute ne reprend pas.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (!vibrates) {
                    interrupt()
                } else {
                    silenceInCall()
                    handler.postDelayed(::silenceInCall, CALL_DELAY_MILLIS)
                }
            }
        }
    }

    private fun silenceInCall() {
        if (inCall) silence()
    }

    private fun silence() {
        player?.release()
        player = null
    }

    /** Préparé hors du fil principal ; un son illisible laisse la vibration. */
    private fun play() {
        if (player != null) return
        val next = MediaPlayer()
        player = next
        runCatching {
            next.setAudioAttributes(attributes)
            context.resources.openRawResourceFd(sound.file).use(next::setDataSource)
            next.isLooping = true
            next.setOnPreparedListener { if (player === it) it.start() }
            next.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "Sonnerie interrompue ($what, $extra)")
                silence()
                if (retriesSound) {
                    retriesSound = false
                    play()
                } else if (!vibrates) {
                    interrupt()
                }
                true
            }
            next.prepareAsync()
        }.onFailure {
            Log.w(TAG, "Sonnerie impossible", it)
            next.release()
            player = null
            if (!vibrates) interrupt()
        }
    }

    private fun vibrate() {
        val effect = VibrationEffect.createWaveform(PATTERN, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator().vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION") // seule façon de vibrer comme une alarme avant Android 13
            vibrator().vibrate(effect, attributes)
        }
    }

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }

    private companion object {
        const val TAG = "RecipeAlarm"
        const val CALL_DELAY_MILLIS = 1_000L
        val PATTERN = longArrayOf(0, 700, 800)
    }
}
