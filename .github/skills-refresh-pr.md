## Summary
- Reinstalls `appfunctions`, `android-intent-security`, and `r8-analyzer` from [android/skills](https://github.com/android/skills).
- Deletes files the CLI no longer ships, refreshes each `LICENSE.txt`, and removes `media3-cast-integration` if it appears.

## Test plan
- [ ] The diff is only under `.claude/skills/`
- [ ] `media3-cast-integration` is not added
- [ ] Confirm the skill text still matches this app before merging
