package dev.mjwatch.core

import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.*
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun endpoint(raw: String): HttpUrl {
    val u=raw.trim().toHttpUrl()
    require(u.username.isEmpty() && u.password.isEmpty() && u.query == null && u.fragment == null) { appTextOr(R.string.core_enter_a_url_without_credentials_a_query, "URL: без логина, query и fragment") }
    return u
}
fun HttpUrl.child(path: String): HttpUrl = newBuilder().addPathSegments(path.trimStart('/')).build()
fun HttpUrl.origin() = "$scheme://$host:$port"
class NetworkPolicyFailure(message:String):IOException(message)

/** All catalog, search and playback requests must stay on the selected MJ server. */
internal fun guardedClient(config: Config): OkHttpClient {
    val origin = config.managedUrl.takeIf { !config.demo && it.isNotBlank() }?.let { endpoint(it).origin() }
    return OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        .addInterceptor { chain ->
            val request = chain.request()
            if (!request.url.isHttps || request.url.origin() != origin)
                throw NetworkPolicyFailure(appTextOr(R.string.core_this_address_is_not_allowed, "Не разрешённый адрес"))
            chain.proceed(if (request.header("User-Agent") == null)
                request.newBuilder().header("User-Agent", "MJWatch (Android)").build() else request)
        }.build()
}

class HttpFailure(val status:Int,val retryAfterSeconds:Long?=null,val responseBody:String?=null):IOException(
    when (status) {
        401 -> appTextOr(R.string.core_http_401_the_server_requires_authentication, "HTTP 401: сервер требует авторизацию")
        403 -> appTextOr(R.string.core_http_403_access_denied_check_whether_your,
            "HTTP 403: сервер запрещает доступ. Проверьте доступность API из вашей сети и требования сервиса")
        429 -> if (retryAfterSeconds == null) {
            appTextOr(R.string.core_http_429_too_many_requests, "HTTP 429: слишком частые запросы. Подождите и повторите поиск")
        } else {
            appTextOr(R.string.core_http_429_retry_after,
                "HTTP 429: слишком частые запросы. Повторите через $retryAfterSeconds с", retryAfterSeconds)
        }
        in 300..399 -> appTextOr(R.string.core_http_redirects_are_blocked_enter_the_final,
            "HTTP $status: перенаправление запрещено; укажите конечный адрес", status)
        else -> appTextOr(R.string.core_the_server_returned_http, "Сервер ответил HTTP $status", status)
    }
)
internal fun Response.toHttpFailure(): HttpFailure {
    val retry = header("Retry-After")?.let { value ->
        value.toLongOrNull() ?: runCatching {
            java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() -
                java.time.Instant.now().epochSecond
        }.getOrNull()
    }?.coerceAtLeast(0)
    val details = try { peekBody(65536).string() } catch (_: IOException) { null }
    return HttpFailure(code, retry, details)
}
suspend fun OkHttpClient.bytes(request: Request, limit: Long = 10L*1024*1024): ByteArray = suspendCancellableCoroutine { c ->
    val call=newCall(request); c.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if(c.isActive) c.resumeWithException(if(e is NetworkPolicyFailure) e else IOException(when(e) { is java.net.UnknownHostException -> appTextOr(R.string.core_server_name_not_found_for_a_local, "Имя сервера не найдено. Для .local попробуйте IP-адрес"); is javax.net.ssl.SSLException -> appTextOr(R.string.core_the_server_s_tls_certificate_could_not, "Не удалось проверить TLS-сертификат сервера"); is java.net.SocketTimeoutException -> appTextOr(R.string.core_the_server_response_timed_out, "Время ожидания сервера истекло"); is java.net.ConnectException -> appTextOr(R.string.core_could_not_connect_check_the_address_and, "Не удалось подключиться. Проверьте адрес, порт и доступ из сети устройства"); else -> appTextOr(R.string.core_the_network_is_unavailable_or_the_connection, "Сеть недоступна или соединение прервано") }, e)) }
        override fun onResponse(call: Call, response: Response) {
            try { response.use { r ->
                if(!r.isSuccessful) throw r.toHttpFailure()
                val b=r.body ?: throw IOException(appTextOr(R.string.core_empty_response, "Пустой ответ"))
                require(b.contentLength() <= limit) { appTextOr(R.string.core_the_response_exceeds_the_size_limit, "Ответ превышает лимит") }
                val output=java.io.ByteArrayOutputStream(); b.byteStream().use { input ->
                    val buffer=ByteArray(8192); var total=0L
                    while(true) { val n=input.read(buffer); if(n<0) break; total+=n; require(total<=limit) { appTextOr(R.string.core_the_response_exceeds_the_size_limit, "Ответ превышает лимит") }; output.write(buffer,0,n) }
                }
                if(c.isActive) c.resume(output.toByteArray())
            } } catch(e: Exception) { if(c.isActive) c.resumeWithException(e) }
        }
    })
}
class ManagedReleases(private val api: ManagedApi, private val diagnostics: Diagnostics? = null) : ReleaseRepository {
    private val config get() = api.config
    private suspend fun managedSearch(query:String,cursor:String?=null,
        onProgress:(suspend (List<Release>)->Unit)?=null):JSONObject {
        val encoded=java.net.URLEncoder.encode(query,"UTF-8")
        val next=cursor?.let {"&cursor="+java.net.URLEncoder.encode(it,"UTF-8")}.orEmpty()
        val raw=if(config.releaseSearchMode==ReleaseSearchMode.Raw) "&raw=1" else ""
        try {
            val path="search/releases?query=$encoded&pageSize=20&provider=prowlarr$raw$next"
            val result=if(onProgress!=null&&cursor==null&&query.isNotBlank()) {
                api.progressiveReleaseSearch("$path&progress=1") {partial -> onProgress(prowlarrReleases(partial))}
            } else api.authorized(path)
            check(result.optString("provider")=="prowlarr") {
                appTextOr(R.string.core_update_mjwatch_server_to_search_for_releases, "Обновите сервер MJWatch для поиска раздач.")
            }
            return result
        } catch(e:HttpFailure) {
            if(cursor!=null&&e.status==409) throw IOException(appTextOr(R.string.core_the_results_have_expired_search_again, "Результаты устарели. Повторите поиск."),e)
            if(e.status==404) throw IOException(appTextOr(R.string.core_update_mjwatch_server_to_search_for_releases, "Обновите сервер MJWatch для поиска раздач."),e)
            throw e
        }
    }

