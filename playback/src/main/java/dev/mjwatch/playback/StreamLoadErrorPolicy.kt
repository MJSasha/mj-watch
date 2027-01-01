@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.mjwatch.playback

import dev.mjwatch.core.appText
import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import dev.mjwatch.core.HttpFailure
import org.json.JSONObject

internal fun streamLimitScope(error:Throwable?):String? {
    for(cause in generateSequence(error){it.cause}) {
        if(cause is HttpFailure&&cause.status==429&&runCatching{JSONObject(cause.responseBody.orEmpty()).optString("code")}.getOrDefault("")=="stream_limit")return "server"
        if(cause !is HttpDataSource.InvalidResponseCodeException||cause.responseCode!=429)continue
        fun header(name:String)=cause.headerFields.entries.firstOrNull{it.key.equals(name,true)}?.value?.firstOrNull()
        val limited=header("X-MJWatch-Error")=="stream_limit"||runCatching{JSONObject(cause.responseBody.toString(Charsets.UTF_8)).optString("code")}.getOrDefault("")=="stream_limit"
        if(limited)return if(header("X-MJWatch-Limit-Scope")=="account")"account" else "server"
    }
    return null
}

internal fun streamWasStopped(error:Throwable?):Boolean =
    generateSequence(error){it.cause}.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().any {cause->
        cause.responseCode==410&&(
            cause.headerFields.entries.any {it.key.equals("X-MJWatch-Error",true)&&"stream_stopped" in it.value}||
                runCatching {JSONObject(cause.responseBody.toString(Charsets.UTF_8)).optString("code")}.getOrDefault("")=="stream_stopped"
        )
    }

internal class StreamLoadErrorPolicy(private val anime: Boolean = false):DefaultLoadErrorHandlingPolicy(3) {
    // Media3 can retry an interrupted byte range while playing samples already in its buffer.
    override fun getRetryDelayMsFor(info:LoadErrorHandlingPolicy.LoadErrorInfo):Long {
        val code = (info.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return if (code == 403 || anime && code == 404 ||
            streamLimitScope(info.exception) != null || streamWasStopped(info.exception)) C.TIME_UNSET
        else super.getRetryDelayMsFor(info)
    }
}

internal fun streamLimitStatus(scope:String)=PlaybackStatus(
    appText(R.string.player_limit_reached),
    appText(
        if(scope=="account") R.string.player_account_playback_limit else R.string.player_server_playback_limit,
        appText(R.string.player_stop_another_stream_to_retry),
    ),
    retry=true,
)
