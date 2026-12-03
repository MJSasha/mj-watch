package dev.mjwatch.core

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

class Diagnostics private constructor(private val app: Context) {
    enum class Event {
        PLAYER_ERROR, DECODER_RECOVERED, PLAYBACK_TIMEOUT, PLAYBACK_PREPARATION,
        RELEASE_SEARCH, CONNECTION_CHECK, SERVER_ACTION, CATALOG, DOWNLOAD, UPDATE_CHECK, UPDATE_DOWNLOAD
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settings = Settings(app)
    private val supported = MutableStateFlow(false)
    val available = supported.asStateFlow()
    private val collecting = MutableStateFlow(false)
    val enabled = collecting.asStateFlow()
    @Volatile private var queue: Channel<JSONObject>? = null

    init {
        scope.launch {
            // The former local-only opt-in did not authorize an upload.
            AtomicFile(File(app.noBackupFilesDir, "diagnostics.txt")).delete()
            combine(settings.config, settings.diagnosticsUploadScope) { config, consent ->
                val target = config.takeIf { it.historyEnabled }?.let {
                    Config(connectionMode = "managed", managedUrl = it.managedUrl, serverId = it.serverId, userId = it.userId)
                }
                target to (target != null && consent == target.scope)
            }.distinctUntilChanged().collectLatest { (target, allowed) ->
                supported.value = target != null
                if (target == null || !allowed) return@collectLatest

                val pending = Channel<JSONObject>(64, BufferOverflow.DROP_OLDEST)
                queue = pending
                collecting.value = true
                try {
                    val api by lazy { ManagedApi(target, SecretStore(app)) }
                    for (first in pending) {
                        delay(30_000)
                        val batch = JSONArray().put(first)
                        while (batch.length() < 20) {
                            batch.put(pending.tryReceive().getOrNull() ?: break)
                        }
                        try {
                            val current = settings.config.first()
                            if (current.scope != target.scope || current.managedUrl != target.managedUrl ||
                                settings.diagnosticsUploadScope.first() != target.scope) break
                            api.authorized("diagnostics", "POST", uploadBody(batch))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // A failed upload is best effort. No disk writes or retry storm.
                        }
                    }
                } finally {
                    queue = null
                    pending.cancel()
                    collecting.value = false
                }
            }
        }
    }

    suspend fun setEnabled(value: Boolean) {
        val config = settings.config.first()
        if (!config.historyEnabled) throw IOException(appTextOr(R.string.core_diagnostics_are_available_with_an_mjwatch_server, "Диагностика доступна с сервером MJWatch"))
        settings.setDiagnosticsUpload(config.scope, value)
        if (!value) queue?.cancel()
    }

    // Pass only fixed labels, numeric measurements and platform codec identifiers.
    fun record(event: Event, fields: () -> String = { "" }) {
        val pending = queue ?: return
        pending.trySend(diagnosticEvent(event, fields()))
    }

    fun failure(event: Event, error: Throwable, durationMs: Long? = null) = record(event) {
        buildString {
            append("error=").append(error.javaClass.simpleName)
            error.cause?.let { append(" cause=").append(it.javaClass.simpleName) }
            if (error is HttpFailure) append(" http=").append(error.status)
            if (durationMs != null) append(" ms=").append(durationMs)
        }
    }

    private fun uploadBody(events: JSONArray): JSONObject {
        val type = when {
            app.packageName.endsWith(".tv") -> "tv"
            app.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION -> "tv"
            app.resources.configuration.smallestScreenWidthDp >= 600 -> "tablet"
            else -> "phone"
        }
        @Suppress("DEPRECATION")
        val rawVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName
        val version = rawVersion?.takeIf(diagnosticValue::matches) ?: "unknown"
        return JSONObject().put("deviceType", type).put("sdk", Build.VERSION.SDK_INT)
            .put("appVersion", version).put("events", events)
    }

    companion object {
        @Volatile private var instance: Diagnostics? = null

        fun get(context: Context): Diagnostics = instance ?: synchronized(this) {
            instance ?: Diagnostics(context.applicationContext).also { instance = it }
        }
    }
}

private val diagnosticValue = Regex("[A-Za-z0-9_.+-]{1,64}")
private val diagnosticMime = Regex("(video|audio|application|text)/[A-Za-z0-9_.+-]{1,48}")
private val diagnosticKeys = setOf(
    "code", "cause", "error", "http", "mime", "codec", "size", "fps", "decoder", "codec_error",
    "offline", "posMs", "recovery", "previous_recovery", "retry", "ms", "first_frame",
    "local_file_unavailable", "overall_timeout",
)

internal fun diagnosticEvent(event: Diagnostics.Event, source: String): JSONObject {
    val fields = JSONObject()
    for (part in source.take(1600).split(' ')) {
        val key = part.substringBefore('=')
        val value = part.substringAfter('=', "")
        val pattern = if (key == "mime") diagnosticMime else diagnosticValue
        if (key in diagnosticKeys && value != "null" && pattern.matches(value)) fields.put(key, value)
    }
    return JSONObject().put("at", System.currentTimeMillis() / 1000)
        .put("event", event.name).put("fields", fields)
}
