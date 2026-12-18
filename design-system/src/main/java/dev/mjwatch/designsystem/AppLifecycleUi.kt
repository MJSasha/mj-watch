package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.AppUpdate
import dev.mjwatch.core.UpdateState

@Composable fun ExitAppDialog(tv:Boolean,onDismiss:()->Unit,onExit:()->Unit) {
    val focus=remember {FocusRequester()}
    AlertDialog(onDismissRequest=onDismiss,title={Text(appText(R.string.watch_exit_mjwatch))},text={Text(appText(R.string.watch_playback_and_update_downloads_will_stop_settings))},
        confirmButton={Action(appText(R.string.watch_exit),tv,onClick=onExit)},
        dismissButton={
            val windowFocused=LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(windowFocused) {if(tv&&windowFocused)focus.requestFocus()}
            Action(appText(R.string.watch_stay),tv,Modifier.focusRequester(focus),secondary=true,onClick=onDismiss)
        })
}

/** Outside the settings list so progress stays visible after focus or page changes. */
@Composable fun UpdateDownloadDialog(state:UpdateState,tv:Boolean,onCancel:()->Unit,onDismiss:()->Unit={},installButton:@Composable (Modifier)->Unit={}) {
    val update=state.available ?: return
    val focus=remember {FocusRequester()}
    AlertDialog(onDismissRequest={if(state.ready!=null)onDismiss()},title={Text(if(state.ready!=null) appText(R.string.watch_update_ready) else appText(R.string.watch_downloading_mjwatch_1, update.versionName))},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            if(state.ready==null) {
                UpdateDownloadProgress(state, update)
            } else Text(appText(R.string.watch_mjwatch_1_is_ready_to_install_the, update.versionName))
        }
    },confirmButton={
        val windowFocused=LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(windowFocused,state.ready) {if(tv&&windowFocused)focus.requestFocus()}
        if(state.ready!=null) installButton(Modifier.focusRequester(focus))
        else Action(appText(R.string.watch_cancel_download),tv,Modifier.focusRequester(focus),secondary=true,onClick=onCancel)
    },dismissButton={if(state.ready!=null)Action(appText(R.string.watch_later),tv,secondary=true,onClick=onDismiss)})
}

@Composable
internal fun UpdateDownloadProgress(state: UpdateState, update: AppUpdate) {
    val fraction=(state.downloaded.toFloat()/update.size.coerceAtLeast(1)).coerceIn(0f,1f)
    Text("${(fraction*100).toInt()}%",fontSize=28.sp,fontWeight=FontWeight.Bold)
    LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth().height(8.dp).testTag("update-download-progress"))
    Text(appText(R.string.watch_downloaded_1_of_2_mb, state.downloaded/1024/1024, update.size/1024/1024))
    if (state.downloading) DownloadEstimate(update.versionCode, update.size, state.downloaded)
    Text(if(state.downloaded>=update.size) appText(R.string.watch_verifying_apk_and_signature) else appText(R.string.watch_the_apk_will_be_verified_after_download))
}
