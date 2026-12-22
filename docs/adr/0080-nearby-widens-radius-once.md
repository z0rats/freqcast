# ADR-0080: Nearby doubles the radius once when the first search is empty

Status: Accepted · Area: discovery

**Decision.** `RadioBrowserApi.searchNearby()` still starts at `NEARBY_RADIUS_METERS` (50 km, ADR-0042). If that radius returns no stations, it retries once at twice the metres and keeps that result, including a second empty list. The landing-page demo does the same.

**Because (scar).** A Chekhov (Moscow Oblast) coarse fix at `55.153, 37.490` returned HTTP 200 `[]` at 50 km. The nearest geotagged directory stations sat at ~53 km. Coverage in Radio Browser is sparse outside large cities, and a 50 km city-level circle can miss the nearest tagged stations by a few kilometres.

**Accepting.** An empty first search costs a second round-trip. Stations found only on the widened pass can be up to 100 km away.

**Rejected.**
- Raise the default radius to 100 km — dense cities would download a larger first page on every tap.
- Keep widening (`×2`, `×4`, …) until something appears — unbounded distance stops meaning "near me".
- Widen in the ViewModel — the directory client already owns the geo query; a second caller (the demo) would otherwise miss the retry.
