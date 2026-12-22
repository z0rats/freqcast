# ADR-0079: Directory lookup follows a homepage redirect and can match a station path

Status: Accepted · Area: discovery

**Decision.** After `fromDirectory` misses on the pasted URL, `resolveHomepage` fetches that page once and, if the final URL after redirects is a different homepage, runs `fromDirectory` again on the final URL. A root homepage still matches listings by host (ADR-0037). A non-root homepage first matches listings whose homepage host and path are the same, searching the host keywords plus the last path segment and its spaced form (`/jazz-fm` → `jazz-fm`, `jazz fm`); if that misses, it falls back to the host match so a pasted `/listen` page still finds a listing whose homepage is `/`. Several path matches stay `Ambiguous` (ADR-0037). Scraping then uses the redirected page.

**Because (scar).** `https://www.jazzfm.com` and `https://www.planetrock.com` redirect to `https://www.hellorayo.co.uk/jazz-fm` and `.../planet-rock`. Radio Browser lists those stations under the Rayo homepage, so a host match against `jazzfm.com` / `planetrock.com` finds nothing. The Rayo HTML also lists sister-station streams, so falling through to scraping can save the wrong mount.

**Accepting.** Resolving a moved homepage pays one extra page fetch before scraping. A listing whose homepage is a third URL that neither the paste nor the redirect lands on still misses.

**Rejected.**
- Matching every listing on the redirected host — `hellorayo.co.uk` is shared by the whole Rayo network.
- Matching by station name alone — `Jazz FM` also names unrelated stations on `jazz.fm`, `jazzfm.lt`, and others.
- Hard-coding Rayo / Jazz FM / Planet Rock hosts — the same redirect-plus-path shape can appear on any network homepage.
