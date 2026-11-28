# Tasks: Refresh the Video Player

**Input**: [Spec](spec.md), [plan](plan.md), [player UI contract](contracts/player-ui.md), [data model](data-model.md), [research](research.md), and [quickstart](quickstart.md).

## Phase 1: Setup

- [X] T001 Verify the existing Android build and ignore configuration in `settings.gradle.kts`, `playback/build.gradle.kts`, and `.gitignore`.

## Phase 2: Foundation

- [X] T002 Reuse the episode resolver in `core/src/main/java/dev/mjwatch/core/ReleaseDetails.kt` to derive display metadata and preserve selection by queue index in `playback/src/main/java/dev/mjwatch/playback/PlaybackEpisode.kt`. Implement the fields in [data-model.md](data-model.md#data-model--player-refresh) for Current title (existing title, current queue index, optional resolved season and episode) and Episode row (original queue index, season, episode label or sanitized file name, current indicator).

## Phase 3: User Story 1 — Control Video Playback (P1)

**Goal**: Keep transport and Back behavior usable on touch and TV with the refreshed player chrome.

**Independent test**: Pause and resume a fixture, seek and verify elapsed time, then open and close a panel using native input. Verify the series header, current marker, fallback labels and settings actions through the player.

- [X] T003 [US1] Adapt native episode-list, focus, and settings tests in `app-mobile/src/androidTest/java/dev/mjwatch/mobile/MobilePlayerDesignTest.kt`, `playback/src/androidTest/java/dev/mjwatch/playback/MobileGesturesTest.kt`, `app-tv/src/androidTest/java/dev/mjwatch/tv/SeriesPlaybackUiTest.kt`, `app-tv/src/androidTest/java/dev/mjwatch/tv/TvPlayerBehaviorTest.kt`, and `playback/src/androidTest/java/dev/mjwatch/playback/TvRemoteControlsTest.kt`.
- [X] T004 [P] [US1] Refresh the shared track rendering in `playback/src/main/java/dev/mjwatch/playback/PlayerTimeline.kt`. Apply [data-model.md](data-model.md#data-model--player-refresh) Timeline.position, Timeline.duration, Timeline.buffered position, and Timeline.seek preview without changing seek bounds or input mapping.
- [X] T005 [US1] Bind the header and rounded transport controls, including offline episode metadata from `design-system/src/main/java/dev/mjwatch/designsystem/OfflineScreen.kt`, in `playback/src/main/java/dev/mjwatch/playback/PlayerControls.kt` and `playback/src/main/java/dev/mjwatch/playback/TvPlayerControls.kt`.
- [X] T006 [US1] Build the shared right-side panel and route episodes, settings, tracks, nested Back, and opener focus through `playback/src/main/java/dev/mjwatch/playback/PlaybackMenu.kt` and `playback/src/main/java/dev/mjwatch/playback/PlaybackActivity.kt`. Implement [data-model.md](data-model.md#data-model--player-refresh) Open panel (panel type, optional submenu, opener and current focus target).
- [X] T007 [US1] Add a bounded aligned video snapshot and retain the dark fallback in `playback/src/main/java/dev/mjwatch/playback/PlaybackMenu.kt` and `playback/src/main/java/dev/mjwatch/playback/PlaybackActivity.kt`. Enforce [data-model.md](data-model.md#data-model--player-refresh) Panel background (optional low-resolution frame snapshot and media/surface ownership).

## Phase 4: Validation

- [X] T008 Run Android unit, lint, and assembly checks from `specs/016-control-video-playback/quickstart.md`.
- [X] T009 Verify the running phone, tablet, and Android TV builds with native input and record revision, screenshots, and any gaps in `specs/016-control-video-playback/quickstart.md`.

## Dependencies and delivery

Setup precedes foundation, then US1, then validation. Native test updates and the timeline renderer can be prepared independently because they touch separate files. Land and verify the header and transport first, then the shared panel and finally the panel background. US1 is the MVP.
