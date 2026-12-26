package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import android.app.NotificationManager
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.Alignment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.mjwatch.core.UpdateManager
import dev.mjwatch.core.BackgroundUpdateJob
import dev.mjwatch.core.Config
import dev.mjwatch.core.ReleaseNotifications
import dev.mjwatch.core.UpdateState
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.*

@Composable internal fun UpdateSection(manager: UpdateManager, tv: Boolean, compact: Boolean = false) {
    val state by manager.state.collectAsState()
    val update = state.available
    if (compact && update == null) return

    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var error by remember { mutableStateOf("") }
    val entryFocus = remember { FocusRequester() }
    LaunchedEffect(tv, compact, state.checking, state.downloading, state.ready != null) {
        if (tv && !compact) {
            withFrameNanos {}
            entryFocus.requestFocus()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsGroup(tv, featured = compact) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(
                        Modifier.size(56.dp).background(colors.primaryContainer, MaterialTheme.shapes.medium),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.SystemUpdate, null, tint = colors.onPrimaryContainer, modifier = Modifier.size(28.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            appText(if (update == null) R.string.watch_installed_version_title else R.string.watch_update_available),
                            style = type.titleLarge,
                        )
                        if (update != null) {
                            Text(
                                appText(R.string.watch_1_available_build_2_3_mb, update.versionName, update.versionCode, update.size / 1024 / 1024),
                                style = type.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        if (!compact) {
                            Text(
                                appText(
                                    if (update == null) R.string.watch_1_build_2 else R.string.watch_installed_1_build_2,
                                    manager.versionName, manager.versionCode,
                                ),
                                style = type.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }

                val button = Modifier.fillMaxWidth().then(
                    if (tv && !compact && !state.checking) Modifier.focusRequester(entryFocus) else Modifier,
                )
                when {
                    state.checking -> Action(appText(R.string.watch_checking), tv, button, loading = true) {}
                    update == null -> Action(appText(R.string.watch_check_for_updates), tv, button) { manager.check() }
                    state.downloading -> {
                        Text(appText(R.string.watch_downloading_update), style = type.bodyMedium)
                        if (compact) {
                            DownloadEstimate(update.versionCode, update.size, state.downloaded)
                        } else {
                            UpdateDownloadProgress(state, update)
                            if (tv) {
                                Action(appText(R.string.watch_cancel_download), true, button, secondary = true) { manager.cancel() }
                            } else {
                                TextButton({ manager.cancel() }, button) { Text(appText(R.string.watch_cancel_download)) }
                            }
                        }
                    }
                    state.ready != null -> UpdateInstallAction(
                        manager, tv, button, fromSettings = !compact,
                        autoInstall = !compact && state.startedInSettings && state.promptInstall,
                        onInstallerOpened = manager::dismissInstall,
                    )
                    else -> Action(
                        appText(if (compact) R.string.watch_download_update else R.string.watch_update),
                        tv, button,
                    ) { manager.download(fromSettings = !compact) }
                }

                if (!compact && update != null && !state.downloading && !state.checking && state.ready == null) {
                    Text(appText(R.string.watch_android_confirm_update), style = type.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (state.message.isNotBlank()) {
                    Text(
                        state.message,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = type.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }

        if (!compact) {
            SettingsGroup(tv) {
                SettingsToggle(
                    appText(R.string.watch_automatic_checks), state.automatic, manager::automatic,
                    modifier = if (tv && state.checking) Modifier.focusRequester(entryFocus) else Modifier,
                    description = appText(if (tv) R.string.watch_when_opening_the_app else R.string.watch_check_and_download_in_background),
                )
                if (!tv && state.automatic) {
                    Column(Modifier.padding(horizontal = 16.dp)) { NotificationPermission(BackgroundUpdateJob.CHANNEL) }
                }
            }
            SettingsDivider()
            Surface(
                onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/MJSasha/mj-watch/releases")))
                        error = ""
                    } catch (_: Exception) {
                        error = appText(R.string.watch_no_browser_available_on_this_device)
                    }
                },
                modifier = Modifier.fillMaxWidth().tvFocusRing(tv, MaterialTheme.shapes.medium),
                color = Color.Transparent,
                shape = MaterialTheme.shapes.medium,
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(appText(R.string.watch_all_versions_on_github), Modifier.weight(1f), color = colors.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = colors.onSurfaceVariant)
                }
            }
        }
        if (error.isNotBlank()) Text(error, color = colors.error)
    }
}

@Composable
internal fun DailyUpdateOffer(manager: UpdateManager, state: UpdateState, tv: Boolean, safeHome: Boolean): Modifier {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val window = LocalWindowInfo.current
    val version = state.available?.versionCode
    var offeredVersion by remember { mutableStateOf<Long?>(null) }
    var interaction by remember { mutableIntStateOf(0) }
    var touching by remember { mutableStateOf(false) }
    var keyHeld by remember { mutableStateOf(false) }
    val focused = window.isWindowFocused
    LaunchedEffect(focused, safeHome) {
        if (!focused || !safeHome) {
            touching = false
            keyHeld = false
        }
    }
    val eligible = safeHome && state.automatic && !state.checking && !state.downloading &&
        !(state.startedInSettings && state.ready != null) &&
        lifecycleState == Lifecycle.State.RESUMED && focused && !touching && !keyHeld && version != null
    LaunchedEffect(safeHome, version, lifecycleState) {
        if (!safeHome || offeredVersion != version || PlaybackActivity.hasActivePlayback()) offeredVersion = null
    }
    LaunchedEffect(eligible, interaction, version) {
        if (!eligible || version == null || offeredVersion != null) return@LaunchedEffect
        val idleSince = interaction
        delay(3_000)
        if (interaction == idleSince && !touching && !keyHeld && window.isWindowFocused &&
            lifecycle.currentState == Lifecycle.State.RESUMED && !PlaybackActivity.hasActivePlayback() &&
            manager.claimDailyOffer(version)
        ) offeredVersion = version
    }

    val update = state.available
    if (safeHome && update != null && offeredVersion == update.versionCode) {
        val laterFocus = remember { FocusRequester() }
        val dismiss: () -> Unit = { offeredVersion = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(appText(R.string.watch_update_mjwatch)) },
            text = { Text(appText(R.string.watch_version_1_is_available_android_will_ask, update.versionName)) },
            confirmButton = {
                if (state.ready == null) Action(appText(R.string.watch_update), tv) {
                    manager.download()
                    dismiss()
                } else UpdateInstallAction(manager, tv, onOfferFinished = dismiss)
            },
            dismissButton = {
                val dialogFocused = LocalWindowInfo.current.isWindowFocused
                LaunchedEffect(dialogFocused) { if (tv && dialogFocused) laterFocus.requestFocus() }
                Action(appText(R.string.watch_later), tv, Modifier.focusRequester(laterFocus), secondary = true, onClick = dismiss)
            },
        )
    }

    if (!state.automatic || !safeHome) return Modifier
    return Modifier.onPreviewKeyEvent {
        keyHeld = it.type == KeyEventType.KeyDown
        interaction++
        false
    }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.changes.any { it.pressed }
                if (pressed || touching || event.type == PointerEventType.Scroll) interaction++
                touching = pressed
            }
        }
    }
}

@Composable internal fun UpdateInstallAction(
    manager: UpdateManager,
    tv: Boolean,
    modifier: Modifier = Modifier,
    onOfferFinished: (() -> Unit)? = null,
    fromSettings: Boolean = false,
    autoInstall: Boolean = false,
    onInstallerOpened: (() -> Unit)? = null,
) {
    val context=LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val scope=rememberCoroutineScope()
    var installing by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    fun install(retryInvalid: Boolean = true) {
        installing = true
        error = ""
        scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) { manager.readyFile() }
                if (apk == null && retryInvalid) {
                    manager.download(fromSettings)
                    onOfferFinished?.invoke()
                } else {
                    checkNotNull(apk) { appText(R.string.watch_apk_verification_failed) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
                    PlaybackActivity.stopActivePlayback()
                    context.startActivity(Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    onOfferFinished?.invoke()
                    onInstallerOpened?.invoke()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = appText(R.string.watch_could_not_open_the_installer_download_the)
            } finally {
                installing = false
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install() else installing = false
    }
    LaunchedEffect(autoInstall) {
        if (autoInstall && lifecycleState == Lifecycle.State.RESUMED &&
            context.packageManager.canRequestPackageInstalls() && !PlaybackActivity.hasActivePlayback()
        ) install(retryInvalid = false)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val allowed = remember(lifecycleState) { context.packageManager.canRequestPackageInstalls() }
        val label = when {
            onOfferFinished != null -> appText(R.string.watch_update)
            allowed -> appText(R.string.watch_install_update)
            else -> appText(R.string.watch_allow_installation)
        }
        Action(label, tv, modifier, loading = installing) {
            if (allowed) {
                install()
            } else {
                try {
                    val request = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    installing = true
                    permissionLauncher.launch(request)
                } catch (_: Exception) {
                    installing = false
                    error = appText(R.string.watch_open_android_settings_and_allow_installation_from)
                }
            }
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    }
}

@Composable internal fun ReleaseNotificationSetting(config: Config) {
    val context = LocalContext.current
    var enabled by remember(config) { mutableStateOf(ReleaseNotifications.enabled(context, config)) }
    var open by remember { mutableStateOf(false) }
    val title = appText(R.string.menu_notifications)
    MenuRow(Icons.Outlined.Notifications, title, false,
        value = appText(if (enabled) R.string.menu_on else R.string.menu_off),
        detail = appText(R.string.menu_new)) { open = true }
    if (open) MenuPicker(title, false, enabled, listOf(true to appText(R.string.menu_enabled),
        false to appText(R.string.watch_off)), { open = false }, appText(R.string.menu_notify_hint)) {
        ReleaseNotifications.setEnabled(context, config, it)
        enabled = it
    }
    if (enabled) NotificationPermission(ReleaseNotifications.CHANNEL)
}

@Composable private fun NotificationPermission(channelId: String) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val manager = context.getSystemService(NotificationManager::class.java)
    fun enabled() = manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
    var allowed by remember { mutableStateOf(enabled()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = enabled() }
    DisposableEffect(owner, manager, channelId) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) allowed = enabled() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    if (!allowed) Action(appText(R.string.watch_allow_notifications), false, Modifier.fillMaxWidth(), secondary=true) {
        val prefs = context.getSharedPreferences("update-notifications", 0)
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("requested", false)) {
            prefs.edit().putBoolean("requested", true).apply()
            launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            val channel = manager.getNotificationChannel(channelId)
            val settings = if (channel?.importance == NotificationManager.IMPORTANCE_NONE) {
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, channel.id)
            } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            context.startActivity(settings.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
}

@Composable internal fun AutomaticUpdates(manager:UpdateManager) {
    val owner=LocalLifecycleOwner.current
    DisposableEffect(owner,manager) {
        val observer=LifecycleEventObserver {_,event->if(event==Lifecycle.Event.ON_RESUME) manager.onResume()}
        owner.lifecycle.addObserver(observer)
        onDispose {owner.lifecycle.removeObserver(observer)}
    }
}
