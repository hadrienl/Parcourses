package fr.parcourses.core.dictation

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContract

/**
 * Dictée du système (#166, §3.2, chemin 2) : c'est son activité qui enregistre, l'app ne reçoit que le texte. Les
 * libellés de la liste ne lui sont pas passés : une autre app, peut-être en ligne, les recevrait. Sortie : la phrase,
 * vide si rien n'a été compris, `null` si la personne a fermé la fenêtre.
 */
class SystemDictation : ActivityResultContract<Unit, String?>() {
    override fun createIntent(
        context: Context,
        input: Unit,
    ): Intent =
        recognitionIntent(FRENCH)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.dictation_system_prompt))

    override fun parseResult(
        resultCode: Int,
        intent: Intent?,
    ): String? =
        when (resultCode) {
            Activity.RESULT_CANCELED -> null
            else -> intent?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        }
}

internal const val FRENCH = "fr-FR"

/** Libellés passés au moteur : au-delà, l'intention pèserait sur la limite d'un échange entre processus. */
private const val MAX_BIASING_STRINGS = 100

/** Demande de reconnaissance commune à l'appareil et à la dictée du système : une seule phrase, en [language]. */
internal fun recognitionIntent(
    language: String,
    contextualStrings: List<String> = emptyList(),
): Intent {
    val intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && contextualStrings.isNotEmpty()) {
        intent.putStringArrayListExtra(
            RecognizerIntent.EXTRA_BIASING_STRINGS,
            ArrayList(contextualStrings.take(MAX_BIASING_STRINGS)),
        )
    }
    return intent
}
