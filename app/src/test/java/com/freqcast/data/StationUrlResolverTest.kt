package com.freqcast.data

import com.freqcast.util.StreamValidator
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress

/**
 * [MockWebServer] doesn't care what Host header a request arrives with, only the socket it's
 * bound to - so tests that need a real (non-"localhost") multi-label hostname, to exercise
 * [StationUrlResolver]'s domain-label logic, route every hostname to the loopback address via a
 * custom [Dns] rather than depending on the test machine's own DNS/resolver quirks (e.g.
 * `*.localhost` auto-resolution isn't guaranteed portable across CI).
 */
private val LOOPBACK_DNS =
    Dns { listOf(InetAddress.getByName("127.0.0.1")) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class StationUrlResolverTest {
    private lateinit var server: MockWebServer
    private val loopbackClient = OkHttpClient.Builder().dns(LOOPBACK_DNS).build()

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun resolver(
        radioBrowserApi: RadioBrowserApi = RadioBrowserApi(baseUrl = server.url("/")),
        webViewSniff: (suspend (String) -> SniffOutcome)? = null,
        bbcLiveUrls: BbcLiveUrls = BbcLiveUrls(),
    ) = StationUrlResolver(
        radioBrowserApi = radioBrowserApi,
        streamValidator = StreamValidator(client = loopbackClient),
        client = loopbackClient,
        webViewSniff = webViewSniff,
        bbcLiveUrls = bbcLiveUrls,
    )

    private fun mockBbcLiveUrls() =
        BbcLiveUrls(
            tokenUrl = { serviceId -> server.url("/v2/sign/token/$serviceId").toString() },
            mediaSelectorUrl = { serviceId ->
                server
                    .url("/mediaselector/6/select/version/2.0/mediaset/pc/vpid/$serviceId/format/json")
                    .toString()
            },
        )

    @Test
    fun `resolve uses a pasted direct audio stream as-is without searching the directory`() =
        runTest {
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg"))
            val streamUrl = server.url("/live.mp3").toString()
            val stages = mutableListOf<ResolveStage>()

            val result = resolver().resolve(streamUrl) { stages += it }

            assertEquals(Resolution.Found(ResolvedStation(streamUrl = streamUrl)), result)
            assertEquals(listOf(ResolveStage.CHECKING_URL), stages)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun `resolve treats a reachable webpage as a homepage and runs the stages after the probe`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html"))
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("""<html><body><audio src="/stream.mp3"></audio></body></html>"""))
            server.enqueue(MockResponse().setResponseCode(200))
            val stages = mutableListOf<ResolveStage>()

            val result = resolver().resolve(homepageUrl) { stages += it }

            assertEquals(
                "http://myradio.test:${server.port}/stream.mp3",
                (result as Resolution.Found).station.streamUrl,
            )
            assertEquals(
                listOf(ResolveStage.CHECKING_URL, ResolveStage.SEARCHING_DIRECTORY, ResolveStage.SCANNING_PAGE),
                stages,
            )
        }

    @Test
    fun `resolve returns the directory match when its homepage matches the target host`() =
        runTest {
            val body =
                """
                [{"name":"Silver Rain","url":"${server.url("/stream")}","homepage":"https://www.myradio.test/",
                  "stationuuid":"abc-123","hls":0}]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(body))
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation("https://myradio.test/")

            assertEquals(server.url("/stream").toString(), result?.streamUrl)
            assertEquals("abc-123", result?.radioBrowserUuid)
            assertEquals("Silver Rain", result?.name)
        }

    @Test
    fun `resolve carries the directory match's favicon through`() =
        runTest {
            val body =
                """
                [{"name":"Silver Rain","url":"${server.url("/stream")}","homepage":"https://www.myradio.test/",
                  "stationuuid":"abc-123","hls":0,"favicon":"https://www.myradio.test/logo.png"}]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(body))
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation("https://myradio.test/")

            assertEquals("https://www.myradio.test/logo.png", result?.favicon)
        }

    @Test
    fun `resolve falls back to the homepage's own favicon link when the directory listing has none`() =
        runTest {
            // Radio Browser's own "favicon" field is community-filled and frequently just blank,
            // even for well-cataloged stations (e.g. the real "Silver Rain" listing) - a directory
            // match otherwise never fetches the homepage at all, so without this fallback a blank
            // directory favicon means no candidate ever surfaces, even though the homepage itself
            // declares a perfectly good one.
            val homepageUrl = "http://myradio.test:${server.port}/"
            val body =
                """[{"name":"Silver Rain","url":"${server.url("/stream")}","homepage":"$homepageUrl"}]"""
            // The stream-reachability probe and the homepage favicon fetch now run concurrently
            // (see StationUrlResolver.fromDirectory) and land on this same MockWebServer, so a
            // plain FIFO server.enqueue sequence can't assume which one arrives first - a
            // path-based dispatcher keeps the test deterministic regardless of arrival order.
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path.orEmpty().startsWith("/json/stations/search") -> {
                                MockResponse().setBody(body)
                            }

                            request.path == "/stream" -> {
                                MockResponse().setResponseCode(200)
                            }

                            else -> {
                                MockResponse().setBody(
                                    """<html><head><link rel="icon" href="/favicon.png"></head></html>""",
                                )
                            }
                        }
                }

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://myradio.test:${server.port}/favicon.png", result?.favicon)
        }

    @Test
    fun `resolve reports ambiguous candidates and stops instead of falling through to page scan`() =
        runTest {
            // Community-submitted data: two distinct stations (e.g. regional affiliates of the
            // same network) both declaring the same parent-brand homepage. Picking whichever has
            // more votes would silently resolve to a plausible-looking but possibly wrong station,
            // and guessing via the scraping stages could land on a third, unrelated result -
            // surfacing the ambiguous set to the caller instead is the safer failure mode.
            val homepageUrl = "http://myradio.test:${server.port}/"
            val searchBody =
                """
                [{"name":"Myradio Affiliate A","url":"http://a.example/stream","homepage":"$homepageUrl"},
                 {"name":"Myradio Affiliate B","url":"http://b.example/stream","homepage":"$homepageUrl"}]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(searchBody))

            val result = resolver().resolveHomepage(homepageUrl)

            val candidates = (result as Resolution.Ambiguous).candidates
            assertEquals(setOf("Myradio Affiliate A", "Myradio Affiliate B"), candidates.map { it.name }.toSet())
            // Only the directory search fired - no page fetch. Locks in that an ambiguous match
            // stops the pipeline rather than falling through to a scraped guess.
            assertEquals(1, server.requestCount)
        }

    @Test
    fun `resolve reports only the directory stage when candidates are ambiguous`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            val searchBody =
                """
                [{"name":"Myradio Affiliate A","url":"http://a.example/stream","homepage":"$homepageUrl"},
                 {"name":"Myradio Affiliate B","url":"http://b.example/stream","homepage":"$homepageUrl"}]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(searchBody))
            val stages = mutableListOf<ResolveStage>()

            resolver().resolveStation(homepageUrl, onStage = { stages += it })

            assertEquals(listOf(ResolveStage.SEARCHING_DIRECTORY), stages)
        }

    @Test
    fun `resolve falls through to page scan when the single directory match turns out unplayable`() =
        runTest {
            // Distinct from the ambiguous case above: exactly one host-matching candidate, but its
            // stream is dead. This must still fall through to the scraping stages (DirectoryResult
            // .NoMatch), not be treated as a one-row ambiguous set.
            val homepageUrl = "http://myradio.test:${server.port}/"
            val searchBody =
                """
                [{"name":"Dead Station","url":"http://127.0.0.1:1/stream","homepage":"$homepageUrl",
                  "favicon":"http://dead.example/icon.png"}]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(searchBody))
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><audio src="/stream.mp3"></audio></body></html>""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://myradio.test:${server.port}/stream.mp3", result?.streamUrl)
        }

    @Test
    fun `resolveCandidate resolves a playable candidate directly`() =
        runTest {
            val candidate =
                RadioBrowserStation(
                    uuid = "abc-123",
                    name = "Silver Rain",
                    url = server.url("/stream").toString(),
                    country = "",
                    tags = "",
                    bitrate = 0,
                    hls = true,
                    homepage = "https://www.myradio.test/",
                    favicon = "https://www.myradio.test/logo.png",
                )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveCandidate(candidate)

            assertEquals(server.url("/stream").toString(), result?.streamUrl)
            assertEquals("abc-123", result?.radioBrowserUuid)
            assertEquals("Silver Rain", result?.name)
            assertEquals("https://www.myradio.test/logo.png", result?.favicon)
            assertTrue(result?.isHls == true)
        }

    @Test
    fun `resolveCandidate returns null for a candidate that is no longer reachable`() =
        runTest {
            val candidate =
                RadioBrowserStation(
                    uuid = "abc-123",
                    name = "Dead Station",
                    url = "http://127.0.0.1:1/stream.mp3",
                    country = "",
                    tags = "",
                    bitrate = 0,
                    homepage = "https://www.myradio.test/",
                    favicon = "https://www.myradio.test/logo.png",
                )

            val result = resolver().resolveCandidate(candidate)

            assertNull(result)
        }

    @Test
    fun `resolve retries a spaced directory keyword when the concatenated domain label misses`() =
        runTest {
            // Radio Browser name search is a substring match: "classicfm" does not hit "Classic FM".
            // The homepage host is still classicfm.test, so a second search for "classic fm" can
            // recover the listing. Several sister streams share that host, so the outcome is the
            // existing ambiguous picker (ADR-0037), not a guessed unique station.
            val homepageUrl = "http://classicfm.test:${server.port}/"
            val searchNames = mutableListOf<String>()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.path.orEmpty()
                        if (!path.startsWith("/json/stations/search")) {
                            return MockResponse().setResponseCode(404)
                        }
                        val name = request.requestUrl?.queryParameter("name").orEmpty()
                        searchNames += name
                        return if (name == "classic fm") {
                            MockResponse().setBody(
                                """
                                [{"name":"Classic FM","url":"http://classicfm.test:${server.port}/stream",
                                  "homepage":"$homepageUrl","stationuuid":"cfm-1"},
                                 {"name":"Classic FM HD","url":"http://classicfm.test:${server.port}/hd",
                                  "homepage":"$homepageUrl","stationuuid":"cfm-hd"}]
                                """.trimIndent(),
                            )
                        } else {
                            MockResponse().setBody(
                                """[{"name":"ClassicFM-M-Movies","url":"http://elsewhere.example/stream",
                                  "homepage":"https://superradio.cc/"}]""",
                            )
                        }
                    }
                }

            val result = resolver().resolveHomepage(homepageUrl)

            val candidates = (result as Resolution.Ambiguous).candidates
            assertEquals(setOf("Classic FM", "Classic FM HD"), candidates.map { it.name }.toSet())
            assertEquals(listOf("classicfm", "classic fm"), searchNames)
        }

    @Test
    fun `resolve searches the directory for a co-uk homepage using the registrable label`() =
        runTest {
            val homepageUrl = "http://heart.co.uk:${server.port}/"
            val searchNames = mutableListOf<String>()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path.orEmpty().startsWith("/json/stations/search") -> {
                                searchNames += request.requestUrl?.queryParameter("name").orEmpty()
                                MockResponse().setBody(
                                    """[{"name":"Heart UK","url":"http://heart.co.uk:${server.port}/stream",
                                      "homepage":"$homepageUrl","stationuuid":"heart-1"}]""",
                                )
                            }

                            request.path == "/stream" -> {
                                MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg")
                            }

                            else -> {
                                MockResponse().setBody("<html><head><title>Heart</title></head></html>")
                            }
                        }
                }

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://heart.co.uk:${server.port}/stream", result?.streamUrl)
            assertEquals(listOf("heart"), searchNames)
        }

    @Test
    fun `resolve uses a unique spaced-keyword directory match when the concatenated label misses`() =
        runTest {
            val homepageUrl = "http://classicfm.test:${server.port}/"
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path.orEmpty().startsWith("/json/stations/search") -> {
                                val name = request.requestUrl?.queryParameter("name").orEmpty()
                                if (name == "classic fm") {
                                    MockResponse().setBody(
                                        """[{"name":"Classic FM","url":"http://classicfm.test:${server.port}/stream",
                                          "homepage":"$homepageUrl","stationuuid":"cfm-1"}]""",
                                    )
                                } else {
                                    MockResponse().setBody("[]")
                                }
                            }

                            request.path == "/stream" -> {
                                MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg")
                            }

                            else -> {
                                MockResponse().setBody("<html><head><title>Classic FM</title></head></html>")
                            }
                        }
                }

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://classicfm.test:${server.port}/stream", result?.streamUrl)
            assertEquals("cfm-1", result?.radioBrowserUuid)
            assertEquals("Classic FM", result?.name)
        }

    @Test
    fun `resolve matches a directory listing on the homepage URL after a redirect`() =
        runTest {
            // jazzfm.test redirects to a network page whose path names the station. The listing's
            // homepage is that final URL, so a host-only match against jazzfm.test misses it.
            val pastedUrl = "http://jazzfm.test:${server.port}/"
            val redirectedHomepage = "http://rayo.test:${server.port}/jazz-fm"
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.path.orEmpty()
                        val host = request.requestUrl?.host.orEmpty()
                        return when {
                            path.startsWith("/json/stations/search") -> {
                                val name = request.requestUrl?.queryParameter("name").orEmpty()
                                if (name == "jazz fm" || name == "jazz-fm") {
                                    MockResponse().setBody(
                                        """[{"name":"Jazz FM","url":"http://jazzfm.test:${server.port}/stream",
                                          "homepage":"$redirectedHomepage","stationuuid":"jazz-uk"}]""",
                                    )
                                } else {
                                    MockResponse().setBody("[]")
                                }
                            }

                            host == "jazzfm.test" && path == "/" -> {
                                MockResponse()
                                    .setResponseCode(302)
                                    .setHeader("Location", redirectedHomepage)
                            }

                            path == "/jazz-fm" -> {
                                MockResponse().setBody(
                                    """<html><body>
                                      <audio src="http://rayo.test:${server.port}/sister.mp3"></audio>
                                    </body></html>""",
                                )
                            }

                            path == "/stream" -> {
                                MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg")
                            }

                            else -> {
                                MockResponse().setResponseCode(404)
                            }
                        }
                    }
                }

            val result = resolver().resolveStation(pastedUrl)

            assertEquals("http://jazzfm.test:${server.port}/stream", result?.streamUrl)
            assertEquals("jazz-uk", result?.radioBrowserUuid)
            assertEquals("Jazz FM", result?.name)
        }

    @Test
    fun `resolve reports ambiguous candidates when several listings share the redirected homepage`() =
        runTest {
            val pastedUrl = "http://planetrock.test:${server.port}/"
            val redirectedHomepage = "http://rayo.test:${server.port}/planet-rock"
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.path.orEmpty()
                        val host = request.requestUrl?.host.orEmpty()
                        return when {
                            path.startsWith("/json/stations/search") -> {
                                val name = request.requestUrl?.queryParameter("name").orEmpty()
                                if (name == "planet rock" || name == "planet-rock") {
                                    MockResponse().setBody(
                                        """
                                        [{"name":"Planet Rock","url":"http://planetrock.test:${server.port}/aac",
                                          "homepage":"$redirectedHomepage","stationuuid":"pr-aac"},
                                         {"name":"Planet Rock MP3","url":"http://planetrock.test:${server.port}/mp3",
                                          "homepage":"$redirectedHomepage","stationuuid":"pr-mp3"}]
                                        """.trimIndent(),
                                    )
                                } else {
                                    MockResponse().setBody("[]")
                                }
                            }

                            host == "planetrock.test" && path == "/" -> {
                                MockResponse()
                                    .setResponseCode(302)
                                    .setHeader("Location", redirectedHomepage)
                            }

                            path == "/planet-rock" -> {
                                MockResponse().setBody("<html></html>")
                            }

                            else -> {
                                MockResponse().setResponseCode(404)
                            }
                        }
                    }
                }

            val result = resolver().resolveHomepage(pastedUrl)

            val candidates = (result as Resolution.Ambiguous).candidates
            assertEquals(setOf("Planet Rock", "Planet Rock MP3"), candidates.map { it.name }.toSet())
        }

    @Test
    fun `resolve ignores a sister listing on the same redirected host with a different path`() =
        runTest {
            val pastedUrl = "http://jazzfm.test:${server.port}/"
            val jazzHomepage = "http://rayo.test:${server.port}/jazz-fm"
            val planetHomepage = "http://rayo.test:${server.port}/planet-rock"
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.path.orEmpty()
                        val host = request.requestUrl?.host.orEmpty()
                        return when {
                            path.startsWith("/json/stations/search") -> {
                                MockResponse().setBody(
                                    """
                                    [{"name":"Jazz FM","url":"http://jazzfm.test:${server.port}/stream",
                                      "homepage":"$jazzHomepage","stationuuid":"jazz-uk"},
                                     {"name":"Planet Rock","url":"http://planetrock.test:${server.port}/stream",
                                      "homepage":"$planetHomepage","stationuuid":"pr-1"}]
                                    """.trimIndent(),
                                )
                            }

                            host == "jazzfm.test" && path == "/" -> {
                                MockResponse()
                                    .setResponseCode(302)
                                    .setHeader("Location", jazzHomepage)
                            }

                            path == "/stream" -> {
                                MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg")
                            }

                            else -> {
                                MockResponse().setBody("<html></html>")
                            }
                        }
                    }
                }

            val result = resolver().resolveStation(pastedUrl)

            assertEquals("http://jazzfm.test:${server.port}/stream", result?.streamUrl)
            assertEquals("jazz-uk", result?.radioBrowserUuid)
        }

    @Test
    fun `resolve matches a directory listing when the pasted homepage already has the station path`() =
        runTest {
            val homepageUrl = "http://rayo.test:${server.port}/jazz-fm"
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path.orEmpty().startsWith("/json/stations/search") -> {
                                val name = request.requestUrl?.queryParameter("name").orEmpty()
                                if (name == "jazz fm" || name == "jazz-fm") {
                                    MockResponse().setBody(
                                        """[{"name":"Jazz FM","url":"http://rayo.test:${server.port}/stream",
                                          "homepage":"$homepageUrl","stationuuid":"jazz-uk"}]""",
                                    )
                                } else {
                                    MockResponse().setBody("[]")
                                }
                            }

                            request.path == "/stream" -> {
                                MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg")
                            }

                            else -> {
                                MockResponse().setBody("<html></html>")
                            }
                        }
                }

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://rayo.test:${server.port}/stream", result?.streamUrl)
            assertEquals("jazz-uk", result?.radioBrowserUuid)
        }

    @Test
    fun `resolve still host-matches a root listing when the pasted homepage has a deeper path`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/listen"
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path.orEmpty().startsWith("/json/stations/search") -> {
                                MockResponse().setBody(
                                    """[{"name":"My Radio","url":"http://myradio.test:${server.port}/stream",
                                      "homepage":"http://myradio.test:${server.port}/","stationuuid":"my-1"}]""",
                                )
                            }

                            request.path == "/stream" -> {
                                MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg")
                            }

                            else -> {
                                MockResponse().setBody("<html></html>")
                            }
                        }
                }

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://myradio.test:${server.port}/stream", result?.streamUrl)
            assertEquals("my-1", result?.radioBrowserUuid)
        }

    @Test
    fun `resolve skips a directory match with a different homepage and scrapes the page instead`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            val searchBody =
                """[{"name":"Other Station","url":"http://elsewhere.example/stream","homepage":"https://not-a-match.example/"}]"""
            server.enqueue(MockResponse().setBody(searchBody))
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><audio src="/stream.mp3"></audio></body></html>""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://myradio.test:${server.port}/stream.mp3", result?.streamUrl)
        }

    @Test
    fun `resolve reports the directory then page-scan stages in order`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            val searchBody =
                """[{"name":"Other Station","url":"http://elsewhere.example/stream","homepage":"https://not-a-match.example/"}]"""
            server.enqueue(MockResponse().setBody(searchBody))
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><audio src="/stream.mp3"></audio></body></html>""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))
            val stages = mutableListOf<ResolveStage>()

            resolver().resolveStation(homepageUrl, onStage = { stages += it })

            assertEquals(listOf(ResolveStage.SEARCHING_DIRECTORY, ResolveStage.SCANNING_PAGE), stages)
        }

    @Test
    fun `resolve reports only the directory stage when the directory already has a match`() =
        runTest {
            val body =
                """
                [{"name":"Silver Rain","url":"${server.url("/stream")}","homepage":"https://www.myradio.test/",
                  "stationuuid":"abc-123","hls":0}]
                """.trimIndent()
            server.enqueue(MockResponse().setBody(body))
            server.enqueue(MockResponse().setResponseCode(200))
            val stages = mutableListOf<ResolveStage>()

            resolver().resolveStation("https://myradio.test/", onStage = { stages += it })

            assertEquals(listOf(ResolveStage.SEARCHING_DIRECTORY), stages)
        }

    @Test
    fun `resolve accepts a homepage url pasted without a scheme`() =
        runTest {
            val homepageUrl = "myradio.test:${server.port}/"
            val searchBody =
                """[{"name":"Other Station","url":"http://elsewhere.example/stream","homepage":"https://not-a-match.example/"}]"""
            server.enqueue(MockResponse().setBody(searchBody))
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><audio src="/stream.mp3"></audio></body></html>""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://myradio.test:${server.port}/stream.mp3", result?.streamUrl)
        }

    @Test
    fun `resolve picks up the homepage's own title as the station name`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """<html><head><title>My Cool Radio</title></head>
                    <body><audio src="${server.url("/stream.mp3")}"></audio></body></html>""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(server.url("/").toString())

            assertEquals("My Cool Radio", result?.name)
        }

    @Test
    fun `extractTitle unescapes common HTML entities`() {
        val html = "<html><head><title>Rock &amp; Roll FM</title></head></html>"

        assertEquals("Rock & Roll FM", resolver().extractTitle(html))
    }

    @Test
    fun `extractTitle returns null when there is no title tag`() {
        assertNull(resolver().extractTitle("<html><body>No title here</body></html>"))
    }

    @Test
    fun `extractFavicon resolves a relative icon link against the page url`() {
        val html = """<html><head><link rel="icon" href="/favicon.png"></head></html>"""

        assertEquals("https://myradio.test/favicon.png", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon accepts a shortcut icon rel and an absolute href`() {
        val html = """<html><head><link rel="shortcut icon" href="https://cdn.test/logo.png"></head></html>"""

        assertEquals("https://cdn.test/logo.png", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon returns null when the page declares no icon link`() {
        assertNull(resolver().extractFavicon("<html><body>No icon here</body></html>", "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon prefers a non-ico icon link over a plain favicon-ico when both are declared`() {
        val html =
            """
            <html><head>
            <link rel="icon" href="/favicon.ico?v=1" sizes="192x192" type="image/x-icon">
            <link rel="apple-touch-icon" href="/icons/apple-icon-180.png" sizes="180x180" type="image/png">
            </head></html>
            """.trimIndent()

        assertEquals(
            "https://myradio.test/icons/apple-icon-180.png",
            resolver().extractFavicon(html, "https://myradio.test/"),
        )
    }

    @Test
    fun `extractFavicon falls back to the ico link when it is the only one declared`() {
        val html = """<html><head><link rel="icon" href="/favicon.ico" type="image/x-icon"></head></html>"""

        assertEquals("https://myradio.test/favicon.ico", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon prefers the largest png over a 32px icon and an unsized apple touch icon`() {
        // The link set https://roughradio.live/ actually serves. All three files are the same
        // black-on-transparent sunburst; the 32px one is what document order used to pick.
        val html =
            """
            <html><head>
            <link rel="icon" href="https://roughradio.live/wp-content/uploads/2025/10/cropped-logo-dashboard-copia-2-scaled-1-32x32.png" sizes="32x32" />
            <link rel="icon" href="https://roughradio.live/wp-content/uploads/2025/10/cropped-logo-dashboard-copia-2-scaled-1-192x192.png" sizes="192x192" />
            <link rel="apple-touch-icon" href="https://roughradio.live/wp-content/uploads/2025/10/cropped-logo-dashboard-copia-2-scaled-1-180x180.png" />
            </head></html>
            """.trimIndent()

        assertEquals(
            "https://roughradio.live/wp-content/uploads/2025/10/cropped-logo-dashboard-copia-2-scaled-1-192x192.png",
            resolver().extractFavicon(html, "https://roughradio.live/"),
        )
    }

    @Test
    fun `extractFavicon takes the largest imagesrcset candidate rather than the href`() {
        val html =
            """
            <html><head>
            <link rel="icon" href="/icon-32.png" sizes="32x32" imagesrcset="/icon-32.png 32w, /icon-192.png 192w">
            </head></html>
            """.trimIndent()

        assertEquals("https://myradio.test/icon-192.png", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon prefers a raster icon over a mask icon and an svg`() {
        val html =
            """
            <html><head>
            <link rel="mask-icon" href="/safari-pinned-tab.svg" color="#000000">
            <link rel="icon" href="/favicon.svg" type="image/svg+xml">
            <link rel="icon" href="/favicon.png" type="image/png" sizes="32x32">
            </head></html>
            """.trimIndent()

        assertEquals("https://myradio.test/favicon.png", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon prefers a light-mode icon over a dark-mode one`() {
        val html =
            """
            <html><head>
            <link rel="icon" href="/dark.png" type="image/png" media="(prefers-color-scheme: dark)">
            <link rel="icon" href="/light.png" type="image/png" media="(prefers-color-scheme: light)">
            </head></html>
            """.trimIndent()

        assertEquals("https://myradio.test/light.png", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon skips a 1x1 placeholder when a real size is declared`() {
        val html =
            """
            <html><head>
            <link rel="icon" href="/pixel.png" type="image/png" sizes="1x1">
            <link rel="icon" href="/logo.png" type="image/png" sizes="64x64">
            </head></html>
            """.trimIndent()

        assertEquals("https://myradio.test/logo.png", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `extractFavicon still returns a mask icon when the page declares nothing else`() {
        val html = """<html><head><link rel="mask-icon" href="/pinned.svg" color="#000"></head></html>"""

        assertEquals("https://myradio.test/pinned.svg", resolver().extractFavicon(html, "https://myradio.test/"))
    }

    @Test
    fun `resolve carries the scraped page's favicon link through`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """
                    <html><head><link rel="icon" href="/favicon.png"></head>
                    <body><audio src="${server.url("/stream.mp3")}"></audio></body></html>
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(server.url("/").toString())

            assertEquals(server.url("/favicon.png").toString(), result?.favicon)
        }

    @Test
    fun `resolve extracts a stream url from an audio tag when the directory has no keyword to search`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><audio src="${server.url("/stream.mp3")}"></audio></body></html>""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(server.url("/").toString())

            assertEquals(server.url("/stream.mp3").toString(), result?.streamUrl)
            assertTrue(result?.isHls == false)
        }

    @Test
    fun `resolve skips the AzuraCast-Icecast panel probe when a linked script already has the stream url`() =
        runTest {
            // A large client-rendered bundle can easily mention several subdomains that are
            // nothing to do with the player (a CMS, an unrelated mirror, ...) alongside the actual
            // stream URL - probing each one's /api/nowplaying and /status-json.xsl would just be
            // wasted round-trips once the stream URL was already found directly in the script
            // text, so none of those probe requests should ever be made here. Total requests: the
            // (empty) directory search, the homepage fetch, the script fetch, and the stream
            // reachability check - exactly 4, never more.
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><script src="/app.js"></script></body></html>""",
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """
                    var panelHost = "https://panel.myradio.test";
                    var streamUrl = "http://cdn.myradio.test:${server.port}/stream.mp3";
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(homepageUrl)

            assertEquals("http://cdn.myradio.test:${server.port}/stream.mp3", result?.streamUrl)
            assertEquals(4, server.requestCount)
        }

    @Test
    fun `resolve follows a linked pls playlist to the stream url inside it`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><a href="/listen.pls">Listen</a></body></html>""",
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """
                    [playlist]
                    File1=${server.url("/stream.mp3")}
                    Title1=My Radio
                    NumberOfEntries=1
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(server.url("/").toString())

            assertEquals(server.url("/stream.mp3").toString(), result?.streamUrl)
        }

    @Test
    fun `resolve follows a linked m3u playlist to its first url line`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><a href="/listen.m3u">Listen</a></body></html>""",
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """
                    #EXTM3U
                    ${server.url("/stream.mp3")}
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result = resolver().resolveStation(server.url("/").toString())

            assertEquals(server.url("/stream.mp3").toString(), result?.streamUrl)
        }

    @Test
    fun `resolve returns null when the homepage has no stream-like url anywhere`() =
        runTest {
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))

            val result = resolver().resolveStation(server.url("/").toString())

            assertNull(result)
        }

    @Test
    fun `resolve returns null when the only candidate on the page is unreachable`() =
        runTest {
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><audio src="http://127.0.0.1:1/stream.mp3"></audio></body></html>""",
                ),
            )

            val result = resolver().resolveStation(server.url("/").toString())

            assertNull(result)
        }

    @Test
    fun `resolve reaches stage 5 and returns a station when stages 1-4 find nothing`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))
            server.enqueue(MockResponse().setResponseCode(200))

            val result =
                resolver(
                    webViewSniff = {
                        SniffOutcome(
                            listOf(SniffedRequest(server.url("/webview-stream.mp3").toString())),
                        )
                    },
                ).resolveStation(homepageUrl)

            assertEquals(server.url("/webview-stream.mp3").toString(), result?.streamUrl)
        }

    @Test
    fun `resolve does not invoke the webview sniffer when the page scan already succeeds`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(
                MockResponse().setBody(
                    """<html><body><audio src="/stream.mp3"></audio></body></html>""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))
            var sniffInvoked = false

            val result =
                resolver(
                    webViewSniff = {
                        sniffInvoked = true
                        SniffOutcome(emptyList())
                    },
                ).resolveStation(homepageUrl)

            assertEquals("http://myradio.test:${server.port}/stream.mp3", result?.streamUrl)
            assertFalse(sniffInvoked)
        }

    @Test
    fun `resolve backfills the homepage's own title and favicon when only stage 5 finds the stream`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(
                MockResponse().setBody(
                    """
                    <html><head><title>My Cool Radio</title><link rel="icon" href="/favicon.png"></head>
                    <body><p>Just a website, no player here.</p></body></html>
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))

            val result =
                resolver(
                    webViewSniff = {
                        SniffOutcome(
                            listOf(SniffedRequest(server.url("/webview-stream.mp3").toString())),
                        )
                    },
                ).resolveStation(homepageUrl)

            assertEquals("My Cool Radio", result?.name)
            assertEquals("http://myradio.test:${server.port}/favicon.png", result?.favicon)
        }

    @Test
    fun `resolve discards a stage 5 candidate that fails the stream validator`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))

            val result =
                resolver(webViewSniff = { SniffOutcome(listOf(SniffedRequest("http://127.0.0.1:1/stream.mp3"))) })
                    .resolveStation(homepageUrl)

            assertNull(result)
        }

    @Test
    fun `resolve reports tlsBlocked when stage 5's webview sniff reports a TLS failure`() =
        runTest {
            // Confirmed real shape: the pasted homepage loads fine over TLS, but a different host
            // its JS talks to resets the handshake - stage 5 is the only stage that can observe
            // this (stages 2-4 are plain-text regex scans with no TLS signal of their own).
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))

            val result =
                resolver(webViewSniff = { SniffOutcome(emptyList(), hadTlsFailure = true) })
                    .resolveHomepage(homepageUrl)

            assertEquals(Resolution.NotFound(tlsBlocked = true), result)
        }

    @Test
    fun `resolve finds stage 5's stream without reporting tlsBlocked`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))
            server.enqueue(MockResponse().setResponseCode(200))

            val result =
                resolver(
                    webViewSniff = {
                        SniffOutcome(listOf(SniffedRequest(server.url("/webview-stream.mp3").toString())))
                    },
                ).resolveHomepage(homepageUrl)

            assertTrue(result is Resolution.Found)
        }

    @Test
    fun `resolve reports all three stages in order when stage 5 is reached`() =
        runTest {
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))
            server.enqueue(MockResponse().setResponseCode(200))
            val stages = mutableListOf<ResolveStage>()

            resolver(
                webViewSniff = { SniffOutcome(listOf(SniffedRequest(server.url("/webview-stream.mp3").toString()))) },
            ).resolveStation(homepageUrl, onStage = { stages += it })

            assertEquals(
                listOf(ResolveStage.SEARCHING_DIRECTORY, ResolveStage.SCANNING_PAGE, ResolveStage.RENDERING_PAGE),
                stages,
            )
        }

    @Test
    fun `resolve extracts a stream_url embedded in a webview-captured json api response body`() =
        runTest {
            // Confirmed real-world shape (surprise.fm): the WebView passively captures a request
            // to a Supabase-style PostgREST endpoint, but that URL itself just serves JSON, not
            // audio - the real stream_url is inside its response body, discoverable only by
            // re-fetching it (with the same apikey header the page sent) and re-running the same
            // extractCandidates regex used on plain HTML/JS.
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))
            // No body on this one: it's answered to the direct-probe HEAD request, and MockWebServer
            // sends a queued response's body bytes onto the wire even for HEAD (HTTP forbids a HEAD
            // response body) - leftover unread bytes on the kept-alive connection corrupt the next
            // response's status line otherwise.
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json"))
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """[{"stream_url":"${server.url("/actual-stream.mp3")}"}]""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))
            val apiUrl = server.url("/rest/v1/station_settings?select=stream_url").toString()

            val result =
                resolver(
                    webViewSniff = {
                        SniffOutcome(
                            listOf(SniffedRequest(apiUrl, headers = mapOf("apikey" to "test-key"))),
                        )
                    },
                ).resolveStation(homepageUrl)

            assertEquals(server.url("/actual-stream.mp3").toString(), result?.streamUrl)
            // Requests: directory search, homepage GET, apiUrl HEAD (direct-probe), apiUrl GET
            // (the header-replayed body fetch) - the header must survive that replay.
            val requests = (1..4).map { server.takeRequest() }
            assertEquals("test-key", requests[3].getHeader("apikey"))
        }

    @Test
    fun `resolve backfills a favicon from a logo_url field in the same webview-captured json body`() =
        runTest {
            // Confirmed real-world shape (surprise.fm): the exact same station_settings row that
            // names stream_url also names logo_url - resolve() must not need a second request to
            // pick it up, since the static-HTML favicon backfill (pageFavicon) never sees a JSON
            // body at all.
            val homepageUrl = "http://myradio.test:${server.port}/"
            server.enqueue(MockResponse().setBody("[]"))
            server.enqueue(MockResponse().setBody("<html><body><p>Just a website.</p></body></html>"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json"))
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """[{"stream_url":"${server.url(
                        "/actual-stream.mp3",
                    )}","logo_url":"${server.url("/logo.png")}"}]""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200))
            val apiUrl = server.url("/rest/v1/station_settings?select=stream_url,logo_url").toString()

            val result =
                resolver(webViewSniff = { SniffOutcome(listOf(SniffedRequest(apiUrl))) }).resolveStation(homepageUrl)

            assertEquals(server.url("/actual-stream.mp3").toString(), result?.streamUrl)
            assertEquals(server.url("/logo.png").toString(), result?.favicon)
        }

    @Test
    fun `extractJsonFavicon finds a logo_url field in a json body`() {
        val body = """[{"stream_url":"https://example.com/stream.mp3","logo_url":"https://example.com/logo.png"}]"""

        assertEquals("https://example.com/logo.png", resolver().extractJsonFavicon(body))
    }

    @Test
    fun `extractJsonFavicon returns null when the body has no favicon-shaped field`() {
        assertNull(resolver().extractJsonFavicon("""[{"stream_url":"https://example.com/stream.mp3"}]"""))
    }

    @Test
    fun `extractCandidates finds a stream_url json value and captures its context`() {
        val text = """window.streams = {"jazz":{"title":"Jazz FM","stream_url":"https://example.com/jazz.mp3"}}"""

        val candidates = resolver().extractCandidates(text, "https://example.com/")

        val match = candidates.firstOrNull { it.url == "https://example.com/jazz.mp3" }
        assertTrue(match != null)
        assertTrue(match!!.context.contains("Jazz FM"))
    }

    @Test
    fun `extractCandidates finds an m3u8 url embedded directly in script text`() {
        val text = """const player = {hls: "https://stream-test.example.com/hls/main.m3u8"};"""

        val candidates = resolver().extractCandidates(text, "https://example.com/")

        assertTrue(candidates.any { it.url == "https://stream-test.example.com/hls/main.m3u8" })
    }

    @Test
    fun `rank prefers the candidate whose nearby text overlaps the domain label`() {
        val candidates =
            listOf(
                StationUrlResolver.Candidate(
                    "https://nashe1.hostingradio.ru/nashe-128.mp3",
                    context = """"title":"NASHE Radio",""",
                ),
                StationUrlResolver.Candidate(
                    "https://jfm1.hostingradio.ru/jazz.mp3",
                    context = """"title":"Jazz FM",""",
                ),
            )

        val ranked = resolver().rank(candidates, "radiojazzfm.ru")

        assertEquals("https://jfm1.hostingradio.ru/jazz.mp3", ranked.first())
    }

    @Test
    fun `rank prefers a same-subdomain host over an unrelated third-party host`() {
        val candidates =
            listOf(
                StationUrlResolver.Candidate("https://partneraudio.wavefarm.org/reveil.mp3", context = ""),
                StationUrlResolver.Candidate("https://stream-test.hkcr.live/hls/main.m3u8", context = ""),
            )

        val ranked = resolver().rank(candidates, "hkcr.live")

        assertEquals("https://stream-test.hkcr.live/hls/main.m3u8", ranked.first())
    }

    @Test
    fun `searchKeyword extracts the second-level label`() {
        assertEquals("silver", resolver().searchKeyword("silver.ru"))
        assertEquals("kursradio", resolver().searchKeyword("kursradio.live"))
        assertEquals("heart", resolver().searchKeyword("heart.co.uk"))
        assertEquals("classicfm", resolver().searchKeyword("classicfm.com"))
    }

    @Test
    fun `searchKeyword returns null for a single-label host`() {
        assertNull(resolver().searchKeyword("localhost"))
    }

    @Test
    fun `searchKeyword returns null when the label is too short to be meaningful`() {
        assertNull(resolver().searchKeyword("a.ru"))
    }

    @Test
    fun `searchKeywords adds a spaced form of a concatenated fm or radio label`() {
        assertEquals(listOf("classicfm", "classic fm"), resolver().searchKeywords("classicfm.com"))
        assertEquals(listOf("capitalfm", "capital fm"), resolver().searchKeywords("capitalfm.com"))
        assertEquals(listOf("smoothradio", "smooth radio"), resolver().searchKeywords("smoothradio.com"))
        assertEquals(listOf("kursradio", "kurs radio"), resolver().searchKeywords("kursradio.live"))
        assertEquals(listOf("classic-fm", "classic fm"), resolver().searchKeywords("classic-fm.com"))
        assertEquals(listOf("radiox", "radio x"), resolver().searchKeywords("radiox.co.uk"))
    }

    @Test
    fun `searchKeywords keeps a single keyword when the label is already one word`() {
        assertEquals(listOf("myradio"), resolver().searchKeywords("myradio.test"))
        assertEquals(listOf("silver"), resolver().searchKeywords("silver.ru"))
        assertEquals(listOf("heart"), resolver().searchKeywords("heart.co.uk"))
    }

    @Test
    fun `hostOf strips scheme, www and trailing slash`() {
        assertEquals("silver.ru", resolver().hostOf("https://www.silver.ru/"))
        assertEquals("kursradio.live", resolver().hostOf("kursradio.live"))
    }

    @Test
    fun `hostOf returns null for an unparseable url`() {
        assertNull(resolver().hostOf(""))
    }

    @Test
    fun `panelStreamUrl parses an AzuraCast nowplaying response`() {
        val body =
            """[{"station":{"listen_url":"${server.url("/listen/station/radio.mp3")}"}}]"""
        server.enqueue(MockResponse().setBody(body))

        val result = resolver().panelStreamUrl(server.url("/").toString().trimEnd('/'))

        assertEquals(server.url("/listen/station/radio.mp3").toString(), result)
    }

    @Test
    fun `panelStreamUrl parses an Icecast status-json response with an object source`() {
        server.enqueue(MockResponse().setResponseCode(404))
        val body = """{"icestats":{"source":{"listenurl":"${server.url("/stream.mp3")}"}}}"""
        server.enqueue(MockResponse().setBody(body))

        val result = resolver().panelStreamUrl(server.url("/").toString().trimEnd('/'))

        assertEquals(server.url("/stream.mp3").toString(), result)
    }

    @Test
    fun `panelStreamUrl parses an Icecast status-json response with an array of sources`() {
        server.enqueue(MockResponse().setResponseCode(404))
        val body = """{"icestats":{"source":[{"listenurl":"${server.url("/stream.mp3")}"}]}}"""
        server.enqueue(MockResponse().setBody(body))

        val result = resolver().panelStreamUrl(server.url("/").toString().trimEnd('/'))

        assertEquals(server.url("/stream.mp3").toString(), result)
    }

    @Test
    fun `panelStreamUrl rejects Icecast status-json with no usable source`() {
        for (body in listOf(
            """{"icestats":{"source":[]}}""",
            """{"icestats":{}}""",
            """{"icestats":{"source":"not-an-object"}}""",
            """{"icestats":{"source":{"listenurl":""}}}""",
            "not json at all",
        )) {
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody(body))
            assertNull(body, resolver().panelStreamUrl(server.url("/").toString().trimEnd('/')))
        }
    }

    /** Routes by path, for stages that fetch several URLs concurrently (no FIFO order to rely on). */
    private fun routeByPath(routes: Map<String, MockResponse>) {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    routes[request.requestUrl!!.encodedPath] ?: MockResponse().setResponseCode(404)
            }
    }

    @Test
    fun `resolve follows a third-party iframe player embed to the stream inside it`() =
        runTest {
            routeByPath(
                mapOf(
                    "/json/stations/search" to MockResponse().setBody("[]"),
                    "/" to
                        MockResponse().setBody(
                            """<html><body><iframe src="http://player.zeno.test:${server.port}/embed/abc"></iframe></body></html>""",
                        ),
                    "/embed/abc" to
                        MockResponse().setBody("""<audio src="http://player.zeno.test:${server.port}/live.mp3">"""),
                    "/live.mp3" to MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg"),
                ),
            )

            val result = resolver().resolveStation("http://myradio.test:${server.port}/")

            assertEquals("http://player.zeno.test:${server.port}/live.mp3", result?.streamUrl)
        }

    @Test
    fun `an iframe with no stream falls back to probing its origin as an Icecast panel, port included`() =
        runTest {
            routeByPath(
                mapOf(
                    "/json/stations/search" to MockResponse().setBody("[]"),
                    "/" to
                        MockResponse().setBody(
                            """<html><body><iframe src="http://panel.other.test:${server.port}/widget"></iframe></body></html>""",
                        ),
                    "/widget" to MockResponse().setBody("<div>player</div>"),
                    "/status-json.xsl" to
                        MockResponse().setBody(
                            """{"icestats":{"source":{"listenurl":"http://panel.other.test:${server.port}/radio"}}}""",
                        ),
                    "/radio" to MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg"),
                ),
            )

            val result = resolver().resolveStation("http://myradio.test:${server.port}/")

            assertEquals("http://panel.other.test:${server.port}/radio", result?.streamUrl)
        }

    @Test
    fun `a linked script naming only a panel subdomain resolves via that panel's status-json, port included`() =
        runTest {
            routeByPath(
                mapOf(
                    "/json/stations/search" to MockResponse().setBody("[]"),
                    "/" to MockResponse().setBody("""<html><body><script src="/app.js"></script></body></html>"""),
                    "/app.js" to MockResponse().setBody("""var panel = "http://panel.myradio.test:${server.port}";"""),
                    "/status-json.xsl" to
                        MockResponse().setBody(
                            """{"icestats":{"source":[{"listenurl":"http://panel.myradio.test:${server.port}/live"}]}}""",
                        ),
                    "/live" to MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/mpeg"),
                ),
            )

            val result = resolver().resolveStation("http://myradio.test:${server.port}/")

            assertEquals("http://panel.myradio.test:${server.port}/live", result?.streamUrl)
        }

    @Test
    fun `a throwing WebView sniff is treated as no candidates, not a crash`() =
        runTest {
            routeByPath(
                mapOf(
                    "/json/stations/search" to MockResponse().setBody("[]"),
                    "/" to MockResponse().setBody("<html><body>nothing here</body></html>"),
                ),
            )
            val stages = mutableListOf<ResolveStage>()

            val result =
                resolver(webViewSniff = { throw IllegalStateException("WebView died") })
                    .resolveHomepage("http://myradio.test:${server.port}/") { stages += it }

            assertEquals(Resolution.NotFound(tlsBlocked = false), result)
            assertTrue(ResolveStage.RENDERING_PAGE in stages)
        }

    @Test
    fun `a sniffed JSON API response that names no playable stream resolves to nothing`() =
        runTest {
            routeByPath(
                mapOf(
                    "/json/stations/search" to MockResponse().setBody("[]"),
                    "/" to MockResponse().setBody("<html><body>spa</body></html>"),
                    "/rest/v1/settings" to
                        MockResponse()
                            .setHeader("Content-Type", "application/json")
                            .setBody("""[{"title":"no stream here"}]"""),
                ),
            )
            val apiUrl = "http://myradio.test:${server.port}/rest/v1/settings"

            val result =
                resolver(webViewSniff = { SniffOutcome(listOf(SniffedRequest(apiUrl, emptyMap()))) })
                    .resolveHomepage("http://myradio.test:${server.port}/")

            assertEquals(Resolution.NotFound(tlsBlocked = false), result)
        }

    @Test
    fun `bbc live service id is the path slug on audio and sounds urls`() {
        val urls = resolver()
        assertEquals(
            "bbc_radio_fourfm",
            urls.bbcLiveServiceId("https://www.bbc.com/audio/play/live/bbc_radio_fourfm"),
        )
        assertEquals(
            "bbc_radio_one",
            urls.bbcLiveServiceId("https://www.bbc.co.uk/sounds/play/live/bbc_radio_one"),
        )
        assertEquals(
            "bbc_radio_two",
            urls.bbcLiveServiceId("https://www.bbc.co.uk/sounds/play/live:bbc_radio_two/"),
        )
        assertNull(urls.bbcLiveServiceId("https://www.bbc.com/news/articles/something"))
        assertNull(urls.bbcLiveServiceId("https://www.bbc.co.uk/sounds/play/live:bbc_radio_fourfm/extra"))
    }

    @Test
    fun `pickBbcHlsUrl prefers the https connection with the lowest priority number`() {
        val json =
            """
            {"media":[{"connection":[
              {"transferFormat":"hls","protocol":"http","priority":"1","href":"http://cdn.example/low.m3u8"},
              {"transferFormat":"hls","protocol":"https","priority":"20","href":"https://cdn.example/later.m3u8"},
              {"transferFormat":"dash","protocol":"https","priority":"1","href":"https://cdn.example/audio.mpd"},
              {"transferFormat":"hls","protocol":"https","priority":"10","href":"https://cdn.example/best.m3u8"}
            ]}]}
            """.trimIndent()

        assertEquals("https://cdn.example/best.m3u8", StationUrlResolver.pickBbcHlsUrl(json))
    }

    @Test
    fun `pickBbcHlsUrl falls back to http when the selector offers no https hls`() {
        val json =
            """
            {"media":[{"connection":[
              {"transferFormat":"hls","protocol":"http","priority":"10","href":"http://cdn.example/a.m3u8"}
            ]}]}
            """.trimIndent()

        assertEquals("http://cdn.example/a.m3u8", StationUrlResolver.pickBbcHlsUrl(json))
    }

    @Test
    fun `resolve turns a pasted BBC Radio 4 live page into the HLS master`() =
        runTest {
            val pageUrl = "http://www.bbc.com:${server.port}/audio/play/live/bbc_radio_fourfm"
            val masterUrl = server.url("/bbc_radio_fourfm.m3u8").toString()
            val seenAuthorization = mutableListOf<String?>()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val path = request.requestUrl!!.encodedPath
                        if (path.contains("mediaselector")) seenAuthorization += request.getHeader("Authorization")
                        return when (path) {
                            "/audio/play/live/bbc_radio_fourfm" -> {
                                MockResponse().setBody(
                                    """
                                    <html><head>
                                      <title>BBC Audio | Radio 4 | Listen Live</title>
                                      <link rel="icon" href="/r4.png">
                                    </head></html>
                                    """.trimIndent(),
                                )
                            }

                            "/v2/sign/token/bbc_radio_fourfm" -> {
                                MockResponse().setBody("""{"token":"test-token"}""")
                            }

                            "/mediaselector/6/select/version/2.0/mediaset/pc/vpid/bbc_radio_fourfm/format/json" -> {
                                MockResponse().setBody(
                                    """
                                    {"media":[{"connection":[
                                      {"transferFormat":"hls","protocol":"https","priority":"10","href":"$masterUrl"},
                                      {"transferFormat":"dash","protocol":"https","priority":"10","href":"https://cdn.example/a.mpd"}
                                    ]}]}
                                    """.trimIndent(),
                                )
                            }

                            "/bbc_radio_fourfm.m3u8" -> {
                                MockResponse()
                                    .setResponseCode(200)
                                    .setHeader("Content-Type", "application/vnd.apple.mpegurl")
                            }

                            "/r4.png" -> {
                                MockResponse().setResponseCode(200)
                            }

                            else -> {
                                MockResponse().setResponseCode(404)
                            }
                        }
                    }
                }

            val result = resolver(bbcLiveUrls = mockBbcLiveUrls()).resolveHomepage(pageUrl)

            val station = (result as Resolution.Found).station
            assertEquals(masterUrl, station.streamUrl)
            assertTrue(station.isHls)
            assertEquals("BBC Audio | Radio 4 | Listen Live", station.name)
            assertEquals("http://www.bbc.com:${server.port}/r4.png", station.favicon)
            assertEquals(listOf("Bearer test-token"), seenAuthorization)
        }

    @Test
    fun `a BBC live page whose media selector misses falls through to the directory`() =
        runTest {
            routeByPath(
                mapOf(
                    "/v2/sign/token/bbc_radio_one" to MockResponse().setResponseCode(404),
                    "/json/stations/search" to MockResponse().setBody("[]"),
                    "/sounds/play/live/bbc_radio_one" to
                        MockResponse().setBody("<html><body>no player markup</body></html>"),
                ),
            )

            val result =
                resolver(bbcLiveUrls = mockBbcLiveUrls()).resolveHomepage(
                    "http://www.bbc.co.uk:${server.port}/sounds/play/live/bbc_radio_one",
                )

            assertEquals(Resolution.NotFound(tlsBlocked = false), result)
        }

    @Test
    fun `a BBC article URL does not call the live media selector`() =
        runTest {
            val paths = mutableListOf<String>()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        paths += request.requestUrl!!.encodedPath
                        return when {
                            request.path.orEmpty().startsWith("/json/") -> MockResponse().setBody("[]")
                            else -> MockResponse().setBody("<html><title>News</title></html>")
                        }
                    }
                }

            resolver(bbcLiveUrls = mockBbcLiveUrls()).resolveHomepage(
                "http://www.bbc.com:${server.port}/news/uk",
            )

            assertTrue(paths.none { it.contains("sign/token") || it.contains("mediaselector") })
        }

    @Test
    fun `panelStreamUrl returns null when neither AzuraCast nor Icecast endpoints respond`() {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(404))

        val result = resolver().panelStreamUrl(server.url("/").toString().trimEnd('/'))

        assertNull(result)
    }
}

/**
 * Stages 1-5's found station, or null for any other [Resolution] - most tests here only care
 * whether a stage produced the right stream, not which non-found outcome it was.
 */
private suspend fun StationUrlResolver.resolveStation(
    url: String,
    onStage: (ResolveStage) -> Unit = {},
): ResolvedStation? = (resolveHomepage(url, onStage) as? Resolution.Found)?.station
