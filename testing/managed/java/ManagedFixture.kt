package dev.mjwatch.core

import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
