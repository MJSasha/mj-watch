package dev.mjwatch.core

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.StringReader
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun endpoint(raw: String): HttpUrl {
    val u=raw.trim().toHttpUrl()
    require(u.username.isEmpty() && u.password.isEmpty() && u.query == null && u.fragment == null) { "URL: без логина, query и fragment" }
    return u
}
fun validateTorznabPath(path:String) {
    require(path.startsWith('/')&&!path.startsWith("//")&&path.none {it in "?\\#%"}&&path.split('/').none {it==".."||it=="."}) {"Некорректный относительный Torznab path"}
}

fun HttpUrl.child(path: String): HttpUrl = newBuilder().addPathSegments(path.trimStart('/')).build()
fun HttpUrl.origin() = "$scheme://$host:$port"
private fun localAddress(a: InetAddress) = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress
class NetworkPolicyFailure(message:String):IOException(message)
fun Config.usesJacred():Boolean = releaseApi=="jacred" || (releaseApi=="auto" && runCatching {endpoint(jackett).host in setOf("jac.red","www.jac.red")}.getOrDefault(false))
internal fun defaultTorznabPath(api:String, source:String) =
    if(api=="prowlarr") "/$source/api" else "/api/v2.0/indexers/$source/results/torznab/api"
internal fun Config.searchIndexerIds() = indexers.split(',').map {it.trim()}.filter {it.isNotEmpty()}.distinct()
fun Config.hasSearchIndexerIds(): Boolean = releaseApi!="prowlarr" || searchIndexerIds().let { ids ->
    ids.isNotEmpty() && ids.all {it.toIntOrNull()?.let {id->id>0}==true && it.all {character->character in '0'..'9'}}
}
/** Applied to control requests, redirects and Media3 via the same OkHttp client. No cross-origin redirects. */
fun guardedClient(config: Config): OkHttpClient {
    val allowed = (listOf(config.jackett, if(config.managed) config.managedUrl else config.torrServer) + if(!config.managed&&config.metadataProvider=="tmdb") listOf("https://api.themoviedb.org", "https://image.tmdb.org") else emptyList()).filter { it.isNotBlank() }.map { endpoint(it).origin() }.toSet()
    return OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
        .dns(object : Dns { override fun lookup(host: String): List<InetAddress> = Dns.SYSTEM.lookup(host).also { addresses ->
            if (allowed.any { it.startsWith("http://$host:") }) if(!config.localHttp || !addresses.all(::localAddress)) throw NetworkPolicyFailure("HTTP разрешён только в локальной сети")
        } })
        .addNetworkInterceptor { chain ->
            if(chain.request().url.scheme=="http") if(chain.connection()?.route()?.socketAddress?.address?.let(::localAddress)!=true) throw NetworkPolicyFailure("Публичный HTTP запрещён. Укажите HTTPS-адрес")
            chain.proceed(chain.request())
        }
        .addInterceptor { chain ->
            val r=chain.request(); if(r.url.origin() !in allowed) throw NetworkPolicyFailure("Не разрешённый адрес")
            if(r.url.scheme != "https" && !config.localHttp) throw NetworkPolicyFailure("Включите «Разрешить HTTP» в настройках подключений")
            chain.proceed(if(r.header("User-Agent")==null) r.newBuilder().header("User-Agent","MJWatch/0.2.1 (Android)").build() else r)
        }.build()
}
class HttpFailure(val status:Int,val retryAfterSeconds:Long?=null,val responseBody:String?=null):IOException(when(status) {401 -> "HTTP 401: сервер требует авторизацию";403 -> "HTTP 403: сервер запрещает доступ. Проверьте доступность API из вашей сети и требования сервиса";429 -> "HTTP 429: слишком частые запросы. ${retryAfterSeconds?.let {"Повторите через $it с"} ?: "Подождите и повторите поиск"}";in 300..399 -> "HTTP $status: перенаправление запрещено; укажите конечный адрес";else -> "Сервер ответил HTTP $status"})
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
suspend fun OkHttpClient.bytes(request: Request, limit: Long = 10L*1024*1024, allowMagnetRedirect:Boolean=false): ByteArray = suspendCancellableCoroutine { c ->
    val call=newCall(request); c.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if(c.isActive) c.resumeWithException(if(e is NetworkPolicyFailure) e else IOException(when(e) { is java.net.UnknownHostException -> "Имя сервера не найдено. Для .local попробуйте IP-адрес"; is javax.net.ssl.SSLException -> "Не удалось проверить TLS-сертификат сервера"; is java.net.SocketTimeoutException -> "Время ожидания сервера истекло"; is java.net.ConnectException -> "Не удалось подключиться. Проверьте адрес, порт и доступ из сети устройства"; else -> "Сеть недоступна или соединение прервано" }, e)) }
        override fun onResponse(call: Call, response: Response) {
            try { response.use { r ->
                val location=r.header("Location")
                if(allowMagnetRedirect&&r.code in 300..399&&location?.startsWith("magnet:?")==true) {
                    require(location.length<=65536);validateMagnet(location)
                    if(c.isActive) c.resume(location.toByteArray());return
                }
                if(!r.isSuccessful) throw r.toHttpFailure()
                val b=r.body ?: throw IOException("Пустой ответ")
                require(b.contentLength() <= limit) { "Ответ превышает лимит" }
                val output=java.io.ByteArrayOutputStream(); b.byteStream().use { input ->
                    val buffer=ByteArray(8192); var total=0L
                    while(true) { val n=input.read(buffer); if(n<0) break; total+=n; require(total<=limit) { "Ответ превышает лимит" }; output.write(buffer,0,n) }
                }
                if(c.isActive) c.resume(output.toByteArray())
            } } catch(e: Exception) { if(c.isActive) c.resumeWithException(e) }
        }
    })
}
data class Caps(val max: Int = 50, val offset: Boolean = false, val categories: List<String> = emptyList())
object TorznabXml {
    private fun parser(xml: String): XmlPullParser {
        require(!xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true)) { "DTD запрещён" }
        return XmlPullParserFactory.newInstance().apply { isNamespaceAware=true }.newPullParser().apply { setInput(StringReader(xml)) }
    }
    fun caps(xml: String): Caps {
        val p=parser(xml); var max=50; var offset=false; val categories=mutableListOf<String>()
        p.nextTag();require(p.name in setOf("caps","error")) {"Ожидался Torznab caps XML. Для JacRed выберите JacRed JSON"}
        while(p.eventType!=XmlPullParser.END_DOCUMENT) {
            if(p.eventType==XmlPullParser.START_TAG) when(p.name) {
                "error" -> error("Torznab: проверьте API-ключ")
                "search" -> offset=p.getAttributeValue(null,"supportedParams")?.split(',')?.contains("offset")==true
                "limits" -> max=p.getAttributeValue(null,"max")?.toIntOrNull()?.coerceIn(1,50) ?: 50
                "category", "subcat" -> p.getAttributeValue(null,"name")?.let(categories::add)
            }; p.next()
        }; return Caps(max, offset, categories) // Only explicitly advertised pagination is used.
    }
    fun releases(xml: String, source: String): List<Release> {
        val p=parser(xml); val result=mutableListOf<Release>(); var item: MutableMap<String,String>?=null
        val categories=mutableSetOf<Int>()
        p.nextTag();require(p.name in setOf("rss","error")) {"Ожидался Torznab RSS. Проверьте API поиска"}
        while(p.eventType!=XmlPullParser.END_DOCUMENT) {
            if(p.eventType==XmlPullParser.START_TAG) when(p.name) {
                "error" -> error("Torznab: проверьте API-ключ или доступ к источнику")
                "item" -> { require(result.size<500) { "Слишком много результатов" }; item=mutableMapOf();categories.clear() }
                "attr" -> { val name=p.getAttributeValue(null,"name"); val value=p.getAttributeValue(null,"value"); if(name!=null&&value!=null) {
                    if(name.equals("category",true)) value.toIntOrNull()?.let(categories::add)
                    else item?.set(name.lowercase(),value)
                }}
                "enclosure" -> p.getAttributeValue(null,"url")?.let { item?.set("download",it) }
                "title","guid","link","size","pubDate","category" -> if(item!=null) {
                    val name=p.name; val value=p.nextText()
                    if(name=="category") value.toIntOrNull()?.let(categories::add)
                    item[name]=value
                }
            }
            if(p.eventType==XmlPullParser.END_TAG && p.name=="item") {
                val m=item!!; val title=m["title"] ?: "Без названия"; val hash=m["infohash"]?.lowercase()
                val link=m["download"] ?: m["link"]
                val identity=m["guid"] ?: hash ?: link ?: m.toSortedMap().toString()
                val id=java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") {"%02x".format(it)}
                result+=Release("$source:$id", title,source,hash,
                    m["magneturl"] ?: link?.takeIf { it.startsWith("magnet:?") },link?.takeUnless { it.startsWith("magnet:") }, m["size"]?.toLongOrNull(),m["seeders"]?.toIntOrNull(),categories.toSet())
                item=null
            }; p.next()
        }; return result.distinctBy { it.hash ?: it.id }
    }
}
class TorznabRepository(private val config: Config, private val apiKey: String, private val client: OkHttpClient,
    private val internalSearch: ManagedApi? = null, private val diagnostics: Diagnostics? = null) : ReleaseRepository {
    private val permits=Semaphore(3)
    private val caps=java.util.concurrent.ConcurrentHashMap<String,Pair<Long,Caps>>()
    private val sources get():List<String> {
        if(internalSearch!=null) return listOf("all")
        require(config.hasSearchIndexerIds()) {"Укажите числовые ID индексаторов Prowlarr"}
        return config.searchIndexerIds().ifEmpty {listOf("all")}
    }
    private suspend fun managedSearch(api:ManagedApi,query:String,cursor:String?=null):JSONObject {
        val encoded=java.net.URLEncoder.encode(query,"UTF-8")
        val next=cursor?.let {"&cursor="+java.net.URLEncoder.encode(it,"UTF-8")}.orEmpty()
        val raw=if(config.releaseSearchMode==ReleaseSearchMode.Raw) "&raw=1" else ""
        if(config.managedSearchProvider==ManagedSearchProvider.JacRed)
            return api.authorized("search/jacred?indexer=all&query=$encoded$raw")
        val prowlarr=config.managedSearchProvider==ManagedSearchProvider.Prowlarr
        val provider=if(prowlarr) "&provider=prowlarr" else ""
        try {
            val result=api.authorized("search/releases?query=$encoded&pageSize=20$provider$raw$next")
            if(prowlarr&&result.optString("provider")!="prowlarr") error("Для выбора Prowlarr обновите сервер MJWatch")
            return result
        }
        catch(e:HttpFailure) {
            if(cursor!=null&&e.status==409) throw IOException("Результаты устарели. Повторите поиск.",e)
            if(e.status!=404||cursor!=null)throw e
        }
        if(prowlarr) error("Для выбора Prowlarr обновите сервер MJWatch")
        try {return api.authorized("search/jacred?indexer=all&query=$encoded$raw")}
        catch(e:HttpFailure) {if(e.status!=404)throw e}
        error("Обновите сервер MJWatch для поиска раздач.")
    }

    private suspend fun jacredReleases(source:String,query:String):List<Release> {
        return JacredJson.releases(String(read(url(source,"search",query))),source)
    }
    private suspend fun read(url:HttpUrl):ByteArray {
        val request=Request.Builder().url(url).build()
        return try {
            try {client.bytes(request)} catch(e:HttpFailure) {
                // Read-only lookup only. Respect long server cooldowns by returning an actionable error.
                if(e.status!=429||(e.retryAfterSeconds ?: 2)>5) throw e
                delay((e.retryAfterSeconds ?: 2)*1000)
                client.bytes(request)
            }
        } catch(e:HttpFailure) {
            if (e.status != 401 && e.status != 403) throw e
            val guidance = if (url.host.removePrefix("www.") == "jac.red" && apiKey.isBlank() && e.status == 403) {
                "Проверьте подключение позже или укажите другой адрес Jackett / JacRed."
            } else {
                "Проверьте API-ключ и права доступа в настройках Jackett / JacRed."
            }
            throw IOException("${url.host} отклонил поиск раздач (HTTP ${e.status}). $guidance", e)
        }
    }
    private fun url(source: String, type: String, query: String? = null): HttpUrl {
        require(Regex("[A-Za-z0-9_-]+").matches(source)) { "Некорректный ID индексатора" }
        val path=if(config.usesJacred()) "/api/v2.0/indexers/$source/results" else config.torznabPaths[source] ?: defaultTorznabPath(config.releaseApi,source);validateTorznabPath(path)
        return endpoint(config.jackett).child(path).newBuilder()
            .apply {
                if(!config.usesJacred()) addQueryParameter("t",type)
                if(apiKey.isNotBlank()) addQueryParameter("apikey",apiKey)
                if(query!=null) addQueryParameter(if(config.usesJacred()) "Query" else "q",query)
            }.build()
    }
    private suspend fun capabilities(source: String): Caps {
        caps[source]?.takeIf { System.currentTimeMillis()-it.first < 86_400_000 }?.let { return it.second }
        return TorznabXml.caps(String(read(url(source,"caps")))).also { caps[source]=System.currentTimeMillis() to it }
    }
    override suspend fun check(): String {
        if(internalSearch!=null) {
            val result=managedSearch(internalSearch,"")
            if(result.optString("provider")=="prowlarr") return "Prowlarr: торрент-трекеры настроены"
            JacredJson.releases(result.toString(),"all")
            return "Внутренний JacRed отвечает"
        }
        if(config.usesJacred()) {
            sources.forEach {jacredReleases(it,"")}
            return "JacRed JSON: подключение проверено"
        }
        sources.forEach { capabilities(it) }; return "${if(config.releaseApi=="prowlarr") "Prowlarr" else "Torznab"}: проверено источников ${sources.size}"
    }
    override suspend fun search(query: String): SearchResult = searchPage(query)
    suspend fun searchPage(query:String,page:Int=0,onlySources:Set<String>?=null,cursor:String?=null):SearchResult = supervisorScope {
        val selected=sources.filter {onlySources==null||it in onlySources}
        require(selected.isNotEmpty()) {"Добавьте индексаторы в настройках"}
        val managedTimeout=40_000L
        val responses=java.util.concurrent.ConcurrentHashMap<String,SearchResult>()
        val jobs=selected.map {source -> async {permits.withPermit {
            val started=System.nanoTime()
            val result=try {withTimeout(if(internalSearch!=null) managedTimeout else 20_000) {
                if(internalSearch!=null) {
                    if(page>0&&cursor==null) return@withTimeout SearchResult(emptyList())
                    val data=managedSearch(internalSearch,query,cursor)
                    val next=data.optString("nextCursor").takeIf {it.isNotBlank()}
                    val releases=if(data.optString("provider")=="prowlarr") prowlarrReleases(data)
                        else JacredJson.releases(data.toString(),source)
                    return@withTimeout SearchResult(releases,more=next!=null,nextCursor=next)
                }
                if(config.usesJacred()) {
                    return@withTimeout SearchResult(if(page==0) jacredReleases(source,query) else emptyList())
                }
                val cap=capabilities(source)
                if(page>0&&!cap.offset) return@withTimeout SearchResult(emptyList())
                val u=url(source,"search",query).newBuilder().addQueryParameter("limit",cap.max.toString())
                    .apply {if(page>0) addQueryParameter("offset",(page*cap.max).toString())}.build()
                val items=TorznabXml.releases(String(read(u)),source)
                SearchResult(items,more=cap.offset&&items.size>=cap.max)
            }} catch(e:TimeoutCancellationException) {
                diagnostics?.failure(Diagnostics.Event.RELEASE_SEARCH,e,(System.nanoTime()-started)/1_000_000)
                SearchResult(emptyList(),listOf("$source: Время ожидания истекло"))
            }
            catch(e:CancellationException) {throw e}
            catch(e:Exception) {
                diagnostics?.failure(Diagnostics.Event.RELEASE_SEARCH,e,(System.nanoTime()-started)/1_000_000)
                SearchResult(emptyList(),listOf("$source: ${safeError(e)}"))
            }
            responses[source]=result
        }}}
        val complete=withTimeoutOrNull(if(internalSearch!=null) managedTimeout else 25_000) {jobs.awaitAll();true}==true
        if(!complete) {
            jobs.forEach {it.cancel()}
            diagnostics?.record(Diagnostics.Event.RELEASE_SEARCH) {"overall_timeout=true"}
        }
        jobs.forEach {it.join()}
        val results=selected.map {responses[it] ?: SearchResult(emptyList(),listOf("$it: Общий срок поиска истёк"))}
        SearchResult(results.flatMap {it.releases}.distinctBy {
            if(config.releaseSearchMode==ReleaseSearchMode.Raw) it.id else it.hash ?: it.id
        },results.flatMap {it.failures},
            results.any {it.more},results.firstNotNullOfOrNull {it.nextCursor})
    }
    suspend fun resolve(release: Release, managedApi: ManagedApi? = null): TorrentInput {
        val raw=release.download ?: error("Нет magnet или torrent")
        val body=if(raw.startsWith("prowlarr:")&&release.id.startsWith("prowlarr:")&&config.managed) {
            requireNotNull(managedApi).prowlarrTorrent(raw.removePrefix("prowlarr:"))
        } else {
            val u=raw.toHttpUrl()
            require(u.origin()==endpoint(config.jackett).origin()) { "Torrent должен загружаться с настроенного Jackett" }
            client.bytes(Request.Builder().url(u).build(),allowMagnetRedirect=true)
        }
        if(body.firstOrNull()?.toInt()==109) {val magnet=String(body);validateMagnet(magnet);return TorrentInput.Magnet(magnet)}
        validateTorrent(body); return TorrentInput.File(body)
    }
}
fun validateMagnet(raw:String) {
    require(raw.startsWith("magnet:?")) {"Некорректный magnet"}
    val hashes=raw.substringAfter('?').split('&').map {java.net.URLDecoder.decode(it,"UTF-8")}.filter {it.startsWith("xt=urn:btih:")}.map {it.substringAfterLast(':')}
    require(hashes.any {it.matches(Regex("(?i)([0-9a-f]{40}|[a-z2-7]{32})"))}) {"Некорректный infoHash"}
}
fun validateTorrent(bytes: ByteArray) {
    require(bytes.size<=10*1024*1024&&bytes.firstOrNull()?.toInt()==100) {"Ответ не является .torrent"}
    var i=0;var info=false
    fun string():ByteArray {
        val start=i
        while(i<bytes.size&&bytes[i].toInt() in 48..57) i++
        require(i<bytes.size&&bytes[i].toInt()==58&&i>start) {"Некорректный bencode"}
        val length=String(bytes,start,i-start);require(length=="0"||!length.startsWith('0'))
        val n=length.toInt();i++;require(n>=0&&n<=bytes.size-i)
        return bytes.copyOfRange(i,i+n).also {i+=n}
    }
    fun parse(depth:Int) {
        require(depth<64&&i<bytes.size) {"Некорректный bencode"}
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
            else -> error("Некорректный bencode")
        }
    }
    parse(0);require(info&&i==bytes.size) {"В torrent нет info или есть лишние данные"}
}

