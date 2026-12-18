package dk.betterlectio.android.core.remoteconfig

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Local MockWebServer only: nothing here talks to Supabase or Lectio. */
class SupabaseRemoteConfigSourceTest {

    private lateinit var server: MockWebServer

    /** PostgREST's answer when the function does not exist yet. */
    private val pgrst202 =
        """{"code":"PGRST202","details":"Searched for the function public.get_app_remote_config with parameters p_app_version, p_platform or with a single unnamed json/jsonb parameter, but no matches were found in the schema cache.","hint":null,"message":"Could not find the function public.get_app_remote_config(p_app_version, p_platform) in the schema cache"}"""

    private val shortTimeouts = OkHttpClient.Builder()
        .readTimeout(300, TimeUnit.MILLISECONDS)
        .callTimeout(1, TimeUnit.SECONDS)
        .build()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun source(client: OkHttpClient = SupabaseRemoteConfigSource.defaultClient()) =
        SupabaseRemoteConfigSource(server.url("/").toString(), "sb_publishable_test", client)

    private fun fetch(client: OkHttpClient = SupabaseRemoteConfigSource.defaultClient()): FetchResult =
        runBlocking { source(client).fetch("android", "1.0.8") }

    @Test
    fun sendsAnAnonymousGetWithOnlyPlatformAndVersion() {
        server.enqueue(MockResponse().setBody("""{"rules2":[]}"""))
        fetch()
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/rest/v1/rpc/get_app_remote_config", request.requestUrl!!.encodedPath)
        assertEquals("android", request.requestUrl!!.queryParameter("p_platform"))
        assertEquals("1.0.8", request.requestUrl!!.queryParameter("p_app_version"))
        assertEquals(setOf("p_platform", "p_app_version"), request.requestUrl!!.queryParameterNames)
        assertEquals("sb_publishable_test", request.getHeader("apikey"))
        assertNull("no session token", request.getHeader("Authorization"))
        assertNull("no cookies", request.getHeader("Cookie"))
    }

    @Test
    fun okPayloadIsParsed() {
        val body = """{"rev":"r9","rules2":[{"id":3,"key":"skema","mode":"native","platform":"android"}]}"""
        server.enqueue(MockResponse().setBody(body))
        val result = fetch()
        assertTrue(result is FetchResult.Ok)
        result as FetchResult.Ok
        assertEquals("r9", result.config.rev)
        assertEquals("3", result.config.rules.single().id)
        assertEquals(body, result.body)
    }

    @Test
    fun missingRpcIsMissing() {
        server.enqueue(MockResponse().setResponseCode(404).setBody(pgrst202))
        assertEquals(FetchResult.Missing, fetch())
    }

    @Test
    fun otherNotFoundIsAFailureNotMissing() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("<html>Not found</html>"))
        assertEquals(FetchResult.Failed("http_404"), fetch())
    }

    @Test
    fun serverErrorsAreFailures() {
        for (code in listOf(400, 401, 500, 502, 503)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"code":"XX000"}"""))
            assertEquals(FetchResult.Failed("http_$code"), fetch())
        }
    }

    @Test
    fun redirectsAreNotFollowed() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.invalid/"))
        assertEquals(FetchResult.Failed("http_302"), fetch())
    }

    @Test
    fun malformedPayloadIsMalformed() {
        server.enqueue(MockResponse().setBody("<html>maintenance</html>"))
        assertEquals(FetchResult.Malformed("not_json"), fetch())
        server.enqueue(MockResponse().setBody("""[{"key":"skema"}]"""))
        assertEquals(FetchResult.Malformed("not_object"), fetch())
        server.enqueue(MockResponse().setBody("""{"rules2":{}}"""))
        assertEquals(FetchResult.Malformed("rules2_not_array"), fetch())
    }

    @Test
    fun oversizedPayloadIsMalformed() {
        server.enqueue(MockResponse().setBody("{\"pad\":\"" + "x".repeat(300_000) + "\"}"))
        val result = fetch()
        assertTrue("$result", result is FetchResult.Malformed)
    }

    @Test
    fun timeoutIsAFailure() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertEquals(FetchResult.Failed("timeout"), fetch(shortTimeouts))
    }

    @Test
    fun slowBodyIsAFailure() {
        server.enqueue(MockResponse().setBody("""{"rules2":[]}""").setBodyDelay(2, TimeUnit.SECONDS))
        assertEquals(FetchResult.Failed("timeout"), fetch(shortTimeouts))
    }

    @Test
    fun unreachableServerIsAFailure() {
        val port = server.port
        server.shutdown()
        val result = runBlocking {
            SupabaseRemoteConfigSource("http://127.0.0.1:$port/", "key", shortTimeouts).fetch("android", "1.0.8")
        }
        assertTrue("$result", result is FetchResult.Failed)
        server = MockWebServer().also { it.start() } // for tearDown
    }

    @Test
    fun notConfiguredNeverTouchesTheNetwork() {
        val blank = runBlocking { SupabaseRemoteConfigSource("", "key").fetch("android", "1.0.8") }
        assertEquals(FetchResult.Failed("not_configured"), blank)
        val noKey = runBlocking { SupabaseRemoteConfigSource(server.url("/").toString(), " ").fetch("android", "1.0.8") }
        assertEquals(FetchResult.Failed("not_configured"), noKey)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun classifyIsPure() {
        assertEquals(FetchResult.Missing, SupabaseRemoteConfigSource.classify(404, pgrst202))
        assertEquals(FetchResult.Failed("http_404"), SupabaseRemoteConfigSource.classify(404, ""))
        assertEquals(FetchResult.Failed("http_500"), SupabaseRemoteConfigSource.classify(500, pgrst202))
        assertTrue(SupabaseRemoteConfigSource.classify(200, "{}") is FetchResult.Ok)
    }
}
