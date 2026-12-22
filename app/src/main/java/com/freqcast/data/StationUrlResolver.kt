package com.freqcast.data

import com.freqcast.util.STREAM_USER_AGENT
import com.freqcast.util.StreamValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** What [StationUrlResolver] found for a pasted homepage URL, ready to be saved as a station. */
data class ResolvedStation(
    val streamUrl: String,
    val isHls: Boolean = false,
    val radioBrowserUuid: String? = null,
    /** The directory listing's or homepage's own name for the station, if either was available. */
    val name: String? = null,
    /**
     * A candidate favicon/logo URL for the station, if one could be found - the directory
     * listing's own `favicon` field, or a `<link rel="icon">` on the scraped homepage. Never
     * verified reachable here; the caller downloads it and falls back to the auto-generated emoji
     * icon if that fails.
     */
    val favicon: String? = null,
)

/**
 * One request [com.freqcast.util.WebViewStreamSniffer] observed while sniffing a page - just
 * enough for [StationUrlResolver.fromWebView] to replay it via plain OkHttp when the captured URL
 * itself doesn't validate as a stream (e.g. a Supabase-style JSON REST endpoint whose body, not
 * its own URL, contains the real `stream_url` - the headers are needed since such endpoints
 * commonly gate on an `apikey`/`Authorization` header the page's JS sent).
 */
data class SniffedRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * What one [webViewSniff] call found - mirrors [com.freqcast.util.WebViewStreamSniffer.SniffResult]
 * without depending on that (Context-holding) class, so this stays the pure/Context-free type
 * [StationUrlResolver]'s constructor takes. Carrying [hadTlsFailure] in the return value here -
 * rather than a side channel the caller has to set up separately - is what lets [StationUrlResolver.resolve]
 * fold it into [Resolution.NotFound.tlsBlocked] directly.
 */
data class SniffOutcome(
    val candidates: List<SniffedRequest>,
    val hadTlsFailure: Boolean = false,
)

/**
 * Every outcome of [StationUrlResolver.resolve] - exhaustive, so a caller maps each one to UI
 * state with a plain `when` instead of reconstructing it from a nullable return plus callbacks.
 */
sealed interface Resolution {
    data class Found(
        val station: ResolvedStation,
    ) : Resolution

    /**
     * Several distinct directory listings share the pasted homepage; resolving stopped rather than
     * guess. Pick one and pass it to [StationUrlResolver.resolveCandidate].
     */
    data class Ambiguous(
        val candidates: List<RadioBrowserStation>,
    ) : Resolution

    /** Nothing playable found. [tlsBlocked]: a TLS handshake was reset along the way (possibly a VPN block). */
    data class NotFound(
        val tlsBlocked: Boolean = false,
    ) : Resolution
}

/**
 * Hosts [StationUrlResolver] asks when a pasted URL is a BBC live page. [tokenUrl] is
 * `GET /v2/sign/token/{service}` (no API key). [mediaSelectorUrl] is media selector 6, mediaset
 * `pc`, which returns the worldwide non-DRM HLS connections for that service id.
 */
class BbcLiveUrls(
    val tokenUrl: (String) -> String = { serviceId ->
        "https://rms.api.bbc.co.uk/v2/sign/token/$serviceId"
    },
    val mediaSelectorUrl: (String) -> String = { serviceId ->
        "https://open.live.bbc.co.uk/mediaselector/6/select/version/2.0/mediaset/pc/vpid/$serviceId/format/json"
    },
)

/** Which step of [StationUrlResolver.resolve] is currently running, for a caller to show as progress. */
enum class ResolveStage {
    /** Probing the pasted URL itself - it may already be a direct stream, no resolving needed. */
    CHECKING_URL,

    /** Stage 1: checking whether the station is already cataloged in the Radio Browser directory. */
    SEARCHING_DIRECTORY,

    /** Stage 2 (+3+4): scraping the homepage itself, then its linked scripts or iframes if empty. */
    SCANNING_PAGE,

    /** Stage 5: headless-WebView last resort, only reached when [webViewSniff] is non-null and stages 1-4 found nothing. */
    RENDERING_PAGE,
}

/**
 * Turns a station's homepage URL (all a non-technical user usually has to paste into
 * [com.freqcast.ui.AddStationScreen]) into a playable stream URL, so "add station" doesn't
 * require already knowing the raw Icecast/Shoutcast mount. Tries, in order:
 * 0. A BBC Audio/Sounds live page (`/audio/play/live/{service}` or `/sounds/play/live[:/]{service}`)
 *    — the HTML never contains a stream URL, and `bbc.com` / `bbc.co.uk` is shared by every BBC
 *    station, so a homepage-host directory match cannot name the one the user pasted (ADR-0064).
 *    The public RMS sign-token plus media selector `pc` returns that service's HLS master.
 * 1. [RadioBrowserApi] - the station may already be cataloged there, keyed off its `homepage`
 *    field, with a known-good stream URL (no scraping needed).
 * 2. The homepage's own HTML - `<audio>`/`<source>` tags, linked `.pls`/`.m3u`/`.m3u8` playlists,
 *    inline JSON player configs, or raw Icecast/Shoutcast/AzuraCast URL conventions.
 * 3. Same-origin `<script>` bundles linked from the page, for sites that render the player
 *    client-side (nothing useful in the initial HTML) - re-scanned with the same patterns as
 *    step 2, plus a probe of any same-domain host they reference for the standard AzuraCast
 *    (`/api/nowplaying`) or Icecast (`/status-json.xsl`) status endpoints.
 * 4. Third-party `<iframe>` embeds (e.g. a Zeno.fm/RadioKing/Radio.co player widget), if steps 2
 *    and 3 found nothing - fetched and re-scanned the same way, with common non-player embeds
 *    (social/video/ads/maps/captcha) filtered out, falling back to the same AzuraCast/Icecast
 *    panel probe as step 3 against the iframe's own origin.
 * 5. If [webViewSniff] is supplied and steps 1-4 still found nothing - a JS-executing last resort
 *    for sites whose stream URL only exists as the result of a runtime `fetch()`, never as a
 *    literal string anywhere in the static HTML/JS (steps 2-4 are pure regex-over-text and can
 *    never find those). Not guaranteed - see [com.freqcast.util.WebViewStreamSniffer].
 *
 * Every URL this produces is still checked with [StreamValidator.isPlayableStream] before being
 * returned, same as a manually typed stream URL - a resolved candidate that turns out unreachable
 * *or* that turns out to just be another webpage (e.g. an ad/video iframe whose body coincidentally
 * matched one of the patterns above) is discarded (or, where more than one candidate exists,
 * skipped in favor of the next). The whole resolve is capped at [RESOLVE_TIMEOUT_MS] so a slow or
 * unresponsive site can't hang the caller indefinitely.
 */
