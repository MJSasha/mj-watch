package dev.mjwatch.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.IOException

/** Host administration uses the same authenticated HTTPS connection as account settings. */
class ManagedHost(private val api: ManagedApi) {
    suspend fun read(route: String) = api.authorized("admin/host/$route")

    suspend fun write(route: String, body: JSONObject = JSONObject()) =
        api.authorized("admin/host/$route", "POST", body)

    suspend fun operation(kind: String, operationId: String, request: JSONObject? = null): JSONObject {
        val started = request?.let { write("$kind/start", it) }
        return withTimeout(360_000) {
            var status = started
            while (true) {
                when (status?.optString("state")) {
                    "complete" -> return@withTimeout status.optJSONObject("result") ?: status
                    "failed" -> throw MaintenanceFailure(status.optString("code"))
                }
                delay(1_500)
                status = try {
                    read("$kind/status?operationId=$operationId")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: IOException) {
                    if (failure is HttpFailure && failure.status !in setOf(429, 502, 503, 504)) throw failure
                    null // Restart and update briefly interrupt HTTPS.
                }
            }
            error(appTextOr(R.string.core_operation_status_unavailable, "Недоступное состояние операции"))
        }
    }

    suspend fun installProwlarr(): JSONObject {
        val started = write("prowlarr/install")
        if (started.optString("state") in setOf("failed", "busy")) {
            throw MaintenanceFailure(started.optString("code", started.optString("state")))
        }
        return awaitProwlarr(read("prowlarr/status"))
    }

    suspend fun checkProwlarrUpdate() = write("prowlarr/check")

    suspend fun startProwlarrUpdate(version: String, ownerPassword: String): JSONObject =
        write("prowlarr/update", JSONObject().put("version", version)
            .put("adminPassword", ownerPassword).put("confirmed", true)).getJSONObject("operation")

    suspend fun awaitProwlarr(initial: JSONObject): JSONObject = withTimeout(500_000) {
        var status = initial
        while (status.optJSONObject("operation")?.optString("state") == "running") {
            delay(2_000)
            status = try {
                read("prowlarr/status")
            } catch (failure: IOException) {
                if (failure is HttpFailure && failure.status !in setOf(429, 502, 503, 504)) throw failure
                status // Keep waiting until the server confirms a terminal state.
            }
        }
        status
    }
}