class TorrServerGateway(private val config: Config, private val auth: String, client: OkHttpClient,
    private val torrents: TorznabRepository) : StreamGateway {
    private val client=client.newBuilder().readTimeout(15,TimeUnit.SECONDS).callTimeout(15,TimeUnit.SECONDS).build()
    private fun request(path: String) = Request.Builder().url(endpoint(config.torrServer).child(path)).apply { if(auth.isNotEmpty()) header("Authorization",auth) }
    override suspend fun check() = String(client.bytes(request("echo").build(),1024)).also { require(it.startsWith("MatriX.")) { "Неизвестная версия TorrServer" } }
    private suspend fun action(json: JSONObject): TorrentHandle = parse(String(client.bytes(request("torrents").post(json.toString().toRequestBody("application/json".toMediaType())).build())))
    override suspend fun add(release: Release): TorrentHandle {
        val input=release.magnet?.let {validateMagnet(it);TorrentInput.Magnet(it)} ?: torrents.resolve(release)
        try {
            return when(input) {
                is TorrentInput.Magnet -> action(JSONObject().put("action","add").put("link",input.link).put("title",release.title).put("save_to_db",false))
                is TorrentInput.File -> {
                    val body=MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("file","input.torrent",input.bytes.toRequestBody("application/x-bittorrent".toMediaType())).build()
                    parse(String(client.bytes(request("torrent/upload").post(body).build())))
                }
            }
        } catch(e: CancellationException) { throw e } catch(e: Exception) {
            if(e is HttpFailure&&e.status in 400..499) throw e
            // An uncertain POST is never blindly retried. Resolve only a known hash.
            release.hash?.let { try { return status(it) } catch(c: CancellationException) { throw c } catch(_:Exception) {} }
            throw IOException("Добавление не подтверждено. Проверьте сервер перед повтором.")
        }
    }
    override suspend fun status(hash: String) = action(JSONObject().put("action","get").put("hash",hash))
    override fun stream(handle: TorrentHandle, file: TorrentFile): StreamRequest {
        require(file.serverFileId>0 && file.serverFileId in handle.fileIds)
        val url=endpoint(config.torrServer).child("stream").newBuilder().addPathSegment(file.path.substringAfterLast('/'))
            .addQueryParameter("link",handle.hash).addQueryParameter("index",file.serverFileId.toString()).addQueryParameter("play","").build()
        return StreamRequest(url.toString(),if(auth.isEmpty()) emptyMap() else mapOf("Authorization" to auth))
    }
    companion object {
        fun parse(raw: String): TorrentHandle {
            val j=if(raw.trimStart().startsWith("[")) JSONArray(raw).also { require(it.length()==1) }.getJSONObject(0) else JSONObject(raw)
            val files=j.optJSONArray("file_stats") ?: JSONArray()
            return TorrentHandle(j.getString("hash"), (0 until files.length()).map { i -> val f=files.getJSONObject(i)
                TorrentFile(f.getInt("id"), f.getString("path"),f.optLong("length")) }.filter { it.serverFileId>0 })
        }
    }
}
private fun torrentObject(raw:String):JSONObject =
    if(raw.trimStart().startsWith("[")) JSONArray(raw).also {require(it.length()==1)}.getJSONObject(0) else JSONObject(raw)