class StationUrlResolver(
    private val radioBrowserApi: RadioBrowserApi = RadioBrowserApi(),
    private val streamValidator: StreamValidator = StreamValidator(),
    private val client: OkHttpClient =
        OkHttpClient
            .Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build(),
    /**
     * Stage 5 fallback: a plain suspend function rather than a WebView/Context type, so this class
     * stays pure and [StationUrlResolverTest] never needs Robolectric's non-functional
     * `ShadowWebView`. Defaults to null (stage 5 skipped) - only
     * [com.freqcast.ui.AddStationViewModel], which already holds a `Context`, wires in a real
     * [com.freqcast.util.WebViewStreamSniffer].
     */
    private val webViewSniff: (suspend (String) -> SniffOutcome)? = null,
    /**
     * Where [fromBbcLive] asks for a sign token and a media-selector document. Defaults are the
     * public BBC hosts; tests point both at [okhttp3.mockwebserver.MockWebServer].
     */
    private val bbcLiveUrls: BbcLiveUrls = BbcLiveUrls(),
) {
    /**
     * The one entry point for anything pasted into [com.freqcast.ui.AddStationScreen]'s URL field.
     * A URL that's already a reachable audio stream is used as-is ([ResolveStage.CHECKING_URL]);
     * anything else - unreachable, or reachable but serving an ordinary webpage (reachability alone
     * can't tell the two apart, the response's `Content-Type` does) - is treated as a homepage and
     * run through [resolveHomepage]'s stages 1-5.
     *
     * A TLS handshake reset is folded into [Resolution.NotFound.tlsBlocked] from either place it can
     * show up: this direct probe, or stage 5's WebView load - the pasted homepage can load over TLS
     * just fine while a *different* host its JS talks to is the one actually being blocked.
     */
    suspend fun resolve(
        url: String,
        onStage: (ResolveStage) -> Unit = {},
    ): Resolution {
        onStage(ResolveStage.CHECKING_URL)
        val probe = streamValidator.probe(url)
        if (probe.reachable && probe.looksLikeAudio) {
            // No favicon here: a bare stream URL never went through a homepage fetch, so there's
            // nothing to read a real `<link rel="icon">` from.
            return Resolution.Found(
                ResolvedStation(
                    streamUrl = url,
                    isHls = probe.contentType.orEmpty().contains("mpegurl", ignoreCase = true),
                ),
            )
        }
        val homepage = resolveHomepage(url, onStage)
        return if (homepage is Resolution.NotFound && probe.tlsHandshakeFailed) {
            Resolution.NotFound(tlsBlocked = true)
        } else {
            homepage
        }
    }

    /**
     * Stages 1-5 only, treating [homepageUrl] as a homepage without [resolve]'s direct-stream probe
     * first. Internal (not private) so [StationUrlResolverTest]'s FIFO-`enqueue`d MockWebServer
     * scripts can drive the stages without accounting for that extra probe round-trip.
     */
    internal suspend fun resolveHomepage(
        homepageUrl: String,
        onStage: (ResolveStage) -> Unit = {},
    ): Resolution {
        // Survives a RESOLVE_TIMEOUT_MS cutoff: a TLS reset stage 5 already saw still explains
        // the failure even if the pipeline then ran out of time.
        var tlsBlocked = false
        val outcome =
            withContext(Dispatchers.IO) {
                withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                    val normalizedUrl = withScheme(homepageUrl)
                    val host = hostOf(normalizedUrl) ?: return@withTimeoutOrNull null
                    // Before the directory: a BBC live URL's host is shared, so stage 1 would
                    // stop on Ambiguous and never reach a stream (ADR-0064). A miss falls through.
                    val bbcServiceId = bbcLiveServiceId(normalizedUrl)
                    if (bbcServiceId != null) {
                        onStage(ResolveStage.SCANNING_PAGE)
                        fromBbcLive(normalizedUrl, bbcServiceId)?.let { return@withTimeoutOrNull Resolution.Found(it) }
                    }
                    onStage(ResolveStage.SEARCHING_DIRECTORY)
                    when (val directoryResult = fromDirectory(normalizedUrl)) {
                        is DirectoryResult.Match -> {
                            Resolution.Found(directoryResult.station)
                        }

                        is DirectoryResult.Ambiguous -> {
                            // Stop here rather than falling through to a scraped guess that might
                            // land on a third, unrelated station - the caller surfaces the real
                            // candidate set for the user to pick from directly.
                            Resolution.Ambiguous(directoryResult.candidates)
                        }

                        DirectoryResult.NoMatch -> {
                            val page = fetchPage(normalizedUrl)
                            val redirectedUrl = page?.finalUrl
                            val redirectedMatch =
                                redirectedUrl
                                    ?.takeUnless { sameHomepage(it, normalizedUrl) }
                                    ?.let { fromDirectory(it) }
                            if (redirectedMatch is DirectoryResult.Match) {
                                return@withTimeoutOrNull Resolution.Found(redirectedMatch.station)
                            }
                            if (redirectedMatch is DirectoryResult.Ambiguous) {
                                return@withTimeoutOrNull Resolution.Ambiguous(redirectedMatch.candidates)
                            }
                            onStage(ResolveStage.SCANNING_PAGE)
                            val pageUrl = redirectedUrl ?: normalizedUrl
                            val pageHost = hostOf(pageUrl) ?: host
                            val html = page?.body
                            val pageName = html?.let(::extractTitle)
                            val pageFavicon = html?.let { extractFavicon(it, pageUrl) }
                            val htmlResult = html?.let { fromHtml(it, pageUrl, pageHost) }
                            val resolved =
                                htmlResult ?: webViewSniff?.let { sniff ->
                                    onStage(ResolveStage.RENDERING_PAGE)
                                    // The static scan found no stream, but its already-fetched
                                    // <title>/favicon are still the best name/icon candidates
                                    // available - don't lose them just because the regex scan
                                    // itself came up empty.
                                    fromWebView(sniff, pageUrl, pageHost) { tlsBlocked = true }?.let {
                                        it.copy(name = it.name ?: pageName, favicon = it.favicon ?: pageFavicon)
                                    }
                                }
                            resolved?.let { Resolution.Found(it) }
                        }
                    }
                }
            }
        return outcome ?: Resolution.NotFound(tlsBlocked = tlsBlocked)
    }

    /**
     * Resolves a single candidate the caller picked from a [Resolution.Ambiguous] set - the
     * same playability probe + favicon lookup [fromDirectory] runs for an unambiguous match, just
     * invoked directly instead of via a fresh directory search. Budgeted far tighter than
     * [RESOLVE_TIMEOUT_MS] (one stream probe + one favicon fetch, not a whole multi-stage pipeline);
     * a timeout maps to null the same as any other "candidate turned out unreachable" outcome - the
     * caller can't tell the difference and doesn't need to.
     */
    suspend fun resolveCandidate(station: RadioBrowserStation): ResolvedStation? =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(RESOLVE_CANDIDATE_TIMEOUT_MS) { toResolvedStation(station) }
        }

    /**
     * Stage 1: the directory may already carry this station, discoverable via its homepage field.
     * A root homepage matches on host; a non-root homepage matches on host and path first, then
     * falls back to host so a pasted `/listen` page still finds a listing whose homepage is `/`
     * (ADR-0079). Requires the match to be unique among the candidate set - Radio Browser is
     * community-submitted data, and it's common for several distinct stations (e.g. regional
     * affiliates of the same network) to all list the same parent-brand homepage. Picking
     * whichever one happens to have the most votes in that case would silently resolve to a
     * plausible-looking but possibly wrong station; surfacing the ambiguous set to the caller
     * ([DirectoryResult.Ambiguous]) instead of guessing is the safer failure mode. A single match
     * that turns out unplayable is [DirectoryResult.NoMatch], not ambiguous - it's a different
     * failure mode (falls through to the scraping stages) from "several plausible candidates".
     */
    private suspend fun fromDirectory(homepageUrl: String): DirectoryResult {
        val host = hostOf(homepageUrl) ?: return DirectoryResult.NoMatch
        val path = homepagePath(homepageUrl)
        if (path != "/") {
            val pathKeywords = (searchKeywords(host) + pathSearchKeywords(homepageUrl)).distinct()
            val pathResult =
                lookupDirectory(pathKeywords) { listing ->
                    homepageMatches(listing.homepage, homepageUrl)
                }
            if (pathResult != DirectoryResult.NoMatch) return pathResult
        }
        return lookupDirectory(searchKeywords(host)) { listing ->
            hostOf(listing.homepage) == host
        }
    }

    private suspend fun lookupDirectory(
        keywords: List<String>,
        matchesListing: (RadioBrowserStation) -> Boolean,
    ): DirectoryResult {
        if (keywords.isEmpty()) return DirectoryResult.NoMatch
        for (keyword in keywords) {
            val candidates =
                try {
                    radioBrowserApi.search(keyword, RadioBrowserApi.SearchBy.NAME, limit = 50)
                } catch (e: Exception) {
                    emptyList()
                }
            val matches = candidates.filter(matchesListing)
            when {
                matches.isEmpty() -> {
                    continue
                }

                matches.size == 1 -> {
                    return toResolvedStation(matches.single())?.let { DirectoryResult.Match(it) }
                        ?: DirectoryResult.NoMatch
                }

                else -> {
                    return DirectoryResult.Ambiguous(matches)
                }
            }
        }
        return DirectoryResult.NoMatch
    }

    /**
     * BBC Audio / Sounds live page → the service's HLS master (ADR-0064). The page HTML has no
     * stream URL; `GET /v2/sign/token/{service}` is unauthenticated and the media selector answers
     * `Authorization: Bearer` with a non-DRM simulcast master (`a.files.bbci.co.uk/.../service.m3u8`),
     * which itself points at the current Akamai media playlist. The master is what we save: the
     * pool id in that playlist rotates, the master does not.
     */
    private suspend fun fromBbcLive(
        pageUrl: String,
        serviceId: String,
    ): ResolvedStation? =
        coroutineScope {
            val pageDeferred = async { fetchText(pageUrl) }
            val token = bbcSignToken(serviceId)
            val hls = token?.let { bbcHlsUrl(serviceId, it) }
            if (hls == null || !streamValidator.isPlayableStream(hls)) {
                pageDeferred.cancel()
                return@coroutineScope null
            }
            val html = pageDeferred.await()
            ResolvedStation(
                streamUrl = hls,
                isHls = true,
                name = html?.let(::extractTitle),
                favicon = html?.let { extractFavicon(it, pageUrl) },
            )
        }

    private fun bbcSignToken(serviceId: String): String? {
        val body = fetchText(bbcLiveUrls.tokenUrl(serviceId)) ?: return null
        return runCatching { JSONObject(body).optString("token") }.getOrNull()?.takeIf(String::isNotBlank)
    }

    private fun bbcHlsUrl(
        serviceId: String,
        token: String,
    ): String? {
        val body =
            fetchText(
                bbcLiveUrls.mediaSelectorUrl(serviceId),
                mapOf("Authorization" to "Bearer $token"),
            ) ?: return null
        return pickBbcHlsUrl(body)
    }

    /** The stream-playability probe + favicon lookup for a single known directory listing - shared by [fromDirectory]'s unambiguous-match case and [resolveCandidate]. */
    private suspend fun toResolvedStation(match: RadioBrowserStation): ResolvedStation? =
        coroutineScope {
            // The stream-playability probe and the (possible) homepage favicon fetch are
            // independent round-trips once match is known - run them concurrently instead of one
            // after the other, same rationale as fromHtml's parallel candidate validation below.
            // Cancelled rather than awaited if the stream turns out unplayable, so an unplayable
            // match doesn't pay for a favicon fetch whose result would just be discarded anyway.
            val faviconDeferred =
                async(Dispatchers.IO) {
                    match.favicon.takeIf(String::isNotBlank) ?: faviconFromHomepage(match.homepage)
                }
            val playable = withContext(Dispatchers.IO) { streamValidator.isPlayableStream(match.url) }
            if (!playable) {
                faviconDeferred.cancel()
                return@coroutineScope null
            }
            ResolvedStation(
                streamUrl = match.url,
                isHls = match.hls,
                radioBrowserUuid = match.uuid.takeIf(String::isNotBlank),
                name = match.name.takeIf(String::isNotBlank),
                favicon = faviconDeferred.await(),
            )
        }

    /** [fromDirectory]'s outcome: a unique playable match, several plausible candidates, or nothing usable. */
    private sealed interface DirectoryResult {
        data class Match(
            val station: ResolvedStation,
        ) : DirectoryResult

        data class Ambiguous(
            val candidates: List<RadioBrowserStation>,
        ) : DirectoryResult

        data object NoMatch : DirectoryResult
    }

    /**
     * A supplementary favicon lookup for a directory match whose own listing doesn't carry one -
     * common even for well-cataloged stations (Radio Browser's `favicon` field is community-filled
     * and often just left blank). [fromDirectory] otherwise never fetches the homepage at all (that's
     * the point of a directory match - no scrape needed for the stream itself), so without this a
     * blank directory favicon means no favicon candidate ever surfaces for this class of station,
     * even when the homepage itself declares a perfectly good one. Fetches [homepageUrl] (already
     * known-good, since [fromDirectory] just matched it) far enough to read its `<link rel="icon">`
     * tags, the same way [fromHtml] would for a homepage paste that wasn't already cataloged.
     */
    private fun faviconFromHomepage(homepageUrl: String): String? {
        if (homepageUrl.isBlank()) return null
        val normalized = withScheme(homepageUrl)
        val html = fetchText(normalized) ?: return null
        return extractFavicon(html, normalized)
    }

    /**
     * Stage 2 (+3+4): scrape already-fetched [html] for a stream url, then its linked scripts or
     * iframes if that comes up empty. Takes the HTML rather than fetching it itself since
     * [resolve] now needs the page's `<title>`/favicon regardless of whether a stream url is found
     * here (stage 5 backfill) - [extractTitle]/[extractFavicon] are cheap pure regex work, so
     * re-running them here too (rather than threading values down from [resolve]) keeps this
     * function's own contract and existing test coverage unchanged.
     */
    private suspend fun fromHtml(
        html: String,
        homepageUrl: String,
        host: String,
    ): ResolvedStation? {
        val pageName = extractTitle(html)
        val pageFavicon = extractFavicon(html, homepageUrl)
        val direct = extractCandidates(html, homepageUrl)
        val candidates =
            direct
                .ifEmpty { fromLinkedScripts(html, homepageUrl, host) }
                .ifEmpty { fromIframes(html, homepageUrl) }
        val ranked = rank(candidates, host)
        // Tried in rank order, stopping at the first that validates - not all at once. rank()
        // exists precisely to put the most-likely-correct candidate first, and a page's script
        // bundle can easily contain other URL-shaped strings that are nothing to do with this
        // station (a third-party fallback/jingle host, an SDK's own telemetry endpoint, ...): those
        // are usually slow to fail (a dead/wrong host can take the full HEAD+GET timeout budget to
        // come back 404), so validating every candidate concurrently means paying that cost even
        // when the real, correctly-ranked-first candidate already answered almost immediately.
        val streamUrl =
            ranked.firstNotNullOfOrNull { url ->
                materialize(url)?.takeIf { streamValidator.isPlayableStream(it) }
            }
        return streamUrl?.let {
            ResolvedStation(
                it,
                isHls = it.contains(".m3u8", ignoreCase = true),
                name = pageName,
                favicon = pageFavicon,
            )
        }
    }

    /**
     * Stage 5: last resort for a JS-only SPA where the stream URL never appears as literal text -
     * [sniff] renders the page in a headless WebView and returns whatever stream-shaped network
     * requests it actually made. Reuses [materialize] (in case a captured request was a `.pls`/
     * `.m3u` playlist rather than the raw stream) and [rank] - WebView-sourced candidates carry no
     * surrounding textual context (unlike a regex match in HTML/JS text), so only rank's
     * host-based half does anything useful here, which is expected. A captured request that isn't
     * itself a playable stream (e.g. a Supabase-style JSON REST endpoint the page's JS called to
     * fetch its `stream_url`) is re-fetched via [fromJsonApiResponse] before being given up on -
     * [resolve]'s static-HTML favicon backfill (`pageFavicon`) never sees this JSON body, so any
     * `logo_url`/`favicon_url` field [fromJsonApiResponse] notices in it is threaded through here too
     * (confirmed real shape on surprise.fm: the same `station_settings` row that names `stream_url`
     * also carries a `logo_url`).
     */
    private suspend fun fromWebView(
        sniff: suspend (String) -> SniffOutcome,
        homepageUrl: String,
        host: String,
        onTlsBlocked: () -> Unit,
    ): ResolvedStation? {
        val outcome =
            try {
                sniff(homepageUrl)
            } catch (e: Exception) {
                SniffOutcome(emptyList())
            }
        if (outcome.hadTlsFailure) onTlsBlocked()
        val rawRequests = outcome.candidates
        val headersByUrl = rawRequests.associate { it.url to it.headers }
        val candidates = rawRequests.map { Candidate(it.url, context = "") }
        val ranked = rank(candidates, host)
        val match =
            ranked.firstNotNullOfOrNull { url ->
                materialize(url)?.takeIf { streamValidator.isPlayableStream(it) }?.let { WebViewMatch(it) }
                    ?: fromJsonApiResponse(url, headersByUrl[url].orEmpty(), host)
            }
        return match?.let {
            ResolvedStation(
                it.streamUrl,
                isHls = it.streamUrl.contains(".m3u8", ignoreCase = true),
                favicon = it.favicon,
            )
        }
    }

    /** A stream URL [fromWebView] resolved, plus a favicon candidate if [fromJsonApiResponse] happened to notice one in the same body. */
    private data class WebViewMatch(
        val streamUrl: String,
        val favicon: String? = null,
    )

    /**
     * A captured request whose own URL didn't validate as a stream might still be an API response
     * whose *body* names the real stream (the confirmed Supabase case: a `station_settings` REST
     * row with a `stream_url` field, fetched with an `apikey` header the WebView captured onto
     * [headers]). Replays the request outside the WebView via plain OkHttp - the same
     * [extractCandidates]/[rank] machinery the static-HTML stages already use works unchanged on a
     * JSON body, since [STREAM_KEY_REGEX] matches `"stream_url":"https://..."` in any text. Also
     * scans the same already-fetched body for a `logo_url`/`favicon_url`-shaped field
     * ([extractJsonFavicon]) rather than firing a second request for it - not every JSON candidate
     * carries one, but when the row that names the stream also names a logo (surprise.fm does),
     * this is the only place that body is ever in hand to check.
     */
    private suspend fun fromJsonApiResponse(
        url: String,
        headers: Map<String, String>,
        host: String,
    ): WebViewMatch? {
        val body = fetchText(url, headers) ?: return null
        val nested = rank(extractCandidates(body, url), host)
        val streamUrl =
            nested.firstNotNullOfOrNull { nestedUrl ->
                materialize(nestedUrl)?.takeIf { streamValidator.isPlayableStream(it) }
            } ?: return null
        return WebViewMatch(streamUrl, extractJsonFavicon(body))
    }

    /**
     * A favicon/logo candidate straight out of a JSON API body already fetched for
     * [fromJsonApiResponse] - same rationale as [extractFavicon] for the static-HTML stages, just a
     * different shape of source text. Not verified reachable, same as [extractFavicon].
     */
    internal fun extractJsonFavicon(body: String): String? =
        JSON_ICON_KEY_REGEX.find(body.replace("\\/", "/"))?.groupValues?.get(1)

    /**
     * A candidate favicon for [baseUrl]'s page: one `<link>` whose `rel` contains `icon`
     * (`icon`, `shortcut icon`, `apple-touch-icon`, `mask-icon`), resolved to an absolute URL.
     * Not verified reachable — the caller (favicon download) treats a 404 the same as never
     * having found a candidate at all. Unlike a stream URL, a favicon is never guessed at a
     * standard path (e.g. `/favicon.ico`) without the page actually declaring one.
     *
     * Several links are ranked, not taken in document order (ADR-0059). A mask icon, a
     * `prefers-color-scheme: dark` icon, an SVG, and a `.ico` all lose to a PNG/JPEG/WebP; a
     * declared size of 16px or less loses to a larger (or unsized) one; otherwise the larger
     * `sizes` / `imagesrcset` candidate wins. Ties keep the earlier link. The bytes are not
     * inspected here — [com.freqcast.util.IconStorage] is what keeps a transparent dark mark
     * from flattening to black when it is stored as a JPEG.
     */
    internal fun extractFavicon(
        html: String,
        baseUrl: String,
    ): String? {
        var bestScore = Int.MIN_VALUE
        var bestUrl: String? = null
        FAVICON_LINK_REGEX.findAll(html).forEach { match ->
            val attrs = linkAttributes(match.value)
            val rel = attrs["rel"].orEmpty()
            val type = attrs["type"].orEmpty()
            val media = attrs["media"].orEmpty()
            val declaredSize = parseIconSize(attrs["sizes"].orEmpty())
            val refs = mutableListOf<Pair<String, Int?>>()
            attrs["href"]?.let { refs += it to declaredSize }
            attrs["imagesrcset"]?.let { refs += parseImageSrcSet(it) }
            refs.forEach { (ref, sizePx) ->
                val url = resolveAgainst(ref, baseUrl) ?: return@forEach
                val score = faviconScore(rel, type, media, url, sizePx)
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = url
                }
            }
        }
        return bestUrl
    }

    /** The homepage's own `<title>`, a decent default station name for a page with no better one. */
    internal fun extractTitle(html: String): String? =
        TITLE_REGEX
            .find(html)
            ?.groupValues
            ?.get(1)
            ?.let(::unescapeHtmlEntities)
            ?.trim()
            ?.takeIf(String::isNotBlank)

    /** Follows same-origin `<script src>` bundles - for sites whose player is rendered client-side. */
    private suspend fun fromLinkedScripts(
        html: String,
        baseUrl: String,
        host: String,
    ): List<Candidate> {
        val scriptUrls =
            linkedUrls(html, baseUrl, SCRIPT_SRC_REGEX, MAX_LINKED_SCRIPTS) { it == host || it.endsWith(".$host") }

        val candidates = mutableListOf<Candidate>()
        val discoveredOrigins = linkedSetOf<String>()
        val subdomainRegex = Regex("""(https?://[\w-]+\.${Regex.escape(host)}(?::\d+)?)""", RegexOption.IGNORE_CASE)

        val bodies =
            coroutineScope {
                scriptUrls.map { scriptUrl -> async(Dispatchers.IO) { scriptUrl to fetchText(scriptUrl) } }.awaitAll()
            }
        for ((scriptUrl, body) in bodies) {
            if (body == null) continue
            candidates += extractCandidates(body, scriptUrl)
            subdomainRegex.findAll(body).forEach { discoveredOrigins += it.groupValues[1].lowercase() }
        }

        // The AzuraCast/Icecast panel probe below only matters for a script that references a
        // self-hosted panel origin *without* the stream URL itself appearing anywhere in the
        // script text - if extractCandidates already found something above, every discovered
        // origin's probe would just be 1-2 more round-trips (each almost always a plain 404, since
        // most subdomains a minified bundle happens to mention - analytics, a CMS, unrelated
        // mirrors - were never an AzuraCast/Icecast panel to begin with) spent confirming what's
        // already known. A large SPA bundle can easily reference several such subdomains, so
        // skipping this when unnecessary is a real, not theoretical, latency save.
        if (candidates.isEmpty()) {
            val panelResults =
                coroutineScope {
                    discoveredOrigins
                        .map { origin ->
                            async(Dispatchers.IO) { origin to panelStreamUrl(origin) }
                        }.awaitAll()
                }
            panelResults.forEach { (origin, streamUrl) ->
                if (streamUrl != null) candidates += Candidate(streamUrl, origin)
            }
        }

        return candidates
    }

    /**
     * Follows third-party `<iframe>` embeds - the common way a small station drops in a
     * ready-made player widget (Zeno.fm, RadioKing, Radio.co, ...) instead of writing its own.
     * Unlike [fromLinkedScripts] these are expected to be cross-origin, so obvious non-player
     * embeds (social/video/ads/maps/captcha widgets) are filtered out by host instead.
     */
    private suspend fun fromIframes(
        html: String,
        baseUrl: String,
    ): List<Candidate> {
        val iframeUrls =
            linkedUrls(html, baseUrl, IFRAME_SRC_REGEX, MAX_IFRAMES) { urlHost ->
                IFRAME_HOST_BLOCKLIST.none { blocked -> urlHost == blocked || urlHost.endsWith(".$blocked") }
            }

        return coroutineScope {
            iframeUrls
                .map { iframeUrl ->
                    async(Dispatchers.IO) {
                        val fromBody = fetchText(iframeUrl)?.let { extractCandidates(it, iframeUrl) }.orEmpty()
                        if (fromBody.isNotEmpty()) return@async fromBody
                        val origin = iframeUrl.toHttpUrlOrNull()?.let(::originOf) ?: return@async emptyList()
                        panelStreamUrl(origin)?.let { listOf(Candidate(it, iframeUrl)) }.orEmpty()
                    }
                }.awaitAll()
                .flatten()
        }
    }

    /** URLs an `<... src="...">` attribute matched by [regex] resolves to, deduped, host-filtered by [hostAllowed] and capped at [max]. */
    private fun linkedUrls(
        html: String,
        baseUrl: String,
        regex: Regex,
        max: Int,
        hostAllowed: (String) -> Boolean,
    ): List<String> =
        regex
            .findAll(html)
            .mapNotNull { resolveAgainst(it.groupValues[1], baseUrl) }
            .filter { url ->
                url
                    .toHttpUrlOrNull()
                    ?.host
                    ?.lowercase()
                    ?.let(hostAllowed) == true
            }.distinct()
            .take(max)
            .toList()

    /**
     * `scheme://host[:port]` - the port is kept when it isn't the scheme's default, since a
     * self-hosted Icecast panel typically listens on a non-default one (`:8000`).
     */
    private fun originOf(url: HttpUrl): String {
        val port = if (url.port != HttpUrl.defaultPort(url.scheme)) ":${url.port}" else ""
        return "${url.scheme}://${url.host}$port"
    }

    /** Well-known status endpoints for the two most common self-hosted radio panels, at [origin] (`scheme://host[:port]`). */
    internal fun panelStreamUrl(origin: String): String? = fromAzuraCast(origin) ?: fromIcecast(origin)

    private fun fromAzuraCast(origin: String): String? {
        val body = fetchText("$origin/api/nowplaying") ?: return null
        return try {
            val stations = JSONArray(body)
            if (stations.length() == 0) return null
            stations
                .getJSONObject(0)
                .getJSONObject("station")
                .optString("listen_url")
                .takeIf(String::isNotBlank)
        } catch (e: Exception) {
            null
        }
    }

    private fun fromIcecast(origin: String): String? {
        val body = fetchText("$origin/status-json.xsl") ?: return null
        return try {
            val source = JSONObject(body).getJSONObject("icestats").opt("source")
            val obj =
                when (source) {
                    is JSONArray -> if (source.length() > 0) source.getJSONObject(0) else return null
                    is JSONObject -> source
                    null -> return null
                    else -> return null
                }
            obj.optString("listenurl").takeIf(String::isNotBlank)
        } catch (e: Exception) {
            null
        }
    }

    /** Resolves a `.pls`/`.m3u` playlist link to the stream URL inside it; passes anything else through. */
    private fun materialize(url: String): String? =
        when {
            url.endsWith(".pls", ignoreCase = true) -> fetchText(url)?.let(::parsePls)
            url.endsWith(".m3u", ignoreCase = true) -> fetchText(url)?.let(::parseM3u)
            else -> url
        }

    private fun parsePls(text: String): String? =
        text
            .lineSequence()
            .firstOrNull { it.trim().startsWith("File1=", ignoreCase = true) }
            ?.substringAfter("=")
            ?.trim()
            ?.takeIf { it.startsWith("http", ignoreCase = true) }

    private fun parseM3u(text: String): String? =
        text
            .lineSequence()
            .map(String::trim)
            .firstOrNull { it.startsWith("http", ignoreCase = true) }

    /** Scans [text] (HTML or JS) for anything that looks like a stream URL, keeping surrounding context for [rank]. */
    internal fun extractCandidates(
        text: String,
        baseUrl: String,
    ): List<Candidate> {
        val unescaped = text.replace("\\/", "/")
        val results = mutableListOf<Candidate>()

        fun collect(
            regex: Regex,
            resolveRelative: Boolean,
        ) {
            regex.findAll(unescaped).forEach { m ->
                val raw = if (m.groupValues.size > 1) m.groupValues[1] else m.value
                val url = if (resolveRelative) resolveAgainst(raw, baseUrl) else raw.takeIf { it.startsWith("http") }
                if (url != null) {
                    val contextStart = maxOf(0, m.range.first - 200)
                    results += Candidate(url, unescaped.substring(contextStart, m.range.first))
                }
            }
        }

        collect(AUDIO_SRC_REGEX, resolveRelative = true)
        collect(STREAM_KEY_REGEX, resolveRelative = false)
        collect(PLAYLIST_REF_REGEX, resolveRelative = true)
        collect(EXTENSION_URL_REGEX, resolveRelative = false)
        collect(PORT_STREAM_REGEX, resolveRelative = false)
        collect(PATH_STREAM_REGEX, resolveRelative = false)

        return results
    }

    /**
     * Orders candidates by how likely they are to be *this* station's stream, for pages whose
     * player config lists a whole network of sibling stations (see [Candidate]'s context window):
     * a candidate hosted on a subdomain of the target site outranks a third-party host, and beyond
     * that a candidate whose nearby text shares a word with the site's own domain label outranks
     * one that doesn't (e.g. "jazz" in both "radiojazzfm.ru" and a nearby `"title":"Jazz FM"`).
     */
    internal fun rank(
        candidates: List<Candidate>,
        host: String,
    ): List<String> {
        val label = searchKeyword(host) ?: return candidates.map { it.url }.distinct()
        return candidates
            .distinctBy { it.url }
            .sortedByDescending { candidate ->
                val urlHost =
                    candidate.url
                        .toHttpUrlOrNull()
                        ?.host
                        ?.lowercase()
                        .orEmpty()
                val hostScore = if (urlHost.contains(label)) 2 else 0
                val contextScore =
                    WORD_REGEX
                        .findAll(candidate.context)
                        .map { it.value.lowercase() }
                        .count { it.length >= 3 && it !in GENERIC_WORDS && label.contains(it) }
                hostScore + contextScore
            }.map { it.url }
    }

    private fun resolveAgainst(
        ref: String,
        baseUrl: String,
    ): String? {
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref
        val base = baseUrl.toHttpUrlOrNull() ?: return null
        return base.resolve(ref)?.toString()
    }

    /**
     * The registrable-ish label RadioBrowser station names tend to contain, e.g. "silver" from
     * "silver.ru". Country-code second-level suffixes (`co.uk`, `com.au`) are skipped so
     * `heart.co.uk` yields `heart`.
     */
    internal fun searchKeyword(host: String): String? {
        val labels = host.split(".")
        if (labels.size < 2) return null
        val suffixLabels =
            if (labels.size >= 3 && labels[labels.size - 2] in SECOND_LEVEL_SUFFIXES) {
                3
            } else {
                2
            }
        return labels[labels.size - suffixLabels].takeIf { it.length >= 3 }
    }

    /**
     * Directory name-search keys for [host]: the concatenated domain label first, then spaced
     * variants. Radio Browser's `name` filter is a substring match, so `"classicfm"` misses a
     * listing named `"Classic FM"` even when that listing's homepage host is `classicfm.com`.
     * A later key is tried only when the previous one produced no homepage-host match.
     */
    internal fun searchKeywords(host: String): List<String> {
        val primary = searchKeyword(host) ?: return emptyList()
        val keywords = linkedSetOf(primary)
        val hyphenSpaced =
            primary
                .replace('-', ' ')
                .replace('_', ' ')
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        if (hyphenSpaced.isNotBlank()) keywords += hyphenSpaced
        DIRECTORY_LABEL_SUFFIXES.forEach { suffix ->
            if (primary.endsWith(suffix)) {
                val prefix = primary.removeSuffix(suffix).trimEnd('-', '_')
                if (prefix.length >= 3) keywords += "$prefix $suffix"
            }
        }
        if (primary.startsWith("radio") && primary.length >= 6) {
            val rest = primary.removePrefix("radio").trimStart('-', '_')
            if (rest.isNotEmpty()) keywords += "radio $rest"
        }
        return keywords.toList()
    }

    /**
     * Last path segment of a non-root homepage, plus its spaced form. A redirected station page
     * such as `/jazz-fm` is often the only searchable name once the original host has moved.
     */
    internal fun pathSearchKeywords(url: String): List<String> {
        val segment =
            homepagePath(url)
                .substringAfterLast('/')
                .trim()
        if (segment.length < 3) return emptyList()
        val keywords = linkedSetOf(segment)
        val spaced =
            segment
                .replace('-', ' ')
                .replace('_', ' ')
                .replace(WHITESPACE_REGEX, " ")
                .trim()
        if (spaced.isNotBlank()) keywords += spaced
        return keywords.toList()
    }

    internal fun homepagePath(url: String): String =
        try {
            withScheme(url)
                .toHttpUrlOrNull()
                ?.encodedPath
                ?.trimEnd('/')
                ?.ifEmpty { "/" }
                ?.lowercase()
                ?: "/"
        } catch (e: Exception) {
            "/"
        }

    internal fun homepageMatches(
        listingHomepage: String,
        targetUrl: String,
    ): Boolean =
        hostOf(listingHomepage) == hostOf(targetUrl) &&
            homepagePath(listingHomepage) == homepagePath(targetUrl)

    internal fun sameHomepage(
        left: String,
        right: String,
    ): Boolean = homepageMatches(left, right)

    internal fun hostOf(url: String): String? =
        try {
            withScheme(url)
                .toHttpUrlOrNull()
                ?.host
                ?.removePrefix("www.")
                ?.lowercase()
        } catch (e: Exception) {
            null
        }

    private fun withScheme(url: String): String = if (!url.contains("://")) "http://$url" else url

    /**
     * Service id from a BBC Audio or Sounds live page, or null. Same parser for every national
     * station (`bbc_radio_fourfm`, `bbc_radio_one`, …) — the id is whatever the path names.
     * An optional port is only so tests can serve the page from [okhttp3.mockwebserver.MockWebServer].
     */
    internal fun bbcLiveServiceId(url: String): String? =
        BBC_LIVE_URL_REGEX
            .matchEntire(withScheme(url).trim())
            ?.groupValues
            ?.get(1)
            ?.lowercase()

    /**
     * GETs [url] as text, capped at [MAX_FETCH_BYTES] via [okhttp3.Response.peekBody] - a page is
     * never anywhere near that large, but an audio stream mistaken for a homepage (e.g. a
     * directory-search false positive) is unbounded, and peeking rather than reading the full
     * body means this returns instead of hanging on one.
     */
    private fun fetchText(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String? = fetchPage(url, headers)?.body

    /**
     * GETs [url] as text and keeps the URL after redirects. Directory matching uses that final
     * homepage when the pasted host has moved (ADR-0079).
     */
    private fun fetchPage(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): FetchedPage? =
        try {
            val requestBuilder =
                Request
                    .Builder()
                    .url(url)
                    .header("User-Agent", STREAM_USER_AGENT)
            headers.forEach { (name, value) -> requestBuilder.header(name, value) }
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    null
                } else {
                    FetchedPage(
                        finalUrl = response.request.url.toString(),
                        body = response.peekBody(MAX_FETCH_BYTES).string(),
                    )
                }
            }
        } catch (e: Exception) {
            null
        }

    private data class FetchedPage(
        val finalUrl: String,
        val body: String,
    )

    /** A stream-URL-shaped match plus the text just before it, used only to disambiguate in [rank]. */
    internal data class Candidate(
        val url: String,
        val context: String,
    )

    companion object {
        private const val MAX_LINKED_SCRIPTS = 8
        private const val MAX_IFRAMES = 4
        private const val MAX_FETCH_BYTES = 2_000_000L

        /**
         * Overall budget for one [resolve] call, however many network round-trips it takes. Wide
         * enough to let stage 5 (headless WebView, itself budgeted up to
         * [com.freqcast.util.WebViewStreamSniffer.DEFAULT_TIMEOUT_MS]) run with real room left even
         * in the worst case where stages 1-4 already consumed a meaningful chunk of it.
         */
        private const val RESOLVE_TIMEOUT_MS = 45_000L

        /** Budget for [resolveCandidate] - one stream probe + one favicon fetch, not a whole multi-stage pipeline. */
        private const val RESOLVE_CANDIDATE_TIMEOUT_MS = 15_000L

        private val TITLE_REGEX = Regex("""<title\b[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)

        /**
         * `bbc.com/audio/play/live/{id}` and `bbc.co.uk/sounds/play/live/{id}` or `live:{id}`.
         * Other BBC paths (articles, schedules, episode pages) do not match.
         */
        private val BBC_LIVE_URL_REGEX =
            Regex(
                "^https?://(?:www\\.)?bbc\\.(?:com|co\\.uk)(?::\\d+)?" +
                    "/(?:audio/play/live/|sounds/play/live[:/])([A-Za-z0-9_]+)/?(?:\\?[^#]*)?(?:#.*)?$",
                RegexOption.IGNORE_CASE,
            )

        /**
         * HTTPS HLS connection with the lowest `priority` number (BBC uses 10 ahead of 20).
         * Falls back to HTTP HLS when the document has no HTTPS one. Null when nothing is HLS.
         */
        internal fun pickBbcHlsUrl(json: String): String? {
            val media = runCatching { JSONObject(json).optJSONArray("media") }.getOrNull() ?: return null
            val candidates =
                (0 until media.length()).flatMap { index ->
                    val connections =
                        media.optJSONObject(index)?.optJSONArray("connection") ?: return@flatMap emptyList()
                    (0 until connections.length()).mapNotNull { connectionIndex ->
                        val connection = connections.optJSONObject(connectionIndex) ?: return@mapNotNull null
                        val href = connection.optString("href")
                        val hls = connection.optString("transferFormat").equals("hls", ignoreCase = true)
                        val https =
                            connection.optString("protocol").equals("https", ignoreCase = true) ||
                                href.startsWith("https://")
                        val priority = connection.optString("priority").toIntOrNull() ?: Int.MAX_VALUE
                        if (!hls || (!href.startsWith("http://") && !href.startsWith("https://"))) {
                            null
                        } else {
                            Triple(https, priority, href)
                        }
                    }
                }
            val httpsCandidates = candidates.filter { it.first }
            return (httpsCandidates.ifEmpty { candidates }).minByOrNull { it.second }?.third
        }

        private val HTML_ENTITIES =
            mapOf(
                "&amp;" to "&",
                "&lt;" to "<",
                "&gt;" to ">",
                "&quot;" to "\"",
                "&#39;" to "'",
                "&apos;" to "'",
                "&nbsp;" to " ",
            )

        private fun unescapeHtmlEntities(text: String): String =
            HTML_ENTITIES.entries.fold(text) { acc, (entity, char) -> acc.replace(entity, char) }

        /** Excluded from [rank]'s context-overlap scoring: generic enough to match almost any radio site's domain. */
        private val GENERIC_WORDS =
            setOf("radio", "live", "stream", "station", "online", "music", "player", "net", "www", "http", "https")
        private val WHITESPACE_REGEX = Regex("\\s+")

        /**
         * Second-level labels that are part of a public suffix, not the station's own name.
         * `heart.co.uk` must search `heart`; taking `co` skips the directory entirely.
         */
        private val SECOND_LEVEL_SUFFIXES =
            setOf("co", "com", "org", "net", "ac", "gov", "edu", "or", "ne", "nom", "gob", "go", "ltd", "plc")

        /** Concatenated domain endings that station names usually write as a separate word. */
        private val DIRECTORY_LABEL_SUFFIXES = listOf("radio", "fm")
        private val WORD_REGEX = Regex("[A-Za-z]+")
        private val AUDIO_SRC_REGEX =
            Regex("""<(?:audio|source)\b[^>]*\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val SCRIPT_SRC_REGEX = Regex("""<script\b[^>]*\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val IFRAME_SRC_REGEX = Regex("""<iframe\b[^>]*\bsrc=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val FAVICON_LINK_REGEX =
            Regex("""<link\b[^>]*\brel=["'][^"']*icon[^"']*["'][^>]*>""", RegexOption.IGNORE_CASE)
        private val LINK_ATTR_REGEX =
            Regex("""([A-Za-z_:][-A-Za-z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        private val ICON_SIZE_REGEX = Regex("""(\d+)\s*x\s*\d+""", RegexOption.IGNORE_CASE)

        private fun linkAttributes(tag: String): Map<String, String> {
            val attrs = mutableMapOf<String, String>()
            LINK_ATTR_REGEX.findAll(tag).forEach { match ->
                val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
                attrs[match.groupValues[1].lowercase()] = value
            }
            return attrs
        }

        /** Largest `NxN` in a `sizes` attribute, or 256 for `any`. Null when the attribute is empty. */
        private fun parseIconSize(sizes: String): Int? {
            if (sizes.isBlank()) return null
            if (sizes.equals("any", ignoreCase = true)) return 256
            return ICON_SIZE_REGEX
                .findAll(sizes)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .maxOrNull()
                ?.takeIf { it > 0 }
        }

        /** `192w` → 192, `2x` → 96. Anything else is an unsized candidate. */
        private fun srcSetSize(descriptor: String?): Int? {
            if (descriptor == null) return null
            val number = descriptor.dropLast(1)
            return when {
                descriptor.endsWith("w") -> number.toIntOrNull()
                descriptor.endsWith("x") -> number.toDoubleOrNull()?.times(48.0)?.toInt()
                else -> null
            }
        }

        /** `imagesrcset` entries as a URL to a pixel size (`192w`, or a `2x` density times 48). */
        private fun parseImageSrcSet(srcset: String): List<Pair<String, Int?>> =
            srcset.split(',').mapNotNull { part ->
                val tokens = part.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
                val url = tokens.firstOrNull() ?: return@mapNotNull null
                val descriptor = tokens.getOrNull(1)?.lowercase()
                url to srcSetSize(descriptor)
            }

        /**
         * Higher is a better station icon. Penalties stack, so a mask-icon SVG still loses to a
         * small PNG, and a dark-mode PNG still loses to a light one of any reasonable size.
         * A negative score is still returned: a page whose only icon is a mask or an SVG keeps
         * that URL rather than ending up with none.
         */
        private fun faviconScore(
            rel: String,
            type: String,
            media: String,
            url: String,
            sizePx: Int?,
        ): Int {
            val relL = rel.lowercase()
            val typeL = type.lowercase()
            val mediaL = media.lowercase()
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            var score = 0
            if ("mask-icon" in relL) score -= 2_000
            if ("prefers-color-scheme" in mediaL && "dark" in mediaL) score -= 800
            val svg = "svg" in typeL || path.endsWith(".svg")
            val ico = path.endsWith(".ico") || "x-icon" in typeL || "vnd.microsoft.icon" in typeL
            if (svg) score -= 1_000
            if (ico) score -= 500
            score +=
                when {
                    sizePx == null -> 48
                    sizePx <= 16 -> -300 + sizePx
                    else -> sizePx.coerceAtMost(256)
                }
            val rasterExt =
                path.endsWith(".png") ||
                    path.endsWith(".jpg") ||
                    path.endsWith(".jpeg") ||
                    path.endsWith(".webp") ||
                    path.endsWith(".gif")
            val rasterType = "png" in typeL || "jpeg" in typeL || "webp" in typeL || "gif" in typeL
            if (!svg && !ico && (rasterExt || rasterType)) score += 30
            if ("apple-touch-icon" in relL) score += 10
            return score
        }

        /**
         * Hosts an `<iframe>` on a station's homepage is essentially never a player widget for -
         * video/social/ad/analytics embeds. Not meant to be exhaustive (new ones show up
         * constantly): it only exists to skip requests that would waste the resolve budget on
         * something obviously irrelevant. [StreamValidator.isPlayableStream]'s Content-Type
         * check, not this list, is what actually guards against a false-positive candidate slipping
         * through from a host this list doesn't happen to cover.
         */
        private val IFRAME_HOST_BLOCKLIST =
            setOf(
                "youtube.com",
                "youtube-nocookie.com",
                "facebook.com",
                "twitter.com",
                "x.com",
                "instagram.com",
                "tiktok.com",
                "vimeo.com",
                "spotify.com",
                "soundcloud.com",
                "google.com",
                "recaptcha.net",
                "doubleclick.net",
                "googletagmanager.com",
                "googlesyndication.com",
                "disqus.com",
                "vk.com",
                "ok.ru",
                "rutube.ru",
                "mail.ru",
                "yandex.ru",
                "dzen.ru",
            )
        private val PLAYLIST_REF_REGEX =
            Regex("""["']([^"'\s]+\.(?:pls|m3u8?))(?:["'?]|\s)""", RegexOption.IGNORE_CASE)
        private val STREAM_KEY_REGEX =
            Regex(
                """"(?:stream_url|streamUrl|stream|audio_url|audioUrl|mp3Url|radioUrl)"\s*:\s*"(https?:[^"]+)"""",
                RegexOption.IGNORE_CASE,
            )

        /** [extractJsonFavicon]'s key alternation - same convention as [STREAM_KEY_REGEX], for a favicon/logo field instead of the stream. */
        private val JSON_ICON_KEY_REGEX =
            Regex(
                """"(?:favicon_url|faviconUrl|logo_url|logoUrl|icon_url|iconUrl)"\s*:\s*"(https?:[^"]+)"""",
                RegexOption.IGNORE_CASE,
            )
        private val EXTENSION_URL_REGEX =
            Regex(
                """https?://[\w.-]+(?::\d{2,5})?(?:/[\w\-./%]*)?\.(?:mp3|aac|ogg|opus|m3u8)(?:\?[\w=&%.\-]*)?""",
                RegexOption.IGNORE_CASE,
            )
        private val PORT_STREAM_REGEX =
            Regex("""https?://[\w.-]+:(?:8000|8080|8888|9000)(?:/[\w\-./%;]*)?""", RegexOption.IGNORE_CASE)
        private val PATH_STREAM_REGEX =
            Regex(
                """https?://[\w.-]+(?::\d{2,5})?/(?:stream|listen|live|;stream)(?:\.mp3)?[\w\-./%;]*""",
                RegexOption.IGNORE_CASE,
            )
    }
}
