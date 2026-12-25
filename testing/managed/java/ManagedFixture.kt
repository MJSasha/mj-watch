package dev.mjwatch.core

import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import org.junit.rules.ExternalResource
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

val fixtureHandle = "H".repeat(43)
const val playbackPath = "/api/v1/playback"
const val searchPath = "/api/v1/search/releases"
val fixtureStreamPath = "$playbackPath/$fixtureHandle/stream"

fun MockWebServer.streamUrl(file: Int = 1) = url("$fixtureStreamPath?file=$file").toString()

fun MockWebServer.startMjServer(): Config {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val password = "test-only".toCharArray()
    val keys = KeyStore.getInstance("PKCS12").apply {
        instrumentation.context.assets.open("offline-loopback-test.p12").use { load(it, password) }
    }
    val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, password) }
    val tls = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
    useHttps(tls.socketFactory, false)
    start()
    val config = Config(managedUrl = url("/").toString(), serverId = "fixture-$port", userId = "viewer", theme = "dark")
    val secrets = SecretStore(instrumentation.targetContext)
    val origin = endpoint(config.managedUrl).origin()
    val cert = Base64.encodeToString(keys.getCertificate("local-test-only").encoded, Base64.NO_WRAP)
    secrets.put("ca:$origin", "-----BEGIN CERTIFICATE-----\n$cert\n-----END CERTIFICATE-----")
    secrets.put("access:$origin:${config.scope}", "fixture-access")
    return config
}

fun RecordedRequest.accountResponse(): MockResponse? {
    val url = requireNotNull(requestUrl)
    return when (url.encodedPath) {
        "/api/v1/me" -> MockResponse().setBody("""{"serverId":"fixture-${url.port}","userId":"viewer","name":"Fixture","role":"user"}""")
        "/api/v1/sync", "/api/v1/snapshot", "/api/v1/mutations", "/api/v1/devices", "/api/v1/remote",
        "/api/v1/metadata/home", "/api/v1/metadata/search" -> MockResponse().setResponseCode(404)
        else -> null
    }
}

fun playbackResponse(hash: String, files: String, handle: String = fixtureHandle) =
    MockResponse().setBody("""{"id":"$handle","hash":"$hash","torrent":{"file_stats":$files}}""")

fun releaseResult(title: String, hash: String, seeds: Int = 1) = JSONObject()
    .put("title", title).put("hash", hash).put("seeds", seeds)
    .put("tracker", "Fixture").put("magnet", "magnet:?xt=urn:btih:$hash")

fun searchResults(vararg releases: JSONObject) = JSONObject()
    .put("provider","prowlarr").put("Results", org.json.JSONArray(releases.toList()))

/** Serve catalogue test data through the real managed session and release parser. */
class CatalogServerFixture : org.junit.rules.ExternalResource() {
    val movieTitle = "Тихая орбита (2026) 720p"
    private val server = MockWebServer()
    lateinit var config: Config
        private set

    override fun before() {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                request.accountResponse()?.let { return it }
                return when (request.requestUrl?.encodedPath) {
                    searchPath -> {
                        val results = DemoReleases.items.mapIndexed { index, item ->
                            releaseResult(if (index == 0) movieTitle else item.title, (index + 1).toString().repeat(40), item.seeds ?: 0)
                        }
                        MockResponse().setBody(searchResults(*results.toTypedArray()).toString())
                    }
                    playbackPath -> {
                        val hash = JSONObject(request.body.readUtf8()).getString("magnet").substringAfter("btih:")
                        val files = DemoGateway.files.map { file ->
                            JSONObject().put("id", file.serverFileId).put("path", file.path).put("length", file.size)
                        }
                        playbackResponse(hash, org.json.JSONArray(files).toString())
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        config = server.startMjServer()
    }

    override fun after() = server.shutdown()
}

/** Two users of the same TLS server, with independently revocable sessions and libraries. */
class AccountServerFixture(private val both: Boolean = false) : ExternalResource() {
    val logins = AtomicInteger()
    @Volatile var expired = ""
    private val server = MockWebServer()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var first: Config
    private val second get() = first.copy(userId = "second")

    private fun tokens(id: String) = JSONObject().put("accessToken", id).put("refreshToken", "refresh-$id")

    override fun before() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath?.removePrefix("/api/v1/")
                val id = request.getHeader("Authorization")?.removePrefix("Bearer ")
                if (path == "auth/login") {
                    logins.incrementAndGet()
                    val credentials = JSONObject(request.body.readUtf8())
                    if (credentials.getString("name") == "Михаил" && credentials.getString("password") == "test-password")
                        return MockResponse().setBody(tokens("second").toString())
                    return MockResponse().setResponseCode(401).setBody("""{"code":"invalid_credentials"}""")
                }
                if (path == "auth/refresh" || id == expired || id !in listOf("viewer", "second"))
                    return MockResponse().setResponseCode(401).setBody("""{"code":"login_required"}""")
                val name = if (id == "viewer") "Анна" else "Михаил"
                val body = when (path) {
                    "me" -> """{"serverId":"${first.serverId}","userId":"$id","name":"$name","role":"user","serverEpoch":"one","historyEpoch":1}"""
                    "metadata/home" -> """{"results":[{"id":42,"media_type":"movie","title":"Тихая орбита","release_date":"2026-01-01","overview":"Экипаж исследовательской станции получает сигнал с заброшенного спутника."}]}"""
                    "snapshot" -> """{"serverEpoch":"one","historyEpoch":1,"cursor":1,"entities":[{"kind":"opening","entityKey":"$id","value":{"id":"$id","title":"Фильм · $name","openedAt":100,"source":"Fixture"},"revision":1}]}"""
                    "sync" -> """{"serverEpoch":"one","historyEpoch":1,"cursor":1,"entities":[]}"""
                    "auth/logout", "devices/self/profile" -> "{}"
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        first = server.startMjServer()
        val secrets = SecretStore(context)
        ManagedApi(first, secrets).saveTokens(tokens(first.userId))
        context.getSharedPreferences("updates", 0).edit().putBoolean("automatic", false).commit()
        runBlocking {
            val settings = Settings(context)
            settings.handleLegacyHistory()
            settings.save(first)
            settings.destination("home")
            if (both) {
                ManagedApi(second, secrets).saveTokens(tokens(second.userId))
                settings.activateAccount(first, second, "Михаил")
                settings.activateAccount(second, first, "Анна")
            }
        }
    }

    override fun after() {
        server.shutdown()
        runBlocking {
            val settings = Settings(context)
            for (config in listOf(first, second)) {
                ManagedApi(config, SecretStore(context)).clearSession()
                if (settings.accounts.first().any { it.scope == config.scope }) {
                    settings.save(config)
                    settings.signOut(config)
                }
            }
        }
    }
}
