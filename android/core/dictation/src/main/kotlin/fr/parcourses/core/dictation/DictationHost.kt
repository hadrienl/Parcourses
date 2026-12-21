package fr.parcourses.core.dictation

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import fr.parcourses.core.data.AnalyzedEntry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Panneau de dictée posé sur un écran (#166), avec les demandes que seule une activité peut faire. Non modal : la liste
 * derrière lui se fait défiler et cocher (maquette #262).
 *
 * [blocked] : une autre feuille ou une erreur s'ouvre, ou la liste ne se modifie plus ; la dictée se ferme, rien n'est
 * ajouté. [onAdd] écrit les articles relus et rend leur nombre.
 */
@Composable
fun DictationHost(
    dictation: ScreenDictation,
    blocked: Boolean,
    onAdd: suspend (List<AnalyzedEntry>) -> Int,
) {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = dictation.model
    val isVisible = model != null && model.isPresented && !model.isClosed

    LaunchedEffect(blocked, model) { if (blocked) dictation.cancel() }
    // L'écran s'en va (partage, courses, retour) : le micro est rendu. Une rotation, elle, garde l'écoute.
    DisposableEffect(dictation, activity) {
        onDispose { if (activity?.isChangingConfigurations != true) dictation.cancel() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model?.enterForeground() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) model?.enterBackground()
    }
    // Micro autorisé dans les réglages : le panneau a fini son travail. Le micro ne s'ouvre qu'à un toucher.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (model?.phase == DictationModel.Phase.Denied && context.isMicrophoneGranted()) dictation.cancel()
    }
    DictationRequests(dictation)
    if (model != null) DictationHaptics(model)

    BackHandler(enabled = isVisible) { dictation.cancel() }

    // Gardé pendant la sortie : le panneau glisse avec son contenu.
    var shown by remember { mutableStateOf<DictationModel?>(null) }
    if (isVisible) shown = model
    var added by remember { mutableIntStateOf(0) }
    val currentOnAdd by rememberUpdatedState(onAdd)

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val screenHeight = maxHeight
        AnimatedVisibility(
            visible = isVisible,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            shown?.let { panel ->
                // Un panneau par écoute : un glissement ne décale pas le suivant.
                key(panel) {
                    DictationPanel(
                        model = panel,
                        screenHeight = screenHeight,
                        onAdd = {
                            val entries = panel.confirm()
                            if (entries.isNotEmpty()) {
                                // Sans attendre : l'écriture part même si l'écran disparaît aussitôt.
                                scope.launch(start = CoroutineStart.UNDISPATCHED) { added = currentOnAdd(entries) }
                            }
                        },
                        onKeyboard = dictation::openKeyboard,
                        onSettings = { context.openAppSettings() },
                    )
                }
            }
        }
    }
    AddedAnnouncement(added) { added = 0 }
}

/** « 3 articles ajoutés » : une seule annonce polie à la fin (§6.2), sans rien montrer. */
@Composable
private fun AddedAnnouncement(
    count: Int,
    onRead: () -> Unit,
) {
    val text = if (count > 0) pluralStringResource(R.plurals.dictation_added, count, count) else null
    LaunchedEffect(count) {
        if (count > 0) {
            delay(ANNOUNCEMENT_MS)
            onRead()
        }
    }
    Box(
        Modifier.size(1.dp).semantics {
            liveRegion = LiveRegionMode.Polite
            if (text != null) contentDescription = text
        },
    )
}

/** Le début de l'écoute se sent, comme sur iOS ; « Je n'ai rien entendu » aussi. */
@Composable
private fun DictationHaptics(model: DictationModel) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(model, model.phase) {
        when (model.phase) {
            DictationModel.Phase.Listening -> haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
            DictationModel.Phase.NothingHeard -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
            else -> Unit
        }
    }
}

/** Autorisation du micro et dictée du système. Une réponse reçue après une rotation va à l'écoute gardée. */
@Composable
private fun DictationRequests(dictation: ScreenDictation) {
    val activity = LocalActivity.current
    val microphone =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            dictation.model?.answerMicrophone(if (granted) MicrophoneAnswer.Granted else MicrophoneAnswer.Denied)
        }
    val system =
        rememberLauncherForActivityResult(SystemDictation()) { dictation.model?.answerSystemDialog(it) }
    val model = dictation.model
    LaunchedEffect(model) {
        model?.requests?.collect { request ->
            when (request) {
                is DictationRequest.Microphone -> {
                    if (!request.explained && activity?.hasRefusedMicrophoneOnce() == true) {
                        model.answerMicrophone(MicrophoneAnswer.NeedsExplanation)
                    } else {
                        microphone.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }

                is DictationRequest.SystemDialog -> {
                    try {
                        system.launch(Unit)
                    } catch (ignored: ActivityNotFoundException) {
                        // App de dictée retirée entre-temps : rien compris, le clavier reste.
                        model.answerSystemDialog("")
                    }
                }
            }
        }
    }
}

private fun Activity.hasRefusedMicrophoneOnce(): Boolean =
    ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)

private fun Context.isMicrophoneGranted(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** Page des réglages de l'app. Un appareil sans cette page ne fait pas planter l'écran : le clavier reste. */
private fun Context.openAppSettings() {
    val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(intent)
    } catch (ignored: ActivityNotFoundException) {
        // Rien à ouvrir.
    }
}

private const val ANNOUNCEMENT_MS = 2_000L
