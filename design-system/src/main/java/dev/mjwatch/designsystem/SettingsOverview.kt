package dev.mjwatch.designsystem

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.appText
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mjwatch.core.ReleaseSearchMode
import dev.mjwatch.core.Settings
import dev.mjwatch.core.historyEnabled
import dev.mjwatch.core.profileKey
import dev.mjwatch.playback.VideoBackdropPreferences
import kotlinx.coroutines.launch

@Composable
internal fun SettingsOverview(
    s: WatchState, model: WatchModel, tv: Boolean, sectionFocus: FocusRequester, onExit: () -> Unit,
) {
    val titles = listOf(
        if (s.config.historyEnabled) R.string.management_account else R.string.watch_connections,
        R.string.menu_playback, R.string.watch_appearance, if (tv) R.string.watch_about else R.string.watch_app,
    )
    var selected by rememberSaveable(s.config.profileKey) { mutableIntStateOf(0) }
    val clearance = LocalFloatingNavigationClearance.current
    BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = if (clearance > 0.dp) clearance + 14.dp else 0.dp)) {
        val scale = LocalDensity.current.fontScale
        val split = tv || (maxWidth >= 720.dp && maxWidth / scale >= 700.dp)
        val list = rememberLazyListState()
        // Keep the last visible category when crossing the tablet breakpoint.
        LaunchedEffect(split) {
            if (!split) {
                if (list.firstVisibleItemIndex != selected) list.scrollToItem(selected)
                snapshotFlow { list.firstVisibleItemIndex }.collect { selected = it.coerceAtMost(titles.lastIndex) }
            }
        }
        val panel = remember { FocusRequester() }
        val section: @Composable (Int) -> Unit = { index ->
            when (index) {
                0 -> if (s.config.historyEnabled) AccountLinks(s, model, tv) else MenuGroup(tv) {
                    MenuRow(Icons.Outlined.Cloud, appText(R.string.watch_mjwatch_server), tv,
                        detail = appText(R.string.management_how_to_connect)) { model.page("connection-choice") }
                }
                1 -> PlaybackMenu(s, tv, model, panel)
                2 -> AppearanceMenu(s, tv)
                else -> AppMenu(s, tv, model)
            }
        }
        if (!split) {
            BoundedPane(true, maxWidth = 590.dp) {
                LazyColumn(Modifier.fillMaxWidth().testTag("settings-list"), state = list,
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp)) {
                    items(titles.size, key = { titles[it] }) { i ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (i != 0) MenuHeading(appText(titles[i]))
                            section(i)
                        }
                    }
                    item { CloseAppRow(false, onExit) }
                }
            }
        } else {
            Row(Modifier.fillMaxSize().padding(top = if (tv) 20.dp else 24.dp),
                horizontalArrangement = Arrangement.spacedBy(if (tv) tvUnit(46f) else 32.dp)) {
                Column(Modifier.width(if (tv) tvUnit(302f) else 246.dp)
                    .verticalScroll(rememberScrollState()).focusProperties {
                        onEnter = { if (tv && requestedFocusDirection == FocusDirection.Left) sectionFocus.requestFocus() }
                    }.focusGroup(), verticalArrangement = Arrangement.spacedBy(if (tv) 10.dp else 6.dp)) {
                    titles.forEachIndexed { i, title ->
                        val active = selected == i
                        val colors = MaterialTheme.colorScheme
                        val shape = RoundedCornerShape(16.dp)
                        val focus = if (active) Modifier.focusRequester(sectionFocus) else Modifier
                        Row(Modifier.fillMaxWidth().then(focus).focusProperties { right = panel }
                            .onFocusChanged { if (tv && it.isFocused) selected = i }
                            .tvFocusRing(tv, shape)
                            .clip(shape).background(if (active) colors.surfaceContainerHigh else Color.Transparent, shape)
                            .selectable(active, role = Role.Tab) {
                                if (tv && active) panel.requestFocus(FocusDirection.Right) else selected = i
                            }
                            .heightIn(min = if (tv) 66.dp else 58.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(appText(title), Modifier.weight(1f), fontWeight = FontWeight.Medium,
                                fontSize = if (tv) 20.sp else 16.sp,
                                color = if (active) colors.primary else colors.onSurfaceVariant)
                            if (active) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = colors.primary)
                        }
                    }
                    if (tv) {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(.25f))
                        CloseAppRow(true, onExit)
                    }
                }
                CompositionLocalProvider(LocalStackValues provides true) {
                    key(selected) {
                        Column(Modifier.weight(1f, fill = false).widthIn(max = if (tv) tvUnit(720f) else 664.dp).fillMaxWidth().testTag("settings-list").verticalScroll(rememberScrollState())
                            .padding(bottom = 16.dp).then(if (tv && selected == 1) Modifier else Modifier.focusRequester(panel)).focusGroup(),
                            verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            section(selected)
                            if (!tv && selected == titles.lastIndex) CloseAppRow(false, onExit)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloseAppRow(tv: Boolean, onExit: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.small, color = if (tv) Color.Transparent else MaterialTheme.colorScheme.surface) {
        MenuRow(Icons.AutoMirrored.Outlined.ExitToApp, appText(R.string.menu_close), tv, chevron = false, onClick = onExit)
    }
}

@Composable
private fun AppMenu(s: WatchState, tv: Boolean, model: WatchModel) {
    val update by model.updates.state.collectAsStateWithLifecycle()
    val requester = remember { FocusRequester() }
    var restoreFocus by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (tv && restoreFocus) {
            withFrameNanos {}
            requester.requestFocus()
            restoreFocus = false
        }
    }
    MenuGroup(tv) {
        if (!tv) {
            if (!s.config.demo && s.config.historyEnabled) {
                ReleaseNotificationSetting(s.config)
                MenuDivider()
            }
            MenuRow(Icons.Outlined.Storage, appText(R.string.watch_storage_and_cache), false,
                detail = appText(R.string.watch_usage_and_cleanup)) { model.page("settings-storage") }
            MenuDivider()
        }
        MenuRow(Icons.Outlined.SystemUpdate, appText(R.string.watch_updates), tv,
            detail = update.available?.let { appText(R.string.watch_1_available_build_2, it.versionName, it.versionCode) }
                ?: appText(R.string.watch_version_1_build_2, model.updates.versionName, model.updates.versionCode),
            modifier = Modifier.focusRequester(requester)) {
            restoreFocus = true
            model.page("settings-updates")
        }
        if (tv || !s.config.historyEnabled) {
            MenuDivider(tv)
            MenuRow(Icons.Outlined.Info, appText(R.string.management_diagnostics), tv) { model.page("settings-device") }
        }
        if (!tv) {
            MenuDivider()
            MenuRow(Icons.Outlined.Info, appText(R.string.watch_about), false) { model.page("settings-about") }
        }
    }
    if (tv) Credits()
}

@Composable
internal fun AboutSettings(model: WatchModel) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)) {
        MenuGroup(false) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Wordmark()
                Text(appText(R.string.watch_version_1_build_2, model.updates.versionName, model.updates.versionCode),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(appText(R.string.menu_catalog), style = MaterialTheme.typography.titleMedium)
        Credits()
    }
}

