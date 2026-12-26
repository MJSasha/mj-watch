package dev.mjwatch.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.Config
import dev.mjwatch.core.ReleaseSearchMode
import dev.mjwatch.core.appText

internal fun ReleaseSearchMode.label() = appText(when (this) {
    ReleaseSearchMode.Balanced -> R.string.management_balanced
    ReleaseSearchMode.Strict -> R.string.management_exact
    ReleaseSearchMode.Raw -> R.string.management_raw
})

@Composable
internal fun ReleaseSearchLink(config: Config, model: WatchModel, tv: Boolean) {
    MenuRow(Icons.Outlined.Search, appText(R.string.watch_release_search), tv, detail = config.releaseSearchMode.label()) {
        model.page("settings-search")
    }
}

@Composable
internal fun ReleaseSearchModeSettings(config: Config, tv: Boolean, focus: FocusRequester, onChange: (Config) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MenuHeading(appText(R.string.management_search_mode))
        MenuGroup(tv) {
            Column(Modifier.selectableGroup()) {
                ReleaseSearchMode.entries.forEach { mode ->
                    val chosen = mode == config.releaseSearchMode
                    val description = when (mode) {
                        ReleaseSearchMode.Balanced -> R.string.management_searches_using_catalog_titles_and_shows
                        ReleaseSearchMode.Strict -> R.string.management_shows_matches_confirmed_by_year_season
                        ReleaseSearchMode.Raw -> R.string.management_sends_the_original_query_and_shows
                    }
                    MenuChoice(mode.label(), chosen, tv,
                        if (tv && chosen) Modifier.focusRequester(focus) else Modifier,
                        appText(description)) { onChange(config.copy(releaseSearchMode = mode)) }
                }
            }
        }
    }
}