    override suspend fun check(): String {
        managedSearch("")
        return appTextOr(R.string.core_prowlarr_torrent_trackers_are_configured, "Prowlarr: торрент-трекеры настроены")
    }

    override suspend fun search(query: String): SearchResult = searchPage(query)

    suspend fun searchPage(
        query: String, page: Int = 0, cursor: String? = null,
        onProgress: (suspend (List<Release>) -> Unit)? = null,
    ): SearchResult {
        if (page > 0 && cursor == null) return SearchResult(emptyList())
        val started = System.nanoTime()
        return try {
            withTimeout(40_000L) {
                val data = managedSearch(query, cursor, onProgress)
                val next = data.optString("nextCursor").takeIf { it.isNotBlank() }
                val releases = prowlarrReleases(data).distinctBy {
                    if (config.releaseSearchMode == ReleaseSearchMode.Raw) it.id else it.hash ?: it.id
                }
                val failures = data.optJSONArray("failedTrackers")?.let { trackers ->
                    (0 until trackers.length()).map { appTextOr(R.string.core_release_tracker_failed,
                        "${trackers.getString(it)}: Не удалось получить раздачи", trackers.getString(it)) }
                }.orEmpty()
                SearchResult(releases, failures, more = next != null, nextCursor = next)
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            diagnostics?.failure(Diagnostics.Event.RELEASE_SEARCH, e, (System.nanoTime() - started) / 1_000_000)
            val message = if (e is TimeoutCancellationException)
                appTextOr(R.string.core_request_timed_out, "MJ Watch: Время ожидания истекло", "MJ Watch")
            else safeError(e)
            SearchResult(emptyList(), listOf(message))
        }
    }

    suspend fun resolve(release: Release): TorrentInput {
        val raw = release.download ?: error(appTextOr(R.string.core_no_magnet_link_or_torrent_file, "Нет magnet или torrent"))
        require(raw.startsWith("prowlarr:") && release.id.startsWith("prowlarr:")) {
            appTextOr(R.string.core_invalid_release_link, "Некорректная ссылка на раздачу")
        }
        val body = api.prowlarrTorrent(raw.removePrefix("prowlarr:"))
        if(body.firstOrNull()?.toInt()==109) {val magnet=String(body);validateMagnet(magnet);return TorrentInput.Magnet(magnet)}
        validateTorrent(body); return TorrentInput.File(body)
    }
}
fun validateMagnet(raw:String) {
    require(raw.startsWith("magnet:?")) {appTextOr(R.string.core_invalid_magnet_link, "Некорректный magnet")}
    val hashes=raw.substringAfter('?').split('&').map {java.net.URLDecoder.decode(it,"UTF-8")}.filter {it.startsWith("xt=urn:btih:")}.map {it.substringAfterLast(':')}
    require(hashes.any {it.matches(Regex("(?i)([0-9a-f]{40}|[a-z2-7]{32})"))}) {appTextOr(R.string.core_invalid_info_hash, "Некорректный infoHash")}
}
fun validateTorrent(bytes: ByteArray) {
    require(bytes.size<=10*1024*1024&&bytes.firstOrNull()?.toInt()==100) {appTextOr(R.string.core_the_response_is_not_a_torrent_file, "Ответ не является .torrent")}
    var i=0;var info=false
    fun string():ByteArray {
        val start=i
        while(i<bytes.size&&bytes[i].toInt() in 48..57) i++
        require(i<bytes.size&&bytes[i].toInt()==58&&i>start) {appTextOr(R.string.core_invalid_bencode, "Некорректный bencode")}
        val length=String(bytes,start,i-start);require(length=="0"||!length.startsWith('0'))
        val n=length.toInt();i++;require(n>=0&&n<=bytes.size-i)
        return bytes.copyOfRange(i,i+n).also {i+=n}
    }
    fun parse(depth:Int) {
        require(depth<64&&i<bytes.size) {appTextOr(R.string.core_invalid_bencode, "Некорректный bencode")}
        when(bytes[i].toInt().toChar()) {
            'd' -> {
                i++;val keys=mutableSetOf<String>()
                while(i<bytes.size&&bytes[i].toInt()!=101) {
                    val key=string();require(key.size<=1024&&keys.add(String(key)))
                    if(depth==0&&String(key)=="info") {require(i<bytes.size&&bytes[i].toInt()==100);info=true}
                    parse(depth+1)
                }
                require(i<bytes.size);i++
            }
            'l' -> {i++;while(i<bytes.size&&bytes[i].toInt()!=101) parse(depth+1);require(i<bytes.size);i++}
            'i' -> {
                i++;val start=i;while(i<bytes.size&&bytes[i].toInt()!=101) i++
                require(i<bytes.size);val value=String(bytes,start,i-start)
                require(value.matches(Regex("0|-?[1-9][0-9]*"))&&value.toLongOrNull()!=null);i++
            }
            in '0'..'9' -> string()
            else -> error(appTextOr(R.string.core_invalid_bencode, "Некорректный bencode"))
        }
    }
    parse(0);require(info&&i==bytes.size) {appTextOr(R.string.core_the_torrent_has_no_info_dictionary_or, "В torrent нет info или есть лишние данные")}
}

fun playbackRepositories(
    config: Config, secrets: SecretStore, diagnostics: Diagnostics? = null,
    managedApi: ManagedApi = ManagedApi(config, secrets),
): Pair<ReleaseRepository, StreamGateway> {
    require(config.historyEnabled && config == managedApi.config)
    val releases = ManagedReleases(managedApi, diagnostics)
    return releases to ManagedGateway(managedApi, releases)
}

data class TorrentPlaybackStats(
    val downloadBytesPerSecond:Double?,
    val activePeers:Int?,
    val totalPeers:Int?,
    val connectedSeeders:Int?,
    val cachedBytes:Long? = null,
)

/** Passive status for the selected torrent. TorrServer exposes these counters for the torrent as a whole. */
class TorrentPlaybackStatsSource(private val api: ManagedApi?) {
    constructor(config: Config, secrets: SecretStore) :
        this(if (config.historyEnabled) ManagedApi(config, secrets) else null)

