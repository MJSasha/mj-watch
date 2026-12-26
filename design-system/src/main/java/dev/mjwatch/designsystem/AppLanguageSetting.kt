package dev.mjwatch.designsystem

import androidx.activity.compose.LocalActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.mjwatch.core.AppLanguage
import dev.mjwatch.core.appText

@Composable internal fun AppLanguageSetting(tv: Boolean) {
    val activity = LocalActivity.current ?: return
    var preference by remember(activity) { mutableStateOf(AppLanguage.preference(activity)) }
    val options = listOf(
        "" to appText(R.string.app_language_system),
        "ru" to stringResource(R.string.app_language_russian),
        "en" to stringResource(R.string.app_language_english)
    )
    SelectSetting(Icons.Outlined.Language, appText(R.string.app_language_title), tv, preference,
        options) { language ->
        preference = language
        AppLanguage.set(activity, language)
    }
}