data class TorrentPlaybackStats(
    val downloadBytesPerSecond:Double?,
    val activePeers:Int?,
    val totalPeers:Int?,
    val connectedSeeders:Int?,
    val cachedBytes:Long? = null,
)

/** Passive status for the selected torrent. TorrServer exposes these counters for the torrent as a whole. */
class TorrentPlaybackStatsSource(private val config:Config,secrets:SecretStore) {
    private val managed=if(config.historyEnabled&&!config.demo) ManagedApi(config,secrets) else null
    private val direct=if(!config.managed&&!config.demo&&config.torrServer.isNotBlank()) {
        guardedClient(config.copy(jackett="",metadataProvider="none")).newBuilder().callTimeout(4,TimeUnit.SECONDS).build()
    } else null
    private val directAuth=if(direct!=null) secrets.get("torrAuth:${config.torrServer}") else ""

    suspend fun read(handle:String,fileId:Int):TorrentPlaybackStats? {
        if(fileId<=0) return null
        val data=when {
            managed!=null&&handle.matches(managedHandle)->managed.authorized("playback/$handle/stats?file=$fileId")
            direct!=null&&handle.matches(torrentHash)->{
                val request=Request.Builder().url(endpoint(config.torrServer).child("torrents"))
                    .apply {if(directAuth.isNotBlank()) header("Authorization",directAuth)}
                    .post(JSONObject().put("action","get").put("hash",handle).toString().toRequestBody("application/json".toMediaType()))
                    .build()
                val torrent=torrentObject(String(direct.bytes(request,4L*1024*1024)))
                // These counters belong to the torrent, including while its file list is unavailable.
                if(!torrent.optString("hash").equals(handle,ignoreCase=true)) return null
                torrent
            }
            else->return null
        }
        return parseTorrentPlaybackStats(data)
    }

