package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mjwatch.core.*

@Composable internal fun TvQrScreen(model:WatchModel,tv:Boolean=true,manual:()->Unit) {
    val controller=model.managed
    val qr by controller.qr.tv.collectAsState()
    val managed by controller.state.collectAsState()
    LaunchedEffect(Unit){controller.qr.startTv()}
    DisposableEffect(Unit){onDispose{controller.qr.stopTv()}}
    Text(if(tv) appText(R.string.watch_connect_tv) else appText(R.string.watch_sign_in_with_qr_code),fontSize=28.sp,fontWeight=FontWeight.Bold,modifier=Modifier.semantics{heading()})
    OperationMessage(qr.message.ifBlank {managed.message},error=true)
    val proposal=qr.proposal
    val connectFocus=remember {FocusRequester()}
    LaunchedEffect(proposal){if(tv&&proposal!=null){withFrameNanos {};connectFocus.requestFocus()}}
    if(proposal!=null) {
        Text(appText(R.string.watch_connect_to_account_1, proposal.account),fontSize=24.sp,fontWeight=FontWeight.Medium)
        Text(endpoint(proposal.setup.url).origin())
        Text(appText(R.string.watch_the_device_that_scanned_this_code_shared))
        Action(appText(R.string.watch_connect),tv,Modifier.focusRequester(connectFocus),enabled=!managed.busy){controller.qr.confirmTv()}
        Action(appText(R.string.watch_decline),tv,secondary=true){controller.qr.startTv()}
    } else if(qr.accepted) {
        if(managed.message.isBlank()) {
            CircularProgressIndicator()
            Text(if(managed.pairing==null)appText(R.string.watch_checking_server_2) else appText(R.string.watch_confirm_the_new_device_on_your_signed),fontSize=24.sp,modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite})
        }
        Action(appText(R.string.watch_start_over),tv,secondary=true){controller.qr.startTv()}
    } else {
        val link=qr.link
        if(link!=null) {
            val bitmap=remember(link) {connectionQrBitmap(link.encode()).asImageBitmap()}
            val refreshFocus=remember {FocusRequester()}
            LaunchedEffect(Unit) {if(tv) {withFrameNanos {};refreshFocus.requestFocus()}}
            val image:@Composable ()->Unit={
                Image(bitmap,if(tv) appText(R.string.watch_qr_code_to_connect_your_tv) else appText(R.string.watch_qr_code_to_sign_in_on_a),Modifier.size((LocalConfiguration.current.screenHeightDp*.4f).coerceIn(160f,280f).dp).clip(RoundedCornerShape(20.dp)).background(Color.White).border(BorderStroke(2.dp,MaterialTheme.colorScheme.primary.copy(alpha=.5f)),RoundedCornerShape(20.dp)).testTag("tv-connect-qr"))
            }
            val help:@Composable ()->Unit={Column(verticalArrangement=Arrangement.spacedBy(20.dp)) {
                Text(appText(R.string.watch_on_a_signed_in_phone_open_mjwatch))
                Text(if(tv) appText(R.string.watch_the_phone_and_tv_must_be_on) else appText(R.string.watch_both_devices_must_be_on_the_same),color=MaterialTheme.colorScheme.onSurfaceVariant)
                Action(appText(R.string.watch_refresh_qr_code),tv,Modifier.focusRequester(refreshFocus).testTag("tv-refresh-qr"),secondary=true){controller.qr.startTv()}
                Action(appText(R.string.watch_other_sign_in_methods),tv,secondary=true,onClick=manual)
            }}
            if(tv) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(32.dp),verticalAlignment=Alignment.CenterVertically) {
                image();Box(Modifier.weight(1f)) {help()}
            } else Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(20.dp),horizontalAlignment=Alignment.CenterHorizontally) {image();help()}

        } else {
            if(qr.message.isBlank())CircularProgressIndicator()
            Action(appText(R.string.watch_refresh_qr_code),tv,secondary=true){controller.qr.startTv()}
            Action(appText(R.string.watch_other_sign_in_methods),tv,secondary=true,onClick=manual)
        }
    }
}
