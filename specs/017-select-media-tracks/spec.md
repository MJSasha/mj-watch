# Feature Specification: Choose Audio and Subtitles

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for choose audio and subtitles.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Choose Audio and Subtitles (Priority: P1)

As a viewer whose source offers multiple tracks, I want to choose an audio or subtitle track and set my preferred audio language.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a video offers more than one playable audio track, **When** the viewer opens the track menu and selects a different track, **Then** the app must play the selected audio and make its selection visible in the menu.
2. **Given** a video offers subtitle tracks, **When** the viewer chooses a subtitle track or turns it off, **Then** the app must apply the subtitle choice.
3. **Given** a supported audio preference is set, **When** the viewer opens a compatible video without an overriding saved audio choice, **Then** the app must apply the preferred language when a corresponding track is available.

### Edge Cases

- Track availability and language labels depend on the source; a missing preference cannot create a track.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a video offers more than one playable audio track, the app MUST play the selected audio and make its selection visible in the menu when the viewer opens the track menu and selects a different track.
- **FR-002**: If a video offers subtitle tracks, the app MUST apply the subtitle choice when the viewer chooses a subtitle track or turns it off.
- **FR-003**: If a supported audio preference is set, the app MUST apply the preferred language when a corresponding track is available when the viewer opens a compatible video without an overriding saved audio choice.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The selected entry and audible audio change together.
- **SC-002**: In acceptance scenario 2, verify the following result. The selected subtitle appears in the fixture and disappears when switched off.
- **SC-003**: In acceptance scenario 3, verify the following result. The offered preferred-language track is selected for the fixture.

## Assumptions

- Use a fixture with known selectable audio and subtitle content so the visible state can be checked against playback.

## Sources

- [PlaybackMenu.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackMenu.kt), [PlaybackActivity.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackActivity.kt), [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [CHANGELOG.md](../../CHANGELOG.md)