@Composable
private fun Credits() {
    Text(appText(R.string.watch_optional_tmdb_catalog_this_product_uses_the) + "\n\n" + appText(R.string.menu_credits),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun AppearanceMenu(s: WatchState, tv: Boolean) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    MenuGroup(tv) {
        SelectSetting(Icons.Outlined.Contrast, appText(R.string.watch_theme), tv, s.config.theme,
            listOf("system" to appText(R.string.watch_system_default_2), "dark" to appText(R.string.watch_dark),
                "light" to appText(R.string.watch_light))) { id ->
            scope.launch { Settings(context).save(s.config.copy(theme = id)) }
        }
        MenuDivider(tv)
        AppLanguageSetting(tv)
    }
}

@Composable
private fun PlaybackMenu(s: WatchState, tv: Boolean, model: WatchModel, panel: FocusRequester) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("playback-preferences", 0) }
    var quality by remember { mutableStateOf(prefs.getString("quality", "Все") ?: "Все") }
    var audio by remember { mutableStateOf(prefs.getString("audio-language", null)) }
    var subtitles by remember {
        mutableStateOf(if (prefs.getBoolean("subtitles-off", false)) "off" else prefs.getString("subtitle-language", null))
    }
    val languages = listOf(null to appText(R.string.watch_auto), "ru" to appText(R.string.watch_russian),
        "en" to appText(R.string.watch_english))
    MenuGroup(tv) {
        if (tv) {
            SelectSetting(Icons.Outlined.Search, appText(R.string.watch_release_search), true, s.config.releaseSearchMode,
                ReleaseSearchMode.entries.map { it to it.label() }, modifier = Modifier.focusRequester(panel)) {
                model.saveSearchSettings(s.config.copy(releaseSearchMode = it))
            }
        } else ReleaseSearchLink(s.config, model, false)
        MenuDivider(tv)
        SelectSetting(Icons.Outlined.HighQuality, appText(R.string.watch_release_quality), tv, quality,
            listOf("Все" to appText(R.string.watch_any), "720p" to "720p", "1080p" to "1080p", "2160p" to "2160p"),
            appText(R.string.menu_quality_help)) {
            quality = it
            prefs.edit().putString("quality", it).apply()
            model.preferencesChanged()
        }
        MenuDivider(tv)
        SelectSetting(Icons.Outlined.Translate, appText(R.string.watch_audio_language), tv, audio,
            languages + ("ja" to appText(R.string.watch_japanese)), appText(R.string.menu_audio_help)) {
            audio = it
            prefs.edit().putString("audio-language", it).apply()
            model.preferencesChanged()
        }
        MenuDivider(tv)
        SelectSetting(Icons.Outlined.Subtitles, appText(R.string.watch_subtitles), tv, subtitles,
            languages.toMutableList().apply { add(1, "off" to appText(R.string.menu_off)) }, appText(R.string.menu_subs_help)) {
            subtitles = it
            prefs.edit().putBoolean("subtitles-off", it == "off").putString("subtitle-language", it?.takeUnless { it == "off" }).apply()
            model.preferencesChanged()
        }
        MenuDivider(tv)
        val backdrop = remember { VideoBackdropPreferences(context) }
        MenuRow(Icons.Outlined.Palette, appText(R.string.watch_video_backdrop), tv,
            if (backdrop.enabled) "${backdrop.brightness}%" else appText(R.string.menu_off)) { model.page("settings-backdrop") }
    }
}
