# Feature Specification: Set Playback Preferences

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for set playback preferences.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Set Playback Preferences (Priority: P1)

As a viewer configuring future playback, I want to choose preferred tracks, quality, skip behavior, and available buffering options.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the playback settings offer quality, audio, and subtitle preferences, **When** the viewer changes the preferences, **Then** the app must use the saved preferences for eligible later playback.
2. **Given** the app offers the opening and ending skip options, **When** the viewer changes the skip preferences, **Then** the app must apply the saved preferences when the next eligible episode provides skip markers.
3. **Given** the playback buffer control is available and the device reports limited resources, **When** the viewer chooses a buffer and starts a new video, **Then** the app must apply the configured buffer subject to current device resource limits.

### Edge Cases

- A preferred audio language or resolution may be absent in a particular source.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the playback settings offer quality, audio, and subtitle preferences, the app MUST use the saved preferences for eligible later playback when the viewer changes the preferences.
- **FR-002**: If the app offers the opening and ending skip options, the app MUST apply the saved preferences when the next eligible episode provides skip markers when the viewer changes the skip preferences.
- **FR-003**: If the playback buffer control is available and the device reports limited resources, the app MUST apply the configured buffer subject to current device resource limits when the viewer chooses a buffer and starts a new video.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. A later launch with compatible content uses the selected preference where applicable.
- **SC-002**: In acceptance scenario 2, verify the following result. The enabled and disabled fixture runs expose the expected skip behavior.
- **SC-003**: In acceptance scenario 3, verify the following result. The displayed estimate and the permitted setting reflect the device's available capacity.

## Assumptions

- This describes preferences for later sessions. In-player track selection and server cache budgets are separate features.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [PlaybackBuffer.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackBuffer.kt), [README.md](../../server/README.md), [CHANGELOG.md](../../CHANGELOG.md)