    suspend fun read(handle: String, fileId: Int): TorrentPlaybackStats? {
        if (api == null || fileId <= 0 || !handle.matches(managedHandle)) return null
        return parseTorrentPlaybackStats(api.authorized("playback/$handle/stats?file=$fileId"))
    }

    private companion object {
        val managedHandle = Regex("[A-Za-z0-9_-]{43}")
    }
}

private fun parseTorrentPlaybackStats(data:JSONObject):TorrentPlaybackStats? {
    fun number(key:String)=(data.opt(key) as? Number)?.toDouble()?.takeIf {it.isFinite()&&it>=0}
    fun count(key:String)=number(key)?.takeIf {it<=Int.MAX_VALUE&&it%1==0.0}?.toInt()
    val cachedBytes=number("preloaded_bytes")?.takeIf {it<Long.MAX_VALUE.toDouble()&&it%1==0.0}?.toLong()
    val stats=TorrentPlaybackStats(number("download_speed"),count("active_peers"),count("total_peers"),count("connected_seeders"),cachedBytes)
    return stats.takeIf {it.downloadBytesPerSecond!=null||it.activePeers!=null||it.totalPeers!=null||it.connectedSeeders!=null||it.cachedBytes!=null}
}

fun safeError(e: Throwable): String = when(e) {
    is HttpFailure -> when(runCatching {JSONObject(e.responseBody ?: "{}").optString("code")}.getOrDefault("")) {
        "migration_in_progress"->appTextOr(R.string.core_the_server_is_moving_the_app_will, "Идёт перенос сервера. Приложение повторит подключение.")
        "provider_disabled"->appTextOr(R.string.core_the_owner_disabled_the_catalog_you_can, "Каталог выключен владельцем. Поиск раздач и просмотр доступны.")
        "credential_missing"->appTextOr(R.string.core_the_owner_has_not_configured_tmdb_yet, "Владелец ещё не настроил TMDB")
        "prowlarr_unavailable"->appTextOr(R.string.core_prowlarr_is_not_responding_check_the_service, "Prowlarr не отвечает. Проверьте службу на сервере.")
        "prowlarr_not_configured"->appTextOr(R.string.core_ask_your_administrator_to_configure_and_enable, "Попросите администратора настроить и активировать Prowlarr на сервере.")
        "prowlarr_indexer_required"->appTextOr(R.string.core_enable_a_torrent_tracker_that_supports_search, "Включите торрент-трекер с поддержкой поиска в Prowlarr.")
        "prowlarr_tracker_update_failed"->appTextOr(R.string.core_prowlarr_tracker_update_failed, "Prowlarr не подтвердил изменение. Обновите список трекеров.")
        "prowlarr_download_failed","invalid_release"->appTextOr(R.string.core_prowlarr_did_not_return_the_release_search, "Prowlarr не вернул раздачу. Повторите поиск или проверьте настройки трекера.")
        "credential_rejected","provider_credential_rejected"->appTextOr(R.string.core_tmdb_rejected_the_key_the_previous_key, "TMDB отклонил ключ. Прежний ключ не заменён.")
        "provider_rate_limited"->e.retryAfterSeconds?.let {appTextOr(R.string.core_tmdb_rate_limit_reached_try_again_in, "TMDB ограничил запросы. Повторите через $it с.", it)}
            ?: appTextOr(R.string.core_tmdb_rate_limit_reached_try_again_later, "TMDB ограничил запросы. Повторите позже.")
        "provider_unavailable"->appTextOr(R.string.core_tmdb_is_temporarily_unavailable_you_can_still, "TMDB временно недоступен. Поиск раздач работает.")
        "admin_required"->appTextOr(R.string.core_this_operation_requires_administrator_access, "Для этой операции нужны права администратора")
        "owner_password_required"->appTextOr(R.string.core_set_an_owner_password_under_maintenance_first, "Сначала задайте пароль владельца в разделе «Обслуживание».")
        "reauthentication_required"->appTextOr(R.string.core_check_the_owner_account_password, "Проверьте пароль аккаунта владельца.")
        "management_unavailable"->appTextOr(R.string.core_the_https_management_service_is_unavailable_check, "Сервис управления HTTPS недоступен. Проверьте установленную серверную поставку.")
        "management_operation_failed"->appTextOr(R.string.core_the_server_operation_failed, "Серверная операция завершилась ошибкой.")
        "supply_unavailable"->appTextOr(R.string.core_could_not_check_the_latest_server_version, "Не удалось проверить последнюю версию сервера.")
        "revision_conflict","conflict"->appTextOr(R.string.core_the_data_changed_on_another_device_refresh, "Данные изменились на другом устройстве. Перечитайте перед применением.")
        "resync_required","history_epoch_changed"->appTextOr(R.string.core_the_server_state_has_changed_review_the, "Состояние сервера изменилось. Очередь требует проверки.")
        "name_unavailable"->appTextOr(R.string.core_this_name_is_already_taken_choose_another, "Это имя уже используется. Выберите другое.")
        "invalid_name"->appTextOr(R.string.core_enter_a_username_shorten_it_if_it, "Введите имя пользователя. Если имя слишком длинное, сократите его.")
        "last_owner"->appTextOr(R.string.core_the_last_owner_cannot_be_removed_or, "Последнего владельца нельзя удалить или заблокировать")
        "database_quota"->appTextOr(R.string.core_the_database_reached_its_limit_the_data, "База достигла лимита. Данные остаются в очереди устройства.")
        "stream_limit"->appTextOr(R.string.core_the_playback_limit_has_been_reached_stop, "Достигнут лимит просмотров. Остановите видео на другом устройстве или попросите владельца изменить лимиты в настройках TorrServer.")
        "invalid_stream_limits"->appTextOr(R.string.core_choose_a_valid_number_of_simultaneous_streams, "Выберите допустимое количество одновременных просмотров.")
        "playback_outcome_unknown"->appTextOr(R.string.core_the_server_did_not_confirm_the_addition_162, "Результат добавления не подтверждён. Проверьте сервер перед новым запросом.")
        "invalid_credentials"->appTextOr(R.string.core_incorrect_username_or_password, "Неверное имя пользователя или пароль")
        "pairing_expired"->appTextOr(R.string.core_the_tv_code_has_expired_or_was, "Код TV истёк или уже использован. Получите новый код на телевизоре.")
        "pairing_busy"->appTextOr(R.string.core_the_server_cannot_create_a_tv_code, "Сервер пока не может создать код TV. Повторите попытку.")
        "invite_invalid"->appTextOr(R.string.core_the_invitation_has_expired_or_was_already, "Приглашение истекло или уже использовано")
        else->e.message ?: appTextOr(R.string.core_server_error, "Ошибка сервера")
    }
    is java.net.SocketTimeoutException, is TimeoutCancellationException -> appTextOr(R.string.core_request_timed_out_168, "Время ожидания истекло")
    is IllegalArgumentException -> appTextOr(R.string.core_check_the_server_settings, "Проверьте адрес и параметры сервера MJWatch")
    else -> e.message?.takeIf { !it.contains(Regex("(?i)(https?://|magnet:|apikey|authorization)")) }?.take(180) ?: appTextOr(R.string.core_the_request_could_not_be_completed, "Не удалось выполнить запрос")
}
