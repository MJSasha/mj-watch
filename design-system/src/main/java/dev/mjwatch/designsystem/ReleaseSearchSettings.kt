package dev.mjwatch.designsystem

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
    SettingsCard("Режим поиска", Icons.Outlined.Tune, tv) {
        Column(Modifier.selectableGroup()) {
            PreferenceChoice("Сбалансированный", config.releaseSearchMode == ReleaseSearchMode.Balanced, tv,
                "Ищет по названиям из каталога. Уверенные совпадения идут первыми.", focusSelected(ReleaseSearchMode.Balanced)) {
                onChange(config.copy(releaseSearchMode = ReleaseSearchMode.Balanced))
            }
            PreferenceChoice("Точный", config.releaseSearchMode == ReleaseSearchMode.Strict, tv,
                "Показывает совпадения с подтверждением по году, сезону или серии.", focusSelected(ReleaseSearchMode.Strict)) {
                onChange(config.copy(releaseSearchMode = ReleaseSearchMode.Strict))
            }
            PreferenceChoice("Без обработки", config.releaseSearchMode == ReleaseSearchMode.Raw, tv,
                "Отправляет исходный запрос и показывает выдачу поисковика.", focusSelected(ReleaseSearchMode.Raw)) {
                onChange(config.copy(releaseSearchMode = ReleaseSearchMode.Raw))
            }
        }
        if (config.managed && config.releaseSearchMode == ReleaseSearchMode.Raw) {
            SettingsHint("Для исходного порядка Prowlarr нужен сервер MJWatch 0.1.32 или новее.")
        }
    }
}

private val directSearchProviders = mapOf(
    "auto" to "Автоматически", "jacred" to "JacRed", "torznab" to "Jackett / Torznab", "prowlarr" to "Prowlarr",
)
private val managedSearchProviders = mapOf(
    ManagedSearchProvider.Default to "По умолчанию на сервере",
    ManagedSearchProvider.JacRed to "JacRed",
    ManagedSearchProvider.Prowlarr to "Prowlarr",
)

@Composable
internal fun ReleaseSearchProviderSettings(config: Config, tv: Boolean, onChange: (Config) -> Unit) {
    val current = if (config.managed) managedSearchProviders.getValue(config.managedSearchProvider)
        else directSearchProviders.getValue(config.releaseApi)
    SettingsDisclosure("Поисковик", current, Icons.Outlined.Hub, tv) {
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
