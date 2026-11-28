# Validate the Player Refresh

Use JDK 21, the repository Android SDK configuration, and a phone, tablet profile, and Android TV emulator or device. Run one heavy build or emulator at a time. Record the exact revision, APK version, OS, form factor and input used. Take fresh screenshots of the candidate build using the local demo fixture or openly licensed media.

From the repository root:

```sh
./gradlew :playback:testDebugUnitTest :app-mobile:lintDebug :app-tv:lintDebug
./gradlew :app-mobile:assembleDebug :app-tv:assembleDebug
```

With a single relevant emulator connected per run:

```sh
./gradlew :playback:connectedDebugAndroidTest
./gradlew :app-mobile:connectedDebugAndroidTest
./gradlew :app-tv:connectedDebugAndroidTest
```

Run the playback instrumentation on touch and TV as applicable. Use the mobile APK on the tablet profile. Verify from normal player entry points:

1. Open the first demo episode, pause and seek, open the series list, and select the second episode. The header and current marker update together. Use a multi-season or mixed-identity fixture to check grouping and fallback labels.
2. Open video settings and open and close a submenu. Check that the scrubber, elapsed time and player positions match before opening and after closing. Change a setting, then open a supported audio or subtitle track menu and verify that its existing action applies.
3. On TV, use D-pad and Back to verify focus confinement, a visible focus outline, distinct current episode marking, and focus return. On mobile and tablet, verify tap, scroll, close, orientation and enlarged text.
4. Open an ordinary film, an offline episode, and a managed stream. Verify film-specific labels, playback while the panel is open, and pause/seek/resume after dismissal. Exercise the older API or unavailable-frame fallback and an item switch with the panel open to check stale-frame handling.
5. Capture panel-closed, episode-panel, and settings-panel states where applicable. Compare with the [UI contract](contracts/player-ui.md) and [reference](design/approved-player.png). Record any cases that require a physical device or remain unverified.

## Verification on 2026-11-29

The debug APKs use version 0.12.58 (1278) and were built with JDK 21 from the feature working tree based on `dc26a7fa72fa7cfe06534065ac1c57c1d05527ef`. Playback unit tests passed (27), both app lint checks passed, and both app APKs and all three instrumentation APKs assembled.

| Debug APK | SHA-256 |
| --- | --- |
| Mobile | `00c12e5ea63a88c609f5b3e3b9198594d946a98017166f7371d304333448bb25` |
| Android TV | `c20ba3707459348cf26c75780b2a517d53a4bdd9833a77cad8dfe8d1e881df5a` |

| API 36 emulator | Native input and coverage | Current-build captures |
| --- | --- | --- |
| Pixel 2 phone, 1920 × 1080 landscape | Touch. Pause, resume, double-tap seek, season picker, current episode marker, settings submenu and Back, and stable seek bounds. The timeline has no outer focus frame. | [Controls](verification/phone/initial.png), [episodes](verification/phone/episode-panel.png), [settings](verification/phone/video-menu.png) |
| Pixel Tablet, 2560 × 1600, 125% font scale | The same touch flow with enlarged text. | [Controls](verification/tablet/initial.png), [episodes](verification/tablet/episode-panel.png), [settings](verification/tablet/video-menu.png) |
| Android TV 1080p | D-pad. Five app tests with fixture video and 22 playback instrumentation tests. Covered seek preview and cancellation, focus containment and return, nested Back, settings and track actions, and selection from a 177-episode HTTP fixture. | [Controls](verification/tv/player-play.png), [episodes](verification/tv/player-episodes-dialog.png), [settings](verification/tv/player-video-dialog.png) |

Seven mobile gesture and timeline instrumentation tests passed. The phone's two-phase offline check passed with local film and series fixtures, including playback after a cold start with network access disabled.

The screenshots show the full-width video, the right-side blurred panel, and the fixed timeline beneath it. TV focus remains visible at the timeline thumb and in the panel. Physical devices, protected surfaces, API 26–30, a live managed server, and the full unrelated connected suites remain outside this run.
