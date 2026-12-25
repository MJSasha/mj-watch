package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import dev.mjwatch.core.Config
import dev.mjwatch.core.ReleaseSearchMode

@Composable
internal fun ReleaseSearchLink(config: Config, model: WatchModel, tv: Boolean) {
    val mode = when (config.releaseSearchMode) {
        ReleaseSearchMode.Balanced -> R.string.management_balanced
        ReleaseSearchMode.Strict -> R.string.management_exact
        ReleaseSearchMode.Raw -> R.string.management_raw
    }
    SettingsActionRow(Icons.Outlined.Search, appText(R.string.watch_release_search), appText(mode), tv) {
        model.page("settings-search")
    }
}

@Composable
internal fun ReleaseSearchModeSettings(config: Config, tv: Boolean, focus: FocusRequester, onChange: (Config) -> Unit) {
    fun focusSelected(mode: ReleaseSearchMode) =
        if (tv && config.releaseSearchMode == mode) Modifier.focusRequester(focus) else Modifier
    SettingsCard(appText(R.string.management_search_mode), Icons.Outlined.Tune, tv) {
        Column(Modifier.selectableGroup()) {
            PreferenceChoice(appText(R.string.management_balanced), config.releaseSearchMode == ReleaseSearchMode.Balanced, tv,
                appText(R.string.management_searches_using_catalog_titles_and_shows), focusSelected(ReleaseSearchMode.Balanced)) {
                onChange(config.copy(releaseSearchMode = ReleaseSearchMode.Balanced))
            }
            PreferenceChoice(appText(R.string.management_exact), config.releaseSearchMode == ReleaseSearchMode.Strict, tv,
                appText(R.string.management_shows_matches_confirmed_by_year_season), focusSelected(ReleaseSearchMode.Strict)) {
                onChange(config.copy(releaseSearchMode = ReleaseSearchMode.Strict))
            }
            PreferenceChoice(appText(R.string.management_raw), config.releaseSearchMode == ReleaseSearchMode.Raw, tv,
                appText(R.string.management_sends_the_original_query_and_shows), focusSelected(ReleaseSearchMode.Raw)) {
                onChange(config.copy(releaseSearchMode = ReleaseSearchMode.Raw))
            }
        }
    }
}
