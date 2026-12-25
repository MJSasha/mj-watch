@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.mjwatch.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.SwitchAccount
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mjwatch.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AccountSwitcher(config: Config, model: WatchModel, tv: Boolean) {
    val accounts by model.managed.accounts.collectAsStateWithLifecycle()
    var open by rememberSaveable(config.profileKey) { mutableStateOf(false) }
    if (!config.historyEnabled) {
        if (accounts.isEmpty()) return
        SettingsActionRow(Icons.Outlined.SwitchAccount, appText(R.string.switch_account),
            appText(R.string.saved_accounts), tv) { open = true }
        SettingsDivider()
    } else {
        val current = accounts.firstOrNull { it.scope == config.scope }
        val name = current?.name ?: config.userId
        val colors = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(18.dp)
        var focused by remember { mutableStateOf(false) }
        Surface(
            onClick = { open = true },
            shape = shape,
            color = if (focused) colors.primaryContainer else colors.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("account-switcher")
                .onFocusChanged { focused = it.isFocused }.tvFocusRing(tv, shape),
        ) {
            Row(Modifier.heightIn(min = if (tv) 84.dp else 76.dp).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AccountInitial(name, 0)
                Column(Modifier.weight(1f)) {
                    Text(name, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontSize = if (tv) 20.sp else 18.sp, fontWeight = FontWeight.Bold)
                    Text(appText(R.string.switch_account), color = colors.primary,
                        fontSize = if (tv) 16.sp else 14.sp, fontWeight = FontWeight.Medium)
                }
                if (tv || LocalDensity.current.fontScale <= 1.15f) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
                        accounts.filterNot { it.scope == config.scope }.take(2).forEachIndexed { index, other ->
                            AccountInitial(other.name, index + 1, small = true)
                        }
                    }
                }
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
            }
        }
    }
    if (open) {
        val dismiss = { open = false }
        val picker = @Composable {
            AccountPicker(accounts, config, model, tv, dismiss)
        }
        if (tv) {
            Dialog(onDismissRequest = dismiss) {
                Surface(Modifier.widthIn(max = 444.dp), shape = RoundedCornerShape(28.dp)) { picker() }
            }
        } else {
            ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surface) { picker() }
        }
    }
}

@Composable
private fun AccountInitial(name: String, index: Int, small: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (index % 3) {
        0 -> colors.primaryContainer to colors.primary
        1 -> colors.tertiaryContainer to colors.tertiary
        else -> colors.surface to colors.onSurface
    }
    Box(Modifier.size(if (small) 32.dp else 40.dp).background(background, CircleShape)
        .border(if (small) 2.dp else 1.dp, if (small) colors.surfaceContainerHigh else foreground.copy(alpha=.2f), CircleShape)
        .clearAndSetSemantics {},
        contentAlignment = Alignment.Center) {
        Text(name.trim().let { if (it.isEmpty()) "?" else it.substring(0, it.offsetByCodePoints(0, 1)).uppercase() },
            color = foreground, fontSize = if (small) 13.sp else 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun AccountPicker(
    accounts: List<SavedAccount>, config: Config, model: WatchModel, tv: Boolean, dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var switching by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val firstChoice = accounts.firstOrNull { it.scope != config.scope }
    fun signIn(account: SavedAccount?) {
        dismiss()
        model.addAccount(account)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = if (tv) 24.dp else 20.dp)
        .padding(top = if (tv) 22.dp else 0.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(appText(R.string.switch_account), fontSize = 24.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 10.dp).semantics { heading() })
        if (error.isNotEmpty()) OperationMessage(error, error = true)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            accounts.forEachIndexed { index, account -> key(account.scope) {
                val current = config.scope == account.scope
                var focused by remember { mutableStateOf(false) }
                val shape = RoundedCornerShape(18.dp)
                Surface(
                    onClick = {
                        if (switching == null) {
                            if (current) dismiss() else {
                                switching = account.scope
                                error = ""
                                scope.launch {
                                    try {
                                        if (model.managed.switchAccount(account)) dismiss() else signIn(account)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (e: Exception) {
                                        error = safeError(e)
                                    } finally {
                                        switching = null
                                    }
                                }
                            }
                        }
                    },
                    color = if (focused) colors.primaryContainer else colors.surfaceContainerHigh,
                    shape = shape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp)
                        .tvDialogStartFocus(tv && account == firstChoice)
                        .onFocusChanged { focused = it.isFocused }.tvFocusRing(tv, shape)
                        .semantics { selected = current },
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        AccountInitial(account.name, index)
                        Column(Modifier.weight(1f)) {
                            Text(account.name, fontSize = 17.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(account.managedUrl.removePrefix("https://").trimEnd('/'),
                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (current) Text(appText(R.string.current_account), color = colors.primary,
                            style = MaterialTheme.typography.labelLarge)
                        if (switching == account.scope) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            } }
        }
        FilledTonalButton(onClick = { signIn(null) }, enabled = switching == null,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = colors.primaryContainer, contentColor = colors.primary),
            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                .tvDialogStartFocus(tv && firstChoice == null).tvFocusRing(tv, CircleShape)) {
            Icon(Icons.Outlined.Add, null)
            Spacer(Modifier.width(8.dp))
            Text(appText(R.string.add_account), fontSize = 16.sp)
        }
    }
}
