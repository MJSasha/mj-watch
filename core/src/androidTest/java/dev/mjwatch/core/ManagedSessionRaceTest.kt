package dev.mjwatch.core

import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ManagedSessionRaceTest {
    @Test fun lateRefreshCannotReplaceNewLogin() = race("new")
    @Test fun lateRefreshCannotUndoSignOut() = race("")

    @Test fun concurrentExpiredRequestsRotateOnceAndReuseTheNewSession() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        MockWebServer().use { server ->
            val refreshes = java.util.concurrent.atomic.AtomicInteger()
            val authenticated = java.util.concurrent.atomic.AtomicInteger()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/api/v1/auth/refresh") {
                        refreshes.incrementAndGet()
                        return MockResponse().setBody("""{"accessToken":"fresh","refreshToken":"rotated","expiresIn":900}""")
                    }
                    if (request.getHeader("Authorization") != "Bearer fresh") return MockResponse().setResponseCode(401)
                    authenticated.incrementAndGet()
                    return request.accountResponse() ?: MockResponse().setResponseCode(404)
                }
            }
            val config = server.startMjServer()
            val api = ManagedApi(config, SecretStore(app))
            api.saveTokens(JSONObject("""{"accessToken":"old","refreshToken":"rotate-me","expiresIn":0}"""))
            val clients = listOf(api, ManagedApi(config, SecretStore(app)))
            val users = (0 until 8).map { n ->
                async(Dispatchers.IO) { clients[n % 2].authorized("me").getString("userId") }
            }.awaitAll()
            assertEquals(List(8) { config.userId }, users)
            assertEquals(1, refreshes.get())
            assertEquals(8, authenticated.get())
            assertEquals("rotated", api.sessionTokens().getString("refreshToken"))
        }
    }

    private fun race(replacement: String) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        fun session(id: String) = JSONObject().put("accessToken", id).put("refreshToken", "refresh-$id")
        MockWebServer().use { server ->
            val release = CountDownLatch(1)
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (!release.await(10, TimeUnit.SECONDS)) return MockResponse().setResponseCode(504)
                    return MockResponse().setBody(session("stale").toString())
                }
            }
            val config = server.startMjServer()
            val api = ManagedApi(config, SecretStore(app))
            api.saveTokens(session("old"))
            val refresh = async(Dispatchers.IO) { api.refresh() }
            try {
                val request = server.takeRequest(5, TimeUnit.SECONDS)
                assertEquals("/api/v1/auth/refresh", request?.path)
                val other = SecretStore(app)
                if (replacement.isNotBlank()) ManagedApi(config, other).saveTokens(session(replacement))
                else ManagedApi(config, other).clearSession()
            } finally {
                release.countDown()
            }
            refresh.await()
            assertEquals(replacement, api.sessionTokens().getString("accessToken"))
            assertEquals(if (replacement.isEmpty()) "" else "refresh-$replacement", api.sessionTokens().getString("refreshToken"))
        }
    }
}
