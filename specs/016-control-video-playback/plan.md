# Implementation Plan: Refresh the Video Player

**Feature**: `016-control-video-playback` | **Planning branch**: `main` | **Date**: 2026-11-28

**Inputs**: [Playback specification](spec.md), [approved visual reference](design/approved-player.png), and the existing contracts for [tracks](../017-select-media-tracks/spec.md), [series](../018-navigate-series-playback/spec.md), and [playback preferences](../038-set-playback-preferences/spec.md).

## Summary

Add a readable season and episode label, slide-in panels for episodes and playback settings, rounded controls, and a mint-to-cyan timeline with the approved slimmer track. The panels sit over the full-width player on phone, tablet, and Android TV. Existing playback and preference actions remain the source of behavior. The [UI contract](contracts/player-ui.md) defines the approved changes and the narrowly scoped device adaptations.

## Technical Context

- **Language and runtime** — Kotlin 2.3.0, JDK 21, Android min SDK 26 and target SDK 36.
- **Dependencies** — existing Jetpack Compose, Material 3, Media3 1.11.1, and Android graphics APIs.
- **Storage** — existing playback preferences and episode queue inputs. UI state and panel image are transient.
- **Testing** — JUnit, Compose instrumentation, current-build screenshots and native touch or D-pad input.
- **Structure** — shared implementation in `playback`, verified through `app-mobile` and `app-tv`.
- **Performance** — bound panel capture to a small frame on demand, avoid extra video reads during ordinary playback, and preserve timeline interaction geometry throughout panel transitions.
- **Scope** — local Android player UI, including offline and managed playback entry points. Server and wire contracts are outside this change.

## Constitution Check

| Principle | Pre-research gate | Post-design gate |
| --- | --- | --- |
| I. Device experience | Cover touch and D-pad | Panels handle Back and restore focus, verified on phone, tablet, and TV |
| II. Contracts and data | Preserve playback actions and saved data | Keep existing queue index, content identity, preference callbacks, and storage |
| III. Credentials and trust | Use synthetic or licensed fixtures | Panel images stay in memory and verification evidence uses fixture media |
| IV. Verification | Require current-build native validation | Record exact revision, screenshots, device classes and gaps in [quickstart](quickstart.md) |
| V. Reproducibility | Reuse local tooling and run heavy checks serially | Existing Gradle and instrumentation commands cover both app targets |
| VI. Recovery | Preserve local and remote playback | Check seek, switch, resume, offline rendering, and menu recovery |

The design passes the planning gates. Runtime acceptance is tracked by the [validation guide](quickstart.md).

## Project Structure

### Documentation

- [Research decisions](research.md)
- [Data model](data-model.md)
- [UI contract](contracts/player-ui.md)
- [Validation guide](quickstart.md)
- [Approved visual reference](design/approved-player.png)

### Source Code

- `playback/src/main/java/dev/mjwatch/playback/` — `PlayerControls.kt`, `TvPlayerControls.kt`, `PlayerTimeline.kt`, `PlaybackActivity.kt`, and existing menu and video-frame handling.
- `core/src/main/java/dev/mjwatch/core/ReleaseDetails.kt` — existing season and episode resolver.
- `playback/src/androidTest/`, `app-mobile/src/androidTest/`, and `app-tv/src/androidTest/` — native player and app entry-point checks.

## Implementation Sequence

1. Bind the header and list labels to the current queue item. Reuse existing parsed metadata and preserve the index used by episode switching. Verify films and unrecognized labels before applying the new chrome.
2. Update the shared timeline drawing and primary icons. Preserve seek geometry, timing and input semantics. Verify native seek and pause/resume with the panel closed.
3. Add a shared right overlay for episodes, video settings, and existing audio and subtitle menus. Wire existing actions and the settings submenus. Verify episode and settings selection, dismissal, focus containment, and restoration before adding blur.
4. Add the bounded blurred video background and dark fallback. Verify playback and panel transitions on supported API levels with a valid, missing and stale frame.
5. Run the validation guide for phone, tablet, and Android TV and compare rendered screenshots with the approved reference.

## Complexity Tracking

No constitution exceptions identified.
