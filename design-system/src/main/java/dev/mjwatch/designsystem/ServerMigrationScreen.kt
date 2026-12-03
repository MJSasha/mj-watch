package dev.mjwatch.designsystem

import dev.mjwatch.core.appText
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable internal fun ServerMigrationScreen(url:String,state:ManagedState,controller:ManagedController,tv:Boolean) {
    Text(appText(R.string.management_move_server),style=MaterialTheme.typography.headlineSmall,modifier=Modifier.semantics { heading() })
    SettingsCard(appText(R.string.management_current_server),Icons.Outlined.CloudSync,tv) {
        Text(url,style=MaterialTheme.typography.bodyMedium)
        ServerMoveStatusMessage(state.moveStatus,tv,state.busy,controller::syncNow)
        if(state.moveStatus==null||state.moveStatus==ServerMoveStatus.CONNECTED) {
            Text(state.syncMessage.ifBlank {appText(R.string.management_checking_sync)},style=MaterialTheme.typography.bodySmall,modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
            Action(appText(R.string.management_check_connection),tv,secondary=true,enabled=!state.busy){controller.syncNow()}
        }
    }
    SettingsCard(appText(R.string.management_preparation),Icons.Outlined.CloudSync,tv) {
        Text(appText(R.string.management_update_the_app_on_all_devices))
        Text(appText(R.string.management_set_up_root_ssh_access_to))
    }
    SettingsCard(appText(R.string.management_move_via_ssh),Icons.Outlined.Terminal,tv) {
        Text(appText(R.string.management_on_a_computer_with_python_3))
        SelectionContainerCompat("python3 migrate.py OLD_SSH_ALIAS NEW_SSH_ALIAS")
        Text(appText(R.string.management_if_the_new_server_setup_already))
        Text(appText(R.string.management_playback_may_be_interrupted_during_the))
    }
}

@Composable internal fun ServerMoveStatusMessage(status:ServerMoveStatus?,tv:Boolean,busy:Boolean,retry:()->Unit) {
    val message=when(status) {
        ServerMoveStatus.CHECKING->appText(R.string.management_connecting_to_the_new_address)
        ServerMoveStatus.RETRY->appText(R.string.management_could_not_connect_to_the_new)
        ServerMoveStatus.CONNECTED->appText(R.string.management_this_device_is_connected_to_the)
        null->return
    }
    if(status==ServerMoveStatus.CHECKING)LinearProgressIndicator(Modifier.fillMaxWidth())
    Text(message,style=MaterialTheme.typography.bodySmall,
        color=if(status==ServerMoveStatus.RETRY)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
    if(status==ServerMoveStatus.RETRY) {
        Action(appText(R.string.management_retry),tv,Modifier.heightIn(min=48.dp),secondary=true,enabled=!busy,onClick=retry)
    }
}
