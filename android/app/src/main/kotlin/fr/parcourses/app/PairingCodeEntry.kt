package fr.parcourses.app

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization

/** Saisie du code court affiché par la page de connexion (#158, lot 2). */
@Composable
internal fun PairingCodeEntry(submit: (PairingSecret) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val code = AgentConnection.pairingCode(text)
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text("Code à 8 caractères") },
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
        modifier = Modifier.testTag("pairingCodeField"),
    )
    AgentNote("Le code est affiché par la page de connexion ouverte par votre agent.")
    Button(
        onClick = { code?.let { submit(PairingSecret(null, it)) } },
        enabled = code != null,
        modifier = Modifier.testTag("pairingCodeSubmit"),
    ) { Text("Continuer") }
}
