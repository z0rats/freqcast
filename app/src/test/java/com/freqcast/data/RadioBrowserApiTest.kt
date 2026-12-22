package com.freqcast.data

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RadioBrowserApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: RadioBrowserApi

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        api = RadioBrowserApi(baseUrl = server.url("/"))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `search parses stations from a successful response`() =
        runTest {
            val body =
                """
                [
                  {
                    "stationuuid": "abc-123",
                    "name": "Test FM",
                    "url": "http://example.com/stream",
                    "url_resolved": "http://resolved.example.com/stream",
                    "country": "Germany",
                    "countrycode": "DE",
                    "tags": "pop,talk",
                    "bitrate": 128,
                    "hls": 1,
                    "codec": "MP3",
                    "votes": 1234,
                    "homepage": "https://example.com",
                    "favicon": "https://example.com/favicon.png",
                    "ssl_error": 1
                  }
                ]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(body))

            val results = api.search("test", RadioBrowserApi.SearchBy.NAME)

            assertEquals(1, results.size)
            val station = results[0]
            assertEquals("abc-123", station.uuid)
            assertEquals("Test FM", station.name)
            assertEquals("http://resolved.example.com/stream", station.url)
            assertEquals("Germany", station.country)
            assertEquals("DE", station.countryCode)
            assertEquals("pop,talk", station.tags)
            assertEquals(128, station.bitrate)
            assertTrue(station.hls)
            assertEquals("MP3", station.codec)
            assertEquals(1234, station.votes)
            assertEquals("https://example.com", station.homepage)
            assertEquals("https://example.com/favicon.png", station.favicon)
            assertTrue(station.sslError)
        }

    @Test
    fun `search defaults sslError to false when the field is absent`() =
        runTest {
            val body = """[{"name":"No Ssl Error Field","url":"http://example.com/a"}]"""
            server.enqueue(MockResponse().setBody(body))

            val results = api.search("x", RadioBrowserApi.SearchBy.NAME)

            assertFalse(results[0].sslError)
        }

    @Test
    fun `search defaults codec, votes, homepage and favicon when the fields are absent`() =
        runTest {
            val body = """[{"name":"No Extra Fields","url":"http://example.com/a"}]"""
            server.enqueue(MockResponse().setBody(body))

            val results = api.search("x", RadioBrowserApi.SearchBy.NAME)

            assertEquals("", results[0].codec)
            assertEquals(0, results[0].votes)
            assertEquals("", results[0].homepage)
            assertEquals("", results[0].favicon)
        }

    @Test
    fun `search falls back to url when url_resolved is blank`() =
        runTest {
            val body = """[{"name":"No Resolved","url":"http://example.com/a","url_resolved":""}]"""
            server.enqueue(MockResponse().setBody(body))

            val results = api.search("x", RadioBrowserApi.SearchBy.NAME)

            assertEquals("http://example.com/a", results[0].url)
        }

    @Test
    fun `search defaults hls to false when the field is absent`() =
        runTest {
            val body = """[{"name":"No Hls Field","url":"http://example.com/a"}]"""
            server.enqueue(MockResponse().setBody(body))

            val results = api.search("x", RadioBrowserApi.SearchBy.NAME)

            assertFalse(results[0].hls)
        }

    @Test
    fun `search skips entries missing a name or url`() =
        runTest {
            val body =
                """
                [
                  {"name":"","url":"http://example.com/a"},
                  {"name":"No URL","url":""},
                  {"name":"Valid","url":"http://example.com/valid"}
                ]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(body))

            val results = api.search("x", RadioBrowserApi.SearchBy.NAME)

            assertEquals(1, results.size)
            assertEquals("Valid", results[0].name)
        }

    @Test
    fun `search sends the query under the requested search-by param`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]"))

            api.search("jazz", RadioBrowserApi.SearchBy.TAG)

            val request = server.takeRequest()
            assertTrue(request.path?.startsWith("/json/stations/search") == true)
            assertTrue(request.path?.contains("tag=jazz") == true)
        }

    @Test
    fun `search sorts by votes, matching the star badge shown in results`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]"))

            api.search("jazz", RadioBrowserApi.SearchBy.TAG)

            val request = server.takeRequest()
            assertTrue(request.path?.contains("order=votes") == true)
        }

    @Test
    fun `search retries after a failed attempt and returns the retry's results`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""[{"name":"Recovered FM","url":"http://example.com/a"}]"""))

            val results = api.search("x", RadioBrowserApi.SearchBy.NAME)

            assertEquals(2, server.requestCount)
            assertEquals(1, results.size)
            assertEquals("Recovered FM", results[0].name)
        }

    @Test(expected = IOException::class)
    fun `search throws once retries are exhausted on a persistently failing mirror`() =
        runTest {
            // fetchStations retries up to MAX_RETRIES (3) times, so 4 total queued failures are
            // needed here for a persistently-failing mirror to actually surface as an IOException.
            repeat(4) { server.enqueue(MockResponse().setResponseCode(500)) }

            api.search("x", RadioBrowserApi.SearchBy.NAME)
        }

    @Test
    fun `searchNearby sends geo params and reads geo_distance in km`() =
        runTest {
            val body =
                """
                [{"name":"Local FM","url":"http://example.com/local","geo_distance":2500.0}]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(body))

            val results = api.searchNearby(latitude = 52.5, longitude = 13.4, radiusMeters = 50_000)

            val request = server.takeRequest()
            assertTrue(request.path?.startsWith("/json/stations/search") == true)
            assertTrue(request.path?.contains("geo_lat=52.5") == true)
            assertTrue(request.path?.contains("geo_long=13.4") == true)
            assertTrue(request.path?.contains("geo_distance=50000") == true)
            assertTrue(request.path?.contains("limit=10000") == true)
            assertEquals(1, results.size)
            assertEquals(2.5, results[0].distanceKm)
        }

    @Test
    fun `searchNearby doubles the radius once when the first radius is empty`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(
                MockResponse().setBody(
                    """[{"name":"Outer FM","url":"http://example.com/outer","geo_distance":72000.0}]""",
                ),
            )

            val results = api.searchNearby(latitude = 52.5, longitude = 13.4, radiusMeters = 50_000)

            assertEquals("geo_distance=50000", server.takeRequest().requestUrl?.queryParameter("geo_distance"))
            assertEquals("geo_distance=100000", server.takeRequest().requestUrl?.queryParameter("geo_distance"))
            assertEquals(1, results.size)
            assertEquals("Outer FM", results[0].name)
            assertEquals(72.0, results[0].distanceKm)
        }

    @Test
    fun `searchNearby does not widen the radius when the first search already has stations`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """[{"name":"Local FM","url":"http://example.com/local","geo_distance":2500.0}]""",
                ),
            )

            val results = api.searchNearby(latitude = 52.5, longitude = 13.4, radiusMeters = 50_000)

            assertEquals(1, server.requestCount)
            assertEquals("Local FM", results[0].name)
        }

    @Test
    fun `searchNearby still reads the older distance field`() =
        runTest {
            server.enqueue(
                MockResponse().setBody("""[{"name":"Local FM","url":"http://example.com/local","distance":2500.0}]"""),
            )

            val results = api.searchNearby(latitude = 52.5, longitude = 13.4, radiusMeters = 50_000)

            assertEquals(2.5, results[0].distanceKm)
        }

    @Test
    fun `searchNearby ranks by distance and keeps the nearest rows`() =
        runTest {
            val body =
                """
                [
                  {"name":"Far FM","url":"http://example.com/far","geo_distance":8000.0},
                  {"name":"Near FM","url":"http://example.com/near","geo_distance":1200.0},
                  {"name":"Mid FM","url":"http://example.com/mid","geo_distance":4000.0}
                ]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(body))

            val results = api.searchNearby(latitude = 52.5, longitude = 13.4, radiusMeters = 50_000, limit = 2)

            assertEquals(listOf("Near FM", "Mid FM"), results.map { it.name })
            assertEquals(1.2, results[0].distanceKm)
            assertEquals(4.0, results[1].distanceKm)
        }

    @Test
    fun `searchNearby leaves distanceKm null when the field is absent`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"No Distance","url":"http://example.com/a"}]"""))

            val results = api.searchNearby(latitude = 52.5, longitude = 13.4, radiusMeters = 50_000)

            assertEquals(null, results[0].distanceKm)
        }

    @Test
    fun `search leaves distanceKm null since it never sends geo params`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Test FM","url":"http://example.com/a"}]"""))

            val results = api.search("x", RadioBrowserApi.SearchBy.NAME)

            assertEquals(null, results[0].distanceKm)
        }

    @Test(expected = IOException::class)
    fun `searchNearby throws once retries are exhausted on a persistently failing mirror`() =
        runTest {
            repeat(4) { server.enqueue(MockResponse().setResponseCode(500)) }

            api.searchNearby(latitude = 52.5, longitude = 13.4, radiusMeters = 50_000)
        }

    @Test
    fun `an identical repeat search is served from cache instead of hitting the network again`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Cached FM","url":"http://example.com/a"}]"""))

            val first = api.search("jazz", RadioBrowserApi.SearchBy.NAME)
            val second = api.search("jazz", RadioBrowserApi.SearchBy.NAME)

            assertEquals(1, server.requestCount)
            assertEquals(first, second)
        }

    @Test
    fun `a different query is not served from another query's cache entry`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"Jazz FM","url":"http://example.com/jazz"}]"""))
            server.enqueue(MockResponse().setBody("""[{"name":"Rock FM","url":"http://example.com/rock"}]"""))

            api.search("jazz", RadioBrowserApi.SearchBy.NAME)
            api.search("rock", RadioBrowserApi.SearchBy.NAME)

            assertEquals(2, server.requestCount)
        }

    @Test
    fun `a search past its cache ttl hits the network again`() =
        runTest {
            val shortLivedApi = RadioBrowserApi(baseUrl = server.url("/"), cacheTtlMs = 0L)
            server.enqueue(MockResponse().setBody("""[{"name":"First","url":"http://example.com/a"}]"""))
            server.enqueue(MockResponse().setBody("""[{"name":"Second","url":"http://example.com/b"}]"""))

            val first = shortLivedApi.search("jazz", RadioBrowserApi.SearchBy.NAME)
            val second = shortLivedApi.search("jazz", RadioBrowserApi.SearchBy.NAME)

            assertEquals(2, server.requestCount)
            assertEquals("First", first[0].name)
            assertEquals("Second", second[0].name)
        }

    @Test
    fun `registerClick hits json url with the uuid`() =
        runTest {
            server.enqueue(MockResponse().setBody("{}"))

            api.registerClick("abc-123")

            val request = server.takeRequest()
            assertEquals("/json/url/abc-123", request.path)
        }

    @Test
    fun `registerClick swallows a non-2xx response without throwing`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(500))

            api.registerClick("abc-123") // Must not throw.
        }

    @Test
    fun `registerClick swallows a network failure without throwing`() =
        runTest {
            server.shutdown()

            api.registerClick("abc-123") // Must not throw even though the server is unreachable.
        }

    @Test
    fun `downloadFavicon returns the response bytes on success`() =
        runTest {
            val bytes = byteArrayOf(1, 2, 3, 4)
            server.enqueue(MockResponse().setBody(Buffer().write(bytes)))

            val result = api.downloadFavicon(server.url("/favicon.png").toString())

            assertTrue(bytes.contentEquals(result))
        }

    @Test
    fun `downloadFavicon returns null on a non-2xx response`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(404))

            val result = api.downloadFavicon(server.url("/favicon.png").toString())

            assertEquals(null, result)
        }

    @Test
    fun `downloadFavicon returns null for a malformed url instead of throwing`() =
        runTest {
            val result = api.downloadFavicon("not a url")

            assertEquals(null, result)
        }

    @Test
    fun `downloadFavicon returns null on a network failure`() =
        runTest {
            val url = server.url("/favicon.png").toString()
            server.shutdown()

            val result = api.downloadFavicon(url)

            assertEquals(null, result)
        }

    @Test
    fun `fetchTags parses tag name and station count`() =
        runTest {
            val body = """[{"name":"jazz","stationcount":1234},{"name":"rock","stationcount":987}]"""
            server.enqueue(MockResponse().setBody(body))

            val tags = api.fetchTags()

            assertEquals(2, tags.size)
            assertEquals("jazz", tags[0].name)
            assertEquals(1234, tags[0].stationCount)
            assertEquals("rock", tags[1].name)
            assertEquals(987, tags[1].stationCount)
        }

    @Test
    fun `fetchTags requests the tags endpoint`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]"))

            api.fetchTags()

            val request = server.takeRequest()
            assertTrue(request.path?.startsWith("/json/tags") == true)
        }

    @Test
    fun `fetchTags sends an explicit large limit so the real API doesn't silently truncate to its default 1000`() =
        runTest {
            // Confirmed against the live API: omitting `limit` caps the response at the server's
            // default 1000 rows (alphabetically first, mostly punctuation-prefixed junk), which
            // doesn't even include common tags like "jazz" - this must never regress back to a
            // bare /json/tags call.
            server.enqueue(MockResponse().setBody("[]"))

            api.fetchTags()

            val request = server.takeRequest()
            assertTrue(request.path?.contains("limit=") == true)
            val limitValue =
                request.path
                    ?.substringAfter("limit=")
                    ?.substringBefore("&")
                    ?.toIntOrNull()
            assertTrue((limitValue ?: 0) >= 20_000)
        }

    @Test
    fun `fetchTags skips entries missing a name`() =
        runTest {
            val body = """[{"name":"","stationcount":1},{"name":"valid","stationcount":2}]"""
            server.enqueue(MockResponse().setBody(body))

            val tags = api.fetchTags()

            assertEquals(1, tags.size)
            assertEquals("valid", tags[0].name)
        }

    @Test
    fun `fetchTags defaults station count to zero when the field is absent`() =
        runTest {
            server.enqueue(MockResponse().setBody("""[{"name":"no count"}]"""))

            val tags = api.fetchTags()

            assertEquals(0, tags[0].stationCount)
        }

    @Test
    fun `fetchTags retries after a failed attempt and returns the retry's results`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""[{"name":"jazz","stationcount":1}]"""))

            val tags = api.fetchTags()

            assertEquals(2, server.requestCount)
            assertEquals(1, tags.size)
            assertEquals("jazz", tags[0].name)
        }

    @Test(expected = IOException::class)
    fun `fetchTags throws once retries are exhausted on a persistently failing mirror`() =
        runTest {
            repeat(4) { server.enqueue(MockResponse().setResponseCode(500)) }

            api.fetchTags()
        }

    @Test
    fun `topStations sends no name, tag or country filter`() =
        runTest {
            server.enqueue(MockResponse().setBody("[]"))

            api.topStations()

            val request = server.takeRequest()
            assertTrue(request.path?.startsWith("/json/stations/search") == true)
            assertTrue(request.path?.contains("order=votes") == true)
            assertFalse(request.path?.contains("name=") == true)
            assertFalse(request.path?.contains("tag=") == true)
            assertFalse(request.path?.contains("country=") == true)
        }
}
