package dev.mjwatch.designsystem

import dev.mjwatch.core.appText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.*
import kotlinx.coroutines.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

@Composable internal fun HomeServerButton(s:WatchState,model:WatchModel,tv:Boolean,reauthRequired:Boolean) {
    var online by remember(s.config) {mutableStateOf<Boolean?>(null)}
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(s.config,lifecycle,reauthRequired) {
        if(s.config.demo||reauthRequired)return@LaunchedEffect
        val api by lazy {ManagedApi(s.config,model.secrets)}
        val gateway by lazy {
            val client=guardedClient(s.config)
            TorrServerGateway(s.config,model.secrets.get("torrAuth:${s.config.torrServer}"),client,TorznabRepository(s.config,model.secrets.get("jackett:${s.config.jackett}"),client))
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(isActive) {
                online=try {withContext(Dispatchers.IO) {
                    if(s.config.managed)api.authorized("me") else gateway.check()
                };true} catch(e:CancellationException){throw e}
                catch(e:ManagedSessionExpired){model.managed.requireReauth(e);false}
                catch(_:Exception){false}
                delay(30000)
            }
        }
    }
    val status=if(reauthRequired) appText(R.string.watch_sign_in_again_2) else when(online){true->appText(R.string.watch_server_online);false->appText(R.string.watch_server_offline);null->if(s.config.demo)appText(R.string.watch_demo_3) else appText(R.string.watch_checking_server)}
    IconButton(onClick={model.page(if(reauthRequired)"managed-login" else "settings-server")},modifier=Modifier.size(48.dp).tvFocusRing(tv).background(MaterialTheme.colorScheme.surface,CircleShape)) {
        Box {
            Icon(Icons.Outlined.Dns,appText(R.string.watch_my_server_1, status))
            val dot=when {reauthRequired||online==false->MaterialTheme.colorScheme.error;online==true->MaterialTheme.colorScheme.primary;else->MaterialTheme.colorScheme.onSurfaceVariant}
            Box(Modifier.align(Alignment.BottomEnd).size(7.dp).background(dot,CircleShape))
        }
    }
}
