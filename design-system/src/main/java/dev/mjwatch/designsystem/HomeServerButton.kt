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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle

@Composable internal fun HomeServerButton(s:WatchState,model:WatchModel,tv:Boolean) {
    if(!s.config.historyEnabled||s.config.demo)return
    val account by model.managed.state.collectAsStateWithLifecycle()
    if(account.scope!=s.config.scope||account.reauthRequired||account.me?.optString("role")!="admin")return

    var online by remember(s.config) {mutableStateOf<Boolean?>(null)}
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(s.config,lifecycle) {
        val api by lazy {ManagedApi(s.config,model.secrets)}
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(isActive) {
                online=try {withContext(Dispatchers.IO) {
                    api.authorized("me")
                };true} catch(e:CancellationException){throw e}
                catch(e:ManagedSessionExpired){model.managed.requireReauth(e);false}
                catch(_:Exception){false}
                delay(30000)
            }
        }
    }
    val status=when(online){true->appText(R.string.watch_server_online);false->appText(R.string.watch_server_offline);null->appText(R.string.watch_checking_server)}
    IconButton(onClick={model.page("settings-server")},modifier=Modifier.size(48.dp).tvFocusRing(tv).background(MaterialTheme.colorScheme.surface,CircleShape)) {
        Box {
            Icon(Icons.Outlined.Dns,appText(R.string.watch_my_server_1, status))
            val dot=when(online){false->MaterialTheme.colorScheme.error;true->MaterialTheme.colorScheme.primary;null->MaterialTheme.colorScheme.onSurfaceVariant}
            Box(Modifier.align(Alignment.BottomEnd).size(7.dp).background(dot,CircleShape))
        }
    }
}
