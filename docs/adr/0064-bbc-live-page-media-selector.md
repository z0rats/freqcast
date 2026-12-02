# ADR-0064: A pasted BBC live page is resolved via the public media selector, before the directory

Status: Accepted · Area: discovery

**Decision.** `StationUrlResolver` treats `bbc.com/audio/play/live/{service}` and `bbc.co.uk/sounds/play/live/{service}` (also `live:{service}`) as a BBC live page. Before the directory stage it `GET`s `https://rms.api.bbc.co.uk/v2/sign/token/{service}` (no API key) and calls media selector 6, mediaset `pc`, with `Authorization: Bearer`. The saved stream is the HTTPS HLS connection with the lowest `priority` number; `isHls` is true. The service id is whatever that path names (`bbc_radio_fourfm`, `bbc_radio_one`, …). A miss falls through to stages 1–5. The page `<title>` and favicon are still taken from the HTML.

**Because.** Pasting `https://www.bbc.com/audio/play/live/bbc_radio_fourfm` found nothing playable (scar: a 3.17.2 report, "Can't get BBC radio 4"). The HTML is a Next.js shell with no stream URL. A directory match keys off homepage host, and `bbc.com` / `bbc.co.uk` is shared, so stage 1 either misses or stops on `Ambiguous` (ADR-0037) instead of naming this service. The selector's HTTPS HLS href is a stable master (`a.files.bbci.co.uk/.../{service}.m3u8`) whose media playlist is the current Akamai simulcast; segment GETs with `STREAM_USER_AGENT` return 200.

**Accepting.** The token and selector are undocumented public endpoints the Sounds page itself calls; if BBC withdraws mediaset `pc` for anonymous tokens, this path misses and falls through. The saved master is one extra playlist hop versus the Akamai media playlist. UK-only programmes are absent from the `nonuk` rendition that mediaset returns.

**Rejected.**
- Homepage-host directory match — ambiguous for this host (ADR-0037), and the reported page's host is not the homepage Radio Browser stores.
- Hardcoded `as-hls-ww-live.akamaized.net/pool_…` URLs — the pool id rotates; the master the selector returns is the stable pointer.
- WebView sniff (ADR-0038) as the way to find this stream — the playlist is not requested as a literal page subresource until a signed player boots; the token call is one HTTP round-trip and is unit-testable.
- A Radio 4-only URL table — the path slug is already the service id the selector takes.
