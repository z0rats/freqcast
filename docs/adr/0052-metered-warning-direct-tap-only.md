# ADR-0052: The metered-connection warning gates only a direct play tap

Status: Accepted · Area: ui / settings

**Decision.** `SettingsStore.warnOnMeteredConnection` (default `true`); the check (`ConnectivityManager.isActiveNetworkMetered`) lives in `MainScreen` and gates only a direct play tap on a `StationItem` row (ADR-0063). Pausing is not gated. App-launch playback (ADR-0073) is not gated either: the user opted in.

**Because.** The other paths are already-in-progress switches or background starts with no good confirmation surface.

**Rejected.**
- Gating the mini player / full-screen bar (including skip), widget, Android Auto, or wake-up alarm.
