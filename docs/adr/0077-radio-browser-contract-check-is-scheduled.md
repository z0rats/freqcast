# ADR-0077: The live Radio Browser contract check runs on a schedule

Status: Accepted · Area: CI

**Decision.** `.github/workflows/radio-browser-api.yml` runs `.github/scripts/check-radio-browser-api.py` on Tuesdays and on `workflow_dispatch`. The job calls `https://all.api.radio-browser.info` and checks the fields and endpoints Freqcast uses. A failure opens or comments on one issue; a later pass closes it. Pull-request CI does not run this check.

**Because (scar).** `RadioBrowserApi` tests use `MockWebServer` fixtures, so a renamed live field stays green. Nearby kept reading `distance` after the directory switched to `geo_distance` (ADR-0076). The public mirrors are community-run and can fail independently of the app, so a live call must not block an unrelated merge. `supported_version` stayed `1` across that rename, and the GitHub changelog is stale, so neither is a sufficient watch.

**Rejected.**
- Run the live check on every pull request — a mirror outage would fail merges that did not touch Discover.
- Watch only `/json/stats` `supported_version` or the GitHub changelog — both missed the `geo_distance` rename.
