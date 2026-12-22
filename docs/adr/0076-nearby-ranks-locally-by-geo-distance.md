# ADR-0076: Nearby reads `geo_distance` and ranks the radius locally

Status: Accepted · Area: discovery

**Decision.** `RadioBrowserApi.searchNearby()` reads `geo_distance` (and still accepts the older `distance` field), requests the radius with `limit=10000`, then sorts by distance and keeps the caller's `limit`. The landing-page demo does the same.

**Because (scar).** Live station JSON now carries metres in `geo_distance`. The client still read `distance`, so "Near me" never showed kilometres. `order=distance` is not a supported sort: the directory maps an unknown `order` to name, and `limit=30` then kept the alphabetically first stations in the radius rather than the nearest ones. Unit tests stayed green because the mock still returned `distance`.

**Accepting.** Nearby downloads the stations inside the radius (a few hundred around a dense city) instead of trusting the directory to return the nearest page.

**Rejected.**
- Keep `order=distance` and `limit=30` — the directory currently sorts that page by name.
- Read only `geo_distance` — a mirror that still sends `distance` would lose the kilometre label again.