    private companion object {
        val managedHandle=Regex("[A-Za-z0-9_-]{43}")
        val torrentHash=Regex("[a-fA-F0-9]{40}")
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
        "migration_in_progress"->"Идёт перенос сервера. Приложение повторит подключение."
        "provider_disabled"->"Каталог выключен владельцем. Поиск раздач и просмотр доступны."
        "credential_missing"->"Владелец ещё не настроил TMDB"
        "prowlarr_unavailable"->"Prowlarr не отвечает. Проверьте службу на сервере."
        "prowlarr_not_configured"->"Попросите администратора настроить и активировать Prowlarr на сервере."
        "prowlarr_indexer_required"->"Включите торрент-трекер с поддержкой поиска в Prowlarr."
        "prowlarr_download_failed","invalid_release"->"Prowlarr не вернул раздачу. Повторите поиск или проверьте настройки трекера."
        "jacred_not_installed"->"Настройте источник раздач в разделе «Мой сервер → Поиск раздач»."
        "jacred_unavailable"->"Внутренний JacRed не отвечает. Проверьте его состояние в настройках сервера."
        "jacred_stats_unavailable"->"JacRed не вернул статистику каталога. Повторите попытку."
        "jacred_collect_unavailable"->"Ручной запуск пока недоступен. Загрузите и примените настройки JacRed."
        "jacred_collect_disabled"->"Включите сбор с трекеров в настройках JacRed."
        "jacred_collect_running"->"Сбор уже выполняется."
        "jacred_jobs_unavailable"->"JacRed не вернул список фоновых задач."
        "jacred_job_unsupported"->"Ручной запуск этой задачи недоступен."
        "jacred_job_disabled"->"Для этого трекера запуск сейчас недоступен. Проверьте настройки сбора."
        "jacred_job_busy"->"На этом трекере уже выполняется фоновая задача."
        "jacred_job_login_required"->"JacRed не смог войти на трекер. Проверьте учётные данные в админке JacRed."
        "jacred_job_start_failed"->"JacRed не подтвердил запуск. Проверьте список фоновых задач."
        "credential_rejected","provider_credential_rejected"->"TMDB отклонил ключ. Прежний ключ не заменён."
        "provider_rate_limited"->e.retryAfterSeconds?.let {"TMDB ограничил запросы. Повторите через $it с."}
            ?: "TMDB ограничил запросы. Повторите позже."
        "provider_unavailable"->"TMDB временно недоступен. Поиск раздач работает."
        "admin_required"->"Для этой операции нужны права администратора"
        "owner_password_required"->"Сначала задайте пароль владельца в разделе «Обслуживание»."
        "reauthentication_required"->"Проверьте пароль аккаунта владельца."
        "management_unavailable"->"Сервис управления HTTPS недоступен. Проверьте установленную серверную поставку."
        "management_operation_failed"->"Серверная операция завершилась ошибкой."
        "search_admin_unavailable"->"Веб-админка поисковика недоступна."
        "search_admin_busy"->"Закройте один из открытых сеансов администрирования."
        "supply_unavailable"->"Не удалось проверить последнюю версию сервера."
        "revision_conflict","conflict"->"Данные изменились на другом устройстве. Перечитайте перед применением."
        "resync_required","history_epoch_changed"->"Состояние сервера изменилось. Очередь требует проверки."
        "name_unavailable"->"Это имя уже используется. Выберите другое."
        "invalid_name"->"Введите имя пользователя. Если имя слишком длинное, сократите его."
        "last_owner"->"Последнего владельца нельзя удалить или заблокировать"
        "database_quota"->"База достигла лимита. Данные остаются в очереди устройства."
        "stream_limit"->"Достигнут лимит просмотров. Остановите видео на другом устройстве или попросите владельца изменить лимиты в настройках TorrServer."
        "invalid_stream_limits"->"Выберите допустимое количество одновременных просмотров."
        "playback_outcome_unknown"->"Результат добавления не подтверждён. Проверьте сервер перед новым запросом."
        "invalid_credentials"->"Неверное имя пользователя или пароль"
        "pairing_expired"->"Код TV истёк или уже использован. Получите новый код на телевизоре."
        "pairing_busy"->"Сервер пока не может создать код TV. Повторите попытку."
        "invite_invalid"->"Приглашение истекло или уже использовано"
        else->e.message ?: "Ошибка сервера"
    }
    is java.net.SocketTimeoutException, is TimeoutCancellationException -> "Время ожидания истекло"
    is IllegalArgumentException -> "Проверьте адрес, параметры и разрешение локального HTTP"
    else -> e.message?.takeIf { !it.contains(Regex("(?i)(https?://|magnet:|apikey|authorization)")) }?.take(180) ?: "Не удалось выполнить запрос"
}
