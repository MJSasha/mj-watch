package dev.mjwatch.designsystem

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.AppLanguage
import dev.mjwatch.core.appText

@Composable internal fun AppLanguageSetting(tv: Boolean) {
    val activity = LocalActivity.current ?: return
    var preference by remember(activity) { mutableStateOf(AppLanguage.preference(activity)) }
    val options = listOf(
        "" to appText(R.string.app_language_system),
        "en" to stringResource(R.string.app_language_english),
        "ru" to stringResource(R.string.app_language_russian)
    )
    val title = appText(R.string.app_language_title)
    var open by remember { mutableStateOf(false) }
    SettingsActionRow(Icons.Outlined.Language, title, options.firstOrNull { it.first == preference }?.second
        ?: options.first().second, tv) { open = true }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (language, label) ->
                    val selected = language == preference
                    PreferenceChoice(label, selected, tv, modifier = Modifier.tvDialogStartFocus(tv && selected)) {
                        open = false
                        preference = language
                        AppLanguage.set(activity, language)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.tvFocusRing(tv), onClick = { open = false }) {
                Text(appText(R.string.app_language_close))
            }
        },
    )
}
