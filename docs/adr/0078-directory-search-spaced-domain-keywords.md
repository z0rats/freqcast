# ADR-0078: Directory lookup retries spaced domain-label keywords

Status: Accepted · Area: discovery

**Decision.** `fromDirectory` builds name-search keys with `searchKeywords(host)`. The first key is `searchKeyword(host)`: the registrable label, skipping a country-code second-level suffix (`heart.co.uk` → `heart`, `classicfm.com` → `classicfm`). Further keys are the same label with hyphens/underscores turned into spaces, a split before a trailing `fm` or `radio` when the prefix is at least three letters (`classicfm` → `classic fm`, `smoothradio` → `smooth radio`), and a split after a leading `radio` (`radiox` → `radio x`). Each key is searched in order (`limit = 50`); the first key that yields one or more homepage-host matches decides `Match` / `Ambiguous` / unplayable-`NoMatch` exactly as ADR-0037. A key that matches no homepage host falls through to the next key. Scraping still runs only when every key misses.

**Because (scar).** Pasting `https://www.classicfm.com` found nothing playable (issue #53, app 3.21.0). Radio Browser name search is a substring match, so `classicfm` does not hit the listing named `Classic FM`, whose homepage host is `classicfm.com`. The homepage HTML sends listening to Global Player and contains no stream URL. The same concatenated-label miss hits `capitalfm.com` and `smoothradio.com`. Separately, `searchKeyword` used the second-level label, so `heart.co.uk` searched `co` (length 2) and skipped the directory.

**Accepting.** A spaced retry can surface several sister streams that share the homepage; the user picks from `CandidateStationPickerSheet` (ADR-0037). Extra directory round-trips happen only after the previous key missed. A listing whose Radio Browser homepage is a different host is handled by following the pasted page's redirect (ADR-0079).

**Rejected.**
- Guessing the highest-voted homepage-host match — ADR-0037.
- Searching the bare prefix (`classic`) — too many unrelated names inside the 50-row cap.
- Following `player_url` / Global Player pages as a Classic FM special case — the directory already has the Icecast mounts, and those player pages mix in 401 HLS.
