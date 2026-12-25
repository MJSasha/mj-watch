package dev.mjwatch.core

import org.json.JSONArray
import org.json.JSONObject

/** Display and routing only. Tokens remain in SecretStore under origin + account scope. */
data class SavedAccount(val managedUrl: String, val serverId: String, val userId: String, val name: String) {
    val scope get() = "$serverId:$userId"

    fun applyTo(device: Config) = device.copy(
        demo = false, managedUrl = managedUrl, serverId = serverId, userId = userId,
    )
}

internal fun Config.account(name: String): SavedAccount {
    require(historyEnabled)
    return SavedAccount(managedUrl, serverId, userId, name.ifBlank { userId })
}

internal fun List<SavedAccount>.withActive(current: Config, name: String = ""): List<SavedAccount> {
    if (!current.historyEnabled) return this
    val label = name.ifBlank { firstOrNull { it.scope == current.scope }?.name.orEmpty() }
    return listOf(current.account(label)) + filterNot { it.scope == current.scope }
}

internal fun encodeAccounts(accounts: List<SavedAccount>): String = JSONArray().apply {
    accounts.forEach {
        put(JSONObject().put("managedUrl", it.managedUrl).put("serverId", it.serverId)
            .put("userId", it.userId).put("name", it.name))
    }
}.toString()

internal fun decodeAccounts(raw: String?): List<SavedAccount> {
    val rows = runCatching { JSONArray(raw ?: "[]") }.getOrNull() ?: return emptyList()
    return (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val config = Config(managedUrl = row.optString("managedUrl"), serverId = row.optString("serverId"),
            userId = row.optString("userId"))
        if (config.historyEnabled && runCatching { endpoint(config.managedUrl).isHttps }.getOrDefault(false))
            config.account(row.optString("name")) else null
    }.distinctBy { it.scope }
}
