package dev.mjwatch.designsystem

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mjwatch.core.HttpFailure
import dev.mjwatch.core.ManagedApi
import dev.mjwatch.core.appText
import dev.mjwatch.core.safeError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal sealed interface ProwlarrPage {
    data object Overview : ProwlarrPage
    data object Catalog : ProwlarrPage
    data class Editor(val id: Int = 0, val template: String = "") : ProwlarrPage {
        val query get() = if (id > 0) "id=$id" else "template=$template"
    }
}

private const val TRACKER_API = "admin/host/prowlarr/tracker"

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

@Composable
internal fun ProwlarrCatalog(api: ManagedApi, tv: Boolean, onSelect: (ProwlarrPage.Editor) -> Unit) {
    var query by remember { mutableStateOf("") }
    var templates by remember { mutableStateOf<List<JSONObject>?>(null) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var limit by remember(query) { mutableIntStateOf(24) }
    LaunchedEffect(api, reload) {
        error = ""
        try {
            templates = api.authorized("$TRACKER_API/catalog").getJSONArray("templates").objects()
                .sortedBy { it.optString("name").lowercase() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = trackerError(failure, missingMeansOldServer = true)
        }
    }
    Text(appText(R.string.prowlarr_add_tracker), style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier.semantics { heading() })
    ServerField(query, { query = it }, appText(R.string.prowlarr_find_tracker))
    LoadingLayout(templates == null && error.isBlank()) {
        if (error.isNotBlank()) {
            OperationMessage(error, error = true)
            Action(appText(R.string.prowlarr_retry), tv, secondary = true) { reload++ }
        } else templates?.let { loaded ->
            val matches = remember(loaded, query) {
                loaded.filter { it.optString("name").contains(query.trim(), ignoreCase = true) }
            }
            if (matches.isEmpty()) Text(appText(R.string.prowlarr_no_templates), style = MaterialTheme.typography.bodyMedium)
            else SettingsGroup(tv) {
                matches.take(limit).forEachIndexed { index, item ->
                    if (index > 0) SettingsDivider()
                    val details = listOf(
                        when (item.optString("privacy").lowercase()) {
                            "public" -> appText(R.string.prowlarr_tracker_public)
                            "private" -> appText(R.string.prowlarr_tracker_private)
                            "semiprivate" -> appText(R.string.prowlarr_tracker_semiprivate)
                            else -> ""
                        },
                        item.optString("language").takeUnless { it == "null" }.orEmpty(),
                    ).filter(String::isNotBlank).joinToString(" · ")
                    SettingsActionRow(Icons.Outlined.Dns, item.getString("name"), details.ifBlank { null }, tv) {
                        onSelect(ProwlarrPage.Editor(template = item.getString("key")))
                    }
                }
            }
            if (matches.size > limit) Action(appText(R.string.prowlarr_show_more), tv, secondary = true) { limit += 24 }
        } ?: ListSkeleton(appText(R.string.management_loading_settings), thumbnail = true)    }

}

private fun trackerError(failure: Exception, missingMeansOldServer: Boolean = false): String {
    if (failure !is HttpFailure) return safeError(failure)
    val data = runCatching { JSONObject(failure.responseBody.orEmpty()) }.getOrNull()
    return when (data?.optString("code")) {
        "prowlarr_tracker_missing" -> appText(R.string.prowlarr_tracker_missing)
        "prowlarr_tracker_changed" -> appText(R.string.prowlarr_tracker_changed)
        "prowlarr_tracker_invalid" -> appText(R.string.prowlarr_tracker_invalid)
        "prowlarr_tag_invalid" -> appText(R.string.prowlarr_tag_invalid)
        "prowlarr_tracker_test_failed" -> appText(R.string.prowlarr_tracker_test_failed)
        "prowlarr_tracker_interactive" -> appText(R.string.prowlarr_non_image_challenge)
        else -> if (failure.status == 404 && missingMeansOldServer) appText(R.string.prowlarr_update_server)
            else safeError(failure)
    }
}

@Composable
internal fun ProwlarrTrackerEditor(
    api: ManagedApi,
    destination: ProwlarrPage.Editor,
    tv: Boolean,
    onDirty: (Boolean) -> Unit,
    onWriting: (Boolean) -> Unit,
    onComplete: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf<JSONObject?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val settings = remember(form) { mutableStateMapOf<String, Any>() }
    val edits = remember(form) { mutableStateMapOf<String, Any>() }
    val badFields = remember { mutableStateListOf<String>() }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var tagLabel by remember { mutableStateOf("") }
    var addingTag by remember { mutableStateOf(false) }
    val newTags = remember(form) { mutableStateListOf<JSONObject>() }
    val isNew = destination.id == 0
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    fun perform(writing: Boolean = false, block: suspend () -> Unit) {
        if (busy) return
        keyboard?.hide()
        busy = true
        if (writing) onWriting(true)
        message = ""
        error = false
        badFields.clear()
        scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                error = true
                message = trackerError(failure, missingMeansOldServer = true)
                val failures = (failure as? HttpFailure)?.responseBody?.let {
                    runCatching { JSONObject(it).optJSONArray("fields") }.getOrNull()
                }
                if (failures != null) for (i in 0 until failures.length()) badFields.add(failures.optString(i))
            } finally {
                busy = false
                if (writing) onWriting(false)
            }
        }
    }
    LaunchedEffect(api, destination, reload) {
        perform { form = api.authorized("$TRACKER_API?${destination.query}") }
    }

    val data = form
    LoadingLayout(data == null) {
        if (data == null) {
            Text(appText(if (isNew) R.string.prowlarr_add_tracker else R.string.prowlarr_edit_tracker),
                style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            if (busy || message.isBlank()) {
                SettingsCard(appText(R.string.prowlarr_tracker_details), Icons.Outlined.Dns, tv) {
                    SettingsFormSkeleton(appText(R.string.management_loading_settings),
                        SettingsLoadingRow.Field, SettingsLoadingRow.Switch, SettingsLoadingRow.Field)
                }
            } else {
                OperationMessage(message, error = true)
                Action(appText(R.string.prowlarr_retry), tv) { reload++ }
            }
            return@LoadingLayout
        }
        val initial = data.getJSONObject("settings")
        val choices = data.optJSONObject("choices")
        val fields = data.optJSONArray("fields").objects()
        fun changeSetting(name: String, value: Any) {
            if (busy) return
            if (value.toString() == initial.opt(name)?.toString()) settings.remove(name) else settings[name] = value
            onDirty(settings.isNotEmpty() || edits.isNotEmpty())
        }
        fun changeField(field: JSONObject, value: Any) {
            if (busy) return
            val name = field.getString("name")
            if (value.toString() == field.opt("value")?.toString()) edits.remove(name) else edits[name] = value
            onDirty(settings.isNotEmpty() || edits.isNotEmpty())
        }
        fun setting(name: String): Any? = settings[name] ?: initial.opt(name)
        fun request() = JSONObject()
            .put("id", destination.id).put("template", destination.template).put("revision", data.getString("revision"))
            .put("settings", JSONObject(if (isNew) initial.toString() else "{}").apply {
                settings.forEach { (name, value) -> put(name, value) }
            })
            .put("fields", JSONObject(edits.toMap()))

        val name = setting("name")?.toString().orEmpty()
        val nameValid = name.isNotBlank() && name.trim().length <= 100
        val priorityValid = (setting("priority")?.toString()?.toIntOrNull() ?: 0) in 1..50
        val profileValid = (setting("appProfileId")?.toString()?.toIntOrNull() ?: 0) > 0
        val fieldsValid = fields.none { field ->
            field.optString("type") == "number" && edits[field.optString("name")]?.let {
                it !is Number && it != JSONObject.NULL
            } == true
        }
        val valid = nameValid && priorityValid && profileValid && fieldsValid
        Text(initial.optString("name").ifBlank { appText(R.string.prowlarr_edit_tracker) },
            style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        SettingsCard(appText(R.string.prowlarr_tracker_details), Icons.Outlined.Dns, tv) {
            ServerField(name, { changeSetting("name", it) }, appText(R.string.prowlarr_tracker_name))
            SettingsToggle(appText(R.string.prowlarr_enable_tracker), setting("enable") == true, { changeSetting("enable", it) })
            TrackerChoice(appText(R.string.prowlarr_sync_profile), setting("appProfileId"),
                choices?.optJSONArray("appProfileId").objects(), false, tv, !busy) { changeSetting("appProfileId", it) }
        }

        @Composable fun Field(field: JSONObject) {
            val fieldName = field.optString("name")
            if (fieldName.isBlank()) return
            val value = edits[fieldName] ?: field.opt("value")
            if (field.optString("hidden") == "hiddenIfNotSet" &&
                (value == null || value == JSONObject.NULL || value == "" || value == false) && !field.optBoolean("hasValue")) return
            val label = field.optString("label").ifBlank { fieldName }
            val type = field.optString("type")
            var options by remember(fieldName) { mutableStateOf(field.optJSONArray("selectOptions").objects()) }
            var openOptions by remember(fieldName) { mutableStateOf(false) }
            when {
                type == "info" -> {
                    val plain = android.text.Html.fromHtml(value?.toString().orEmpty(), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()
                    if (plain.isNotBlank()) SettingsHint(plain)
                }
                type == "cardigannCaptcha" -> {
                    var image by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
                    ServerField(value?.toString().orEmpty(), { changeField(field, it) }, label)
                    image?.let { Image(it, contentDescription = appText(R.string.prowlarr_captcha_image),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)) }
                    Action(appText(R.string.prowlarr_load_captcha), tv, secondary = true, enabled = !busy) {
                        perform {
                            val base64 = api.authorized("$TRACKER_API/captcha", "POST", request().put("field", fieldName))
                                .getString("imageData")
                            val bytes = Base64.decode(base64, Base64.DEFAULT)
                            val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, dimensions)
                            check(dimensions.outWidth in 1..1024 && dimensions.outHeight in 1..1024) {
                                appText(R.string.prowlarr_non_image_challenge)
                            }
                            image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                            check(image != null) { appText(R.string.prowlarr_non_image_challenge) }
                        }
                    }
                }
                type in setOf("action", "oauth", "oAuth", "device", "captcha") ->
                    SettingsHint(appText(R.string.prowlarr_interactive_field, label))
                field.optBoolean("secret") -> {
                    ServerSecret(value?.toString().orEmpty(), { text ->
                        if (text.isEmpty() && field.optBoolean("hasValue")) {
                            edits.remove(fieldName)
                            onDirty(settings.isNotEmpty() || edits.isNotEmpty())
                        } else changeField(field, text)
                    }, label)
                    if (field.optBoolean("hasValue")) {
                        val clearing = edits[fieldName] == ""
                        Text(appText(if (clearing) R.string.prowlarr_secret_will_clear else R.string.prowlarr_secret_saved),
                            style = MaterialTheme.typography.bodySmall)
                        if (value?.toString().isNullOrEmpty()) TextButton(enabled = !busy, modifier = Modifier.tvFocusRing(tv),
                            onClick = {
                                if (clearing) edits.remove(fieldName) else changeField(field, "")
                                onDirty(settings.isNotEmpty() || edits.isNotEmpty())
                            }) {
                            Text(appText(if (clearing) R.string.prowlarr_keep_secret else R.string.prowlarr_clear_secret))
                        }
                    }
                }
                type == "checkbox" -> SettingsToggle(label, value == true, { changeField(field, it) })
                options.isNotEmpty() || type == "select" || type == "tagSelect" || field.optBoolean("dynamic") -> {
                    val multi = value is JSONArray || type == "tagSelect"
                    val dynamic = field.optBoolean("dynamic")
                    TrackerChoice(label, value, options, multi, tv, !busy, openOptions,
                        onOpen = {
                            if (dynamic) perform {
                                options = api.authorized("$TRACKER_API/options", "POST", request().put("field", fieldName))
                                    .optJSONArray("options").objects()
                                openOptions = true
                            } else openOptions = true
                        },
                        onClose = { openOptions = false },
                        onChange = { changeField(field, it) })
                }
                type == "number" -> TrackerNumber(label, value?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty(),
                    field.optBoolean("isFloat"), field.optString("unit"), fieldName in badFields) {
                    val numeric = if (field.optBoolean("isFloat")) it.toDoubleOrNull()?.takeIf(Double::isFinite)
                        else it.toLongOrNull()
                    changeField(field, numeric ?: if (it.isBlank()) JSONObject.NULL else it)
                }
                else -> {
                    val text = if (value is JSONArray) (0 until value.length()).joinToString(", ") { value.optString(it) }
                        else value?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
                    ServerField(text, { changed ->
                        val replacement = if (value is JSONArray || type == "tag")
                            JSONArray(changed.split(',').map(String::trim).filter(String::isNotEmpty))
                        else changed
                        changeField(field, replacement)
                    }, label)
                }
            }
            field.optString("helpText").takeIf { it.isNotBlank() && type != "info" }?.let {
                Text(android.text.Html.fromHtml(it, android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim(),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (fieldName in badFields) Text(appText(R.string.prowlarr_field_rejected),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        val mainFields = fields.filterNot { it.optBoolean("advanced") }
        if (mainFields.isNotEmpty()) SettingsCard(appText(R.string.prowlarr_connection_fields), Icons.Outlined.Dns, tv) {
            mainFields.forEach { key(it.optString("name")) { Field(it) } }
        }
        SettingsDisclosure(appText(R.string.management_advanced_settings), appText(R.string.prowlarr_advanced_summary),
            Icons.Outlined.Tune, tv) {
            TrackerNumber(appText(R.string.prowlarr_priority), setting("priority")?.toString().orEmpty(),
                false, "", !priorityValid) { changeSetting("priority", it.toIntOrNull() ?: it) }
            if (data.optBoolean("supportsRedirect")) SettingsToggle(appText(R.string.prowlarr_redirect),
                setting("redirect") == true, { changeSetting("redirect", it) })
            val clients = choices?.optJSONArray("downloadClientId").objects()
            val none = JSONObject().put("value", 0).put("name", appText(R.string.prowlarr_default_client))
            TrackerChoice(appText(R.string.prowlarr_download_client), setting("downloadClientId") ?: 0,
                listOf(none) + clients, false, tv, !busy) { changeSetting("downloadClientId", it) }
            TrackerChoice(appText(R.string.prowlarr_tags), setting("tags"),
                choices?.optJSONArray("tags").objects() + newTags, true, tv, !busy) { changeSetting("tags", it) }
            TextButton(enabled = !busy, modifier = Modifier.tvFocusRing(tv), onClick = { addingTag = true }) {
                Text(appText(R.string.prowlarr_add_tag))
            }
            fields.filter { it.optBoolean("advanced") }.forEach { key(it.optString("name")) { Field(it) } }
        }
        if (message.isNotBlank()) OperationMessage(message, error = error)
        Action(appText(R.string.management_save), tv, Modifier.fillMaxWidth(),
            enabled = valid && !busy && (isNew || settings.isNotEmpty() || edits.isNotEmpty())) {
            perform(writing = true) {
                api.authorized(TRACKER_API, "POST", request())
                onComplete(appText(R.string.prowlarr_tracker_saved))
            }
        }
        Action(appText(R.string.prowlarr_test_tracker), tv, secondary = true, enabled = valid && !busy) {
            perform {
                api.authorized("$TRACKER_API/test", "POST", request())
                message = appText(R.string.prowlarr_tracker_tested)
            }
        }
        if (!isNew) TextButton(enabled = !busy, modifier = Modifier.tvFocusRing(tv), onClick = { delete = true }) {
            Text(appText(R.string.prowlarr_delete_tracker), color = MaterialTheme.colorScheme.error)
        }
        if (addingTag) AlertDialog(
            onDismissRequest = { addingTag = false },
            title = { Text(appText(R.string.prowlarr_add_tag)) },
            text = { ServerField(tagLabel, { tagLabel = it }, appText(R.string.prowlarr_tag_name)) },
            dismissButton = { TextButton(modifier = Modifier.tvFocusRing(tv),
                onClick = { addingTag = false }) { Text(appText(R.string.management_cancel)) } },
            confirmButton = { TextButton(modifier = Modifier.tvFocusRing(tv), enabled = tagLabel.isNotBlank(), onClick = {
                addingTag = false
                perform(writing = true) {
                    val option = api.authorized("$TRACKER_API/tag", "POST", JSONObject().put("label", tagLabel))
                    val tagId = option.getInt("value")
                    tagLabel = ""
                    if ((choices?.optJSONArray("tags").objects() + newTags).none { it.optInt("value") == tagId }) newTags.add(option)
                    val tags = (setting("tags") as? JSONArray)?.let { JSONArray(it.toString()) } ?: JSONArray()
                    if ((0 until tags.length()).none { tags.optInt(it) == tagId }) tags.put(tagId)
                    settings["tags"] = tags
                    onDirty(true)
                }
            }) { Text(appText(R.string.prowlarr_add_tag)) } },
        )
        if (delete) AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text(appText(R.string.prowlarr_delete_tracker)) },
            text = { Text(appText(R.string.prowlarr_delete_tracker_ask, initial.optString("name"))) },
            dismissButton = { TextButton(modifier = Modifier.tvDialogStartFocus(tv).tvFocusRing(tv),
                onClick = { delete = false }) { Text(appText(R.string.management_cancel)) } },
            confirmButton = { TextButton(modifier = Modifier.tvFocusRing(tv), onClick = {
                delete = false
                perform(writing = true) {
                    api.authorized("$TRACKER_API?${destination.query}&revision=${data.getString("revision")}", "DELETE")
                    onComplete(appText(R.string.prowlarr_tracker_deleted))
                }
            }) { Text(appText(R.string.prowlarr_delete_tracker)) } },
        )    }

}

@Composable
private fun TrackerNumber(label: String, value: String, decimal: Boolean, unit: String, failed: Boolean, onChange: (String) -> Unit) {
    NavigationTextField(value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        suffix = if (unit.isBlank()) null else ({ Text(unit) }), isError = failed,
        modifier = Modifier.fillMaxWidth().tvFieldNavigation().semantics { contentDescription = label },
        shape = MaterialTheme.shapes.small)
}

@Composable
private fun TrackerChoice(
    label: String, value: Any?, options: List<JSONObject>, multiple: Boolean, tv: Boolean, enabled: Boolean,
    open: Boolean = false, onOpen: (() -> Unit)? = null, onClose: (() -> Unit)? = null,
    onChange: (Any) -> Unit,
) {
    var localOpen by remember { mutableStateOf(false) }
    val values = if (value is JSONArray) (0 until value.length()).map { value.get(it) }
        else listOfNotNull(value?.takeUnless { it == JSONObject.NULL })
    val chosen = values.map(Any::toString).toSet()
    val summary = options.filter { it.opt("value")?.toString() in chosen }.joinToString(", ") { it.optString("name") }
    val text = summary.ifBlank { values.joinToString(", ").ifBlank { appText(R.string.prowlarr_choose) } }
    Action("$label: $text", tv, secondary = true,
        enabled = enabled && (options.isNotEmpty() || onOpen != null)) { onOpen?.invoke() ?: run { localOpen = true } }
    if (open || localOpen) {
        val close = onClose ?: { localOpen = false }
        AlertDialog(onDismissRequest = close, title = { Text(label) },
            text = {
                if (options.isEmpty()) Text(appText(R.string.prowlarr_no_options))
                else LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(options) { option ->
                        val item = option.opt("value") ?: return@items
                        PreferenceChoice(option.optString("name"), item.toString() in chosen, tv) {
                            if (multiple) {
                                val next = if (item.toString() in chosen) values.filterNot { it.toString() == item.toString() }
                                    else values + item
                                onChange(JSONArray(next))
                            } else {
                                onChange(item)
                                close()
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close, modifier = Modifier.tvFocusRing(tv)) {
                Text(appText(R.string.management_close))
            } })
    }
}
