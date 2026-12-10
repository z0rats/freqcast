# ADR-0066: A stored palette id resolves to role colors; light themes are an empty column

Status: Accepted · Area: ui / theme

**Decision.** `SettingsStore` keeps `theme_mode` (`dark` / `light` / `system`) and `theme_palette` (`amber` / `night` / `sea` / `pine` / `violet` / `rose`). `resolveTheme(preference, systemIsDark)` is the only place that turns that choice into a `FreqcastColors` (Material scheme plus accent, cards, text, gradient, scrim, status-bar icon flag). `FreqcastTheme` publishes the stored choice into a process-wide `ThemePreferences` flow and provides `LocalFreqcastColors`. Screens read composable role tokens (`glass_accent`, `card_surface`, …). v1 authors only the dark column of each palette; `light` is null, and a light or system request uses the dark column. The settings UI offers the six palettes and always leaves the mode at `dark`. The home-screen widget paints `gradientStart`, `textPrimary` and `textHint` from the same resolver and is refreshed when the palette changes. Unknown stored strings read as `dark` and `amber`. The choice is not part of the station backup.

**Because.** The retro-radio look lives mostly outside `ColorScheme` (gradient, glass cards, accent). Recoloring `primary` alone would leave those pixels amber. A later light theme, a custom seed, or a per-role override has to be another input to this resolver. Screens should not grow a second set of call sites for it.

**Accepting.** Six hand-built dark palettes, not a free color. `night` is a palette (near-black surfaces, amber accent), not a third mode. Light and system can be stored and resolved, but nothing in the UI writes them yet, and both currently look like the dark column. `isSystemInDarkTheme()` is back, confined to `FreqcastTheme` and the widget.

**Rejected.**
- A dark-only hue shift of one seed — a light theme then needs a different generator, and the call sites would be rewritten again.
- Material You's dynamic scheme as the whole theme — its neutral surfaces replace the charcoal gradient, and it is missing below API 31 (`minSdk` is 29).
- Shipping light palettes in the same change — the column exists so they can be filled later; designing them was not part of the first version.
- Storing the resolved ARGB values — a preset tweak or a future override would be stuck to whatever was painted.
