# Feature Specification: Control Video Playback

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for control video playback.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Control Video Playback (Priority: P1)

As a viewer watching a title, I want to pause, seek, and resume playback using the controls available on my device.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a playable video is open, **When** the viewer pauses and resumes it, **Then** the app must reflect the paused and playing states and continue from the current position.
2. **Given** a seekable video is playing, **When** the viewer seeks using the timeline or the available jump controls, **Then** the app must move to the requested position and update the displayed time.
3. **Given** the TV player controls have focus, **When** the viewer presses Back during playback or preparation, **Then** the app must dismiss the current layer or leave the player through its normal navigation path.

### Edge Cases

- A long video displays hours when the elapsed time or duration calls for it.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a playable video is open, the app MUST reflect the paused and playing states and continue from the current position when the viewer pauses and resumes it.
- **FR-002**: If a seekable video is playing, the app MUST move to the requested position and update the displayed time when the viewer seeks using the timeline or the available jump controls.
- **FR-003**: If the TV player controls have focus, the app MUST dismiss the current layer or leave the player through its normal navigation path when the viewer presses Back during playback or preparation.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The position stays fixed while paused and advances after resume.
- **SC-002**: In acceptance scenario 2, verify the following result. The next displayed playback position matches the intended seek within normal tolerance.
- **SC-003**: In acceptance scenario 3, verify the following result. The viewer can reach the prior screen without an unintended seek.

## Assumptions

- This covers in-player transport on the current device. Phone-to-TV control and track choices are described separately.

## Sources

- [PlaybackActivity.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackActivity.kt), [TV-BUTTONS.md](../../docs/testing/TV-BUTTONS.md), [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt)
