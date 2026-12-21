package dev.mjwatch.playback

import dev.mjwatch.core.HttpFailure
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException

private fun HttpFailure.remoteCode(): String? =
    runCatching { JSONObject(responseBody.orEmpty()).optString("code") }.getOrNull()

internal fun IOException.isTemporaryRemoteFailure(): Boolean = when (this) {
    is HttpFailure -> status == 408 || status == 429 || status in 500..599 ||
        status == 409 && remoteCode() in setOf("receiver_offline", "receiver_changed")
    else -> sequenceOf(this, cause).any { error ->
        error is SocketException || error is InterruptedIOException || error is EOFException || error is UnknownHostException
    }
}

/** Recover the receiver observation only. Never replay a command against a new receiver instance. */
internal suspend fun observeRemoteTarget(
    read: suspend () -> RemoteTarget,
    reattach: (suspend () -> RemoteTarget)? = null,
): RemoteTarget? = try {
    try {
        read()
    } catch (error: HttpFailure) {
        if (reattach == null || error.status != 409 || error.remoteCode() != "receiver_changed") throw error
        reattach()
    }
} catch (error: IOException) {
    if (error.isTemporaryRemoteFailure()) null else throw error
}
