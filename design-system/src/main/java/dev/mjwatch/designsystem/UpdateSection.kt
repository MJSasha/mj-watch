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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import dev.mjwatch.core.managed
import dev.mjwatch.playback.PlaybackActivity
import kotlinx.coroutines.*

@Composable internal fun UpdateSection(manager:UpdateManager,tv:Boolean,compact:Boolean=false) {
    val state by manager.state.collectAsState()
    val context=LocalContext.current
    var error by remember {mutableStateOf("")}
    val entryFocus=remember {FocusRequester()}
    LaunchedEffect(tv,compact) {if(tv&&!compact) {withFrameNanos {};entryFocus.requestFocus()}}
    @Composable fun UpdateButton(text:String,enabled:Boolean=true,loading:Boolean=false,action:()->Unit) {
        Action(text,tv,Modifier.fillMaxWidth(),enabled=enabled,secondary=text in setOf("GitHub Releases",appText(R.string.watch_download_again),appText(R.string.watch_cancel_download)),loading=loading,onClick=action)
    }
    if(!compact||state.available!=null) Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        SettingsGroup(tv,featured=compact) {Row(Modifier.fillMaxWidth().padding(20.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.primaryContainer,RoundedCornerShape(16.dp)),contentAlignment=Alignment.Center) {Icon(Icons.Outlined.SystemUpdate,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(28.dp))}
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(if(compact) appText(R.string.watch_update_available) else "MJWatch",fontSize=21.sp,fontWeight=FontWeight.Bold)
                Text(if(compact) state.available?.let {appText(R.string.watch_1_build_2, it.versionName, it.versionCode)}.orEmpty() else appText(R.string.watch_installed_1_build_2, manager.versionName, manager.versionCode),fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }}
        if(!compact) {
            SettingsCard(appText(R.string.watch_check_for_updates),Icons.Outlined.Update,tv) {
            SettingsToggle(appText(R.string.watch_automatic_checks),state.automatic,{manager.automatic(it)},modifier=Modifier.focusRequester(entryFocus),
                description=if(tv) appText(R.string.watch_when_opening_the_app) else appText(R.string.watch_check_and_download_in_background))
            if(tv) SettingsHint(appText(R.string.watch_mjwatch_checks_github_at_most_once_every))
            else {
                SettingsHint(appText(R.string.watch_mjwatch_downloads_the_apk_in_the_background))
                if(state.automatic) NotificationPermission(BackgroundUpdateJob.CHANNEL)
            }
            UpdateButton(if(state.checking) appText(R.string.watch_checking) else appText(R.string.watch_check_now),!state.checking&&!state.downloading,loading=state.checking) {manager.check()}
            }
            SettingsGroup(tv) {SettingsActionRow(Icons.Outlined.OpenInNew,"GitHub Releases",appText(R.string.watch_all_versions_and_apks),tv) {try {context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/MJSasha/mj-watch/releases")))} catch(_:Exception) {error=appText(R.string.watch_no_browser_available_on_this_device)}}}
        }
        state.available?.let {update->
            if(!compact) Text(appText(R.string.watch_1_available_build_2_3_mb, update.versionName, update.versionCode, update.size/1024/1024),fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
            if(state.downloading) {
                Text(appText(R.string.watch_downloading_update))
                DownloadEstimate(update.versionCode, update.size, state.downloaded)
            } else if(state.ready!=null) {
                UpdateInstallAction(manager,tv,Modifier.fillMaxWidth())
                UpdateButton(appText(R.string.watch_download_again)) {manager.download()}
            } else UpdateButton(appText(R.string.watch_download_update),!state.checking) {manager.download()}
        }
        if(state.message.isNotBlank()) Text(state.message,Modifier.semantics {liveRegion=LiveRegionMode.Polite},color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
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
) {
    val context=LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val scope=rememberCoroutineScope()
    var installing by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    val install = {
        installing = true
        error = ""
        scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) { manager.readyFile() }
                if (apk == null && onOfferFinished != null) {
                    manager.download()
                    onOfferFinished()
                } else {
                    checkNotNull(apk) { appText(R.string.watch_apk_verification_failed) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
                    PlaybackActivity.stopActivePlayback()
                    context.startActivity(Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    onOfferFinished?.invoke()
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
    val permissionLauncher = if (onOfferFinished != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (context.packageManager.canRequestPackageInstalls()) install() else installing = false
        }
    } else null
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        val allowed=remember(lifecycleState) {context.packageManager.canRequestPackageInstalls()}
        val label = if (onOfferFinished != null) appText(R.string.watch_update) else if (allowed) appText(R.string.watch_install_update) else appText(R.string.watch_allow_installation)
        Action(label,tv,modifier,enabled=!installing) {
            if (installing) return@Action
            if (allowed) {
                install()
            } else {
                try {
                    val request = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    if (permissionLauncher == null) context.startActivity(request) else {
                        installing = true
                        permissionLauncher.launch(request)
                    }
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
    SettingsCard(appText(R.string.watch_release_notifications), Icons.Outlined.Notifications, false) {
        SettingsToggle(appText(R.string.watch_notify_new_releases), enabled, {
            ReleaseNotifications.setEnabled(context, config, it)
            enabled = it
        }, description = appText(if (config.managed) R.string.watch_release_notifications_history else R.string.watch_release_notifications_bookmarks))
        if (enabled) NotificationPermission(ReleaseNotifications.CHANNEL)
    }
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
