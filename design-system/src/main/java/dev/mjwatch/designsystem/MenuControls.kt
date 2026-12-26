package dev.mjwatch.designsystem

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.mjwatch.core.appText

internal val LocalStackValues = compositionLocalOf { false }

@Composable
internal fun MenuHeading(title: String) {
    Text(title, Modifier.padding(start = 4.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.primary, fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
}

@Composable
internal fun MenuGroup(tv: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(if (tv || LocalStackValues.current) 6.dp else 0.dp), content = content)
    }
}

@Composable
internal fun MenuDivider(tv: Boolean = false) {
    HorizontalDivider(Modifier.padding(start = if (tv) 62.dp else 52.dp, end = 16.dp),
        thickness = 1.dp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .09f))
}

@Composable
internal fun MenuRow(
    icon: ImageVector, title: String, tv: Boolean, value: String? = null, detail: String? = null,
    modifier: Modifier = Modifier, error: Boolean = false, chevron: Boolean = true, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.medium
    val active = tv && LocalWindowInfo.current.isWindowFocused
    val stacked = LocalStackValues.current || LocalDensity.current.fontScale > 1.15f || tv
    val multiline = detail != null || (stacked && value != null)
    val textColor = if (error) colors.error else colors.onSurface
    Surface(onClick = onClick,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.tvFocusRing(tv && active, shape),
        color = if (focused && active) colors.primaryContainer else Color.Transparent, shape = shape,
    ) {
        Row(Modifier.heightIn(min = when {
            tv -> 80.dp
            LocalStackValues.current -> 72.dp
            multiline -> 68.dp
            else -> 56.dp
        }).padding(horizontal = if (tv) 20.dp else 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (tv) 14.dp else 12.dp)) {
            Icon(icon, null, Modifier.size(if (tv) 28.dp else 24.dp),
                tint = if (error) colors.error else colors.onSurfaceVariant)
            val trailing = value?.takeUnless { stacked }
            // Let the whole value wrap before a long translation can squeeze the title mid-word.
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.padding(end = if (trailing != null) 6.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, fontWeight = FontWeight.Medium, fontSize = if (tv) 20.sp else 16.sp,
                        lineHeight = if (tv) 26.sp else 22.sp, color = textColor)
                    val sub = listOfNotNull(detail, value.takeIf { stacked }).joinToString(" · ")
                    if (sub.isNotBlank()) Text(sub, color = colors.onSurfaceVariant,
                        fontSize = if (tv) 19.sp else 14.sp, lineHeight = if (tv) 26.sp else 20.sp)
                }
                if (trailing != null) Text(trailing, fontSize = 14.sp, lineHeight = 20.sp, color = colors.onSurfaceVariant)
            }
            if (chevron) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null,
                Modifier.size(if (tv) 24.dp else 20.dp), tint = if (focused && active) colors.primary else colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun MenuChoice(
    label: String, checked: Boolean, tv: Boolean, modifier: Modifier = Modifier,
    description: String? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.medium
    val bg = when {
        tv && focused -> colors.primaryContainer
        checked && !tv -> colors.surfaceContainerHigh
        else -> Color.Transparent
    }
    Row(modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.tvFocusRing(tv, shape)
        .clip(shape).background(bg, shape).selectable(checked, role = Role.RadioButton, onClick = onClick)
        .heightIn(min = if (tv) 68.dp else 56.dp).padding(horizontal = 16.dp, vertical = if (description == null) 10.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(checked, onClick = null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, fontWeight = FontWeight.Medium, color = if (checked && !tv) colors.primary else colors.onSurface,
                fontSize = if (tv) 21.sp else 16.sp, lineHeight = if (tv) 28.sp else 22.sp)
            if (description != null) Text(description, fontSize = if (tv) 18.sp else 14.sp,
                lineHeight = if (tv) 24.sp else 20.sp, color = colors.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MenuSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
    ) {
        // Keep the grip inside the sheet so keyboard focus cannot obscure its title with a tooltip.
        val close = appText(R.string.watch_close)
        Box(Modifier.align(Alignment.CenterHorizontally).size(64.dp, 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onDismiss)
            .semantics {
                contentDescription = close
                dismiss { onDismiss(); true }
            }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(36.dp, 4.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(2.dp)))
        }
        content()
    }
}

@Composable
internal fun <T> MenuPicker(
    title: String, tv: Boolean, selected: T, options: List<Pair<T, String>>,
    onDismiss: () -> Unit, hint: String = appText(R.string.menu_applies), onSelect: (T) -> Unit,
) {
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = if (tv) 24.dp else 20.dp).padding(top = if (tv) 24.dp else 0.dp, bottom = 20.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
                fontSize = if (tv) 28.sp else 24.sp)
            Text(if (tv) appText(R.string.menu_remote) else hint, Modifier.padding(top = 4.dp, bottom = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = if (tv) 20.sp else 14.sp,
                lineHeight = if (tv) 27.sp else 20.sp)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                options.forEach { (id, label) ->
                    val checked = selected == id
                    MenuChoice(label, checked, tv, Modifier.tvDialogStartFocus(tv && checked)) {
                        onDismiss()
                        if (!checked) onSelect(id)
                    }
                }
            }
        }
    }
    if (tv) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.width(tvUnit(556f)).onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) {
                    onDismiss()
                    true
                } else false
            }, shape = RoundedCornerShape(24.dp)) { body() }
        }
    } else {
        MenuSheet(onDismiss, body)
    }
}

@Composable
internal fun MenuDialog(
    title: String, text: String, tv: Boolean, onDismiss: () -> Unit,
    choices: (@Composable ColumnScope.() -> Unit)? = null,
    actions: @Composable ColumnScope.() -> Unit,
) {
    val config = LocalConfiguration.current
    val scale = LocalDensity.current.fontScale
    val compact = !tv && (config.screenWidthDp < 360 || scale > 1.15f)
    val pinActions = choices != null && !tv && config.screenHeightDp / scale >= 420
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(if (compact) 12.dp else 24.dp).widthIn(max = if (tv) 530.dp else 420.dp),
            shape = MaterialTheme.shapes.extraLarge) {
            val scroll = Modifier.verticalScroll(rememberScrollState())
            val spacing = Arrangement.spacedBy(12.dp)
            Column(Modifier.fillMaxWidth().then(if (pinActions) Modifier else scroll)
                .padding(if (compact) 14.dp else 22.dp), verticalArrangement = spacing) {
                Column(if (pinActions) Modifier.weight(1f, fill = false).then(scroll) else Modifier,
                    verticalArrangement = spacing) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = if (tv) 19.sp else 15.sp, lineHeight = if (tv) 26.sp else 22.sp)
                    choices?.invoke(this)
                }
                actions()
            }
        }
    }
}

@Composable
internal fun <T> SelectSetting(
    icon: ImageVector, title: String, tv: Boolean, selected: T, options: List<Pair<T, String>>,
    hint: String = appText(R.string.menu_applies), modifier: Modifier = Modifier, onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected } ?: options.first()
    MenuRow(icon, title, tv, value = current.second, modifier = modifier) { open = true }
    if (open) MenuPicker(title, tv, current.first, options, { open = false }, hint, onSelect)
}
