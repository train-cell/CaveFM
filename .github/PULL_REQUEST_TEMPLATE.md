## Summary

Describe the user-facing change or fix and link any related issue(s).

## Type of Change

- [ ] Bug fix (non-breaking change fixing an issue)
- [ ] New feature (non-breaking change adding functionality)
- [ ] UI/UX, accessibility, or localization improvement (EL/EN)
- [ ] Documentation, artwork, or community station pack

## Verification Checklist

- [ ] `./scripts/verify_all.sh` passes locally (ktlint, unit tests, lintDebug, assembleDebug, `<300 LOC` cap, hygiene scans)
- [ ] `./gradlew :app:assembleRelease --console=plain` succeeds
- [ ] Zero skipped or `@Ignore` tests added
- [ ] No secrets, API keys, personal URLs, or PII added to code, logs, fixtures, or presets
- [ ] Both `values/console.xml` (EN) and `values-el/console.xml` (EL) updated for any new user-facing string
- [ ] Room schema version incremented with an explicit `Migration` + test (if database changed; existing `app/schemas/*.json` untouched)

## Testing Notes

Clearly distinguish what was verified in **JVM / Robolectric** vs on a **physical Android device** (if applicable).

## Screenshots (Before / After)

Attach or link updated visuals for UI changes (compact `320×640`, standard, landscape, tablet, or `2.0×` font scale).
