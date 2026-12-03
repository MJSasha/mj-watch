package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import dev.mjwatch.core.Config
import dev.mjwatch.core.ManagedSearchProvider
import dev.mjwatch.core.ReleaseSearchMode
import dev.mjwatch.core.managed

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
        if (config.managed && config.releaseSearchMode == ReleaseSearchMode.Raw) {
            SettingsHint(appText(R.string.management_prowlarr_s_original_result_order_requires))
        }
    }
}

@Composable
internal fun ReleaseSearchProviderSettings(config: Config, tv: Boolean, onChange: (Config) -> Unit) {
    val directSearchProviders = mapOf(
        "auto" to appText(R.string.management_automatic), "jacred" to "JacRed", "torznab" to "Jackett / Torznab", "prowlarr" to "Prowlarr",
    )
    val managedSearchProviders = mapOf(
        ManagedSearchProvider.Default to appText(R.string.management_server_default),
        ManagedSearchProvider.JacRed to "JacRed",
        ManagedSearchProvider.Prowlarr to "Prowlarr",
    )
    val current = if (config.managed) managedSearchProviders.getValue(config.managedSearchProvider)
        else directSearchProviders.getValue(config.releaseApi)
    SettingsDisclosure(appText(R.string.management_search_provider), current, Icons.Outlined.Hub, tv) {
        Column(Modifier.selectableGroup()) {
            if (config.managed) managedSearchProviders.forEach { (provider, label) ->
                PreferenceChoice(label, config.managedSearchProvider == provider, tv) {
                    onChange(config.copy(managedSearchProvider = provider))
                }
            }
            else directSearchProviders.forEach { (provider, label) ->
                PreferenceChoice(label, config.releaseApi == provider, tv) {
                    if (config.releaseApi != provider) {
                        val paths = if ("prowlarr" in listOf(config.releaseApi, provider)) emptyMap() else config.torznabPaths
                        onChange(config.copy(releaseApi = provider, torznabPaths = paths))
                    }
                }
            }
        }
    }
}
