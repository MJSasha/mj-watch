# Feature Specification: Recover from Playback Errors

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for recover from playback errors.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Recover from Playback Errors (Priority: P1)

As a viewer whose stream is slow or interrupted, I want to understand the player state and recover when playback can continue.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a stream buffers before its first frame, **When** the viewer starts playback, **Then** the app must show loading feedback and show measured progress when available.
2. **Given** the fixture produces a recoverable HTTP or decoder failure, **When** the failure reaches the player, **Then** the app must attempt the applicable bounded recovery and resume playback if it succeeds.
3. **Given** an unsupported or persistent failure remains after recovery, **When** the viewer reaches the error state, **Then** the app must show an actionable failure message and the available retry or exit controls.

### Edge Cases

- A supported HEVC Range Extensions decoder failure may receive a single compatibility retry.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a stream buffers before its first frame, the app MUST show loading feedback and show measured progress when available when the viewer starts playback.
- **FR-002**: If the fixture produces a recoverable HTTP or decoder failure, the app MUST attempt the applicable bounded recovery and resume playback if it succeeds when the failure reaches the player.
- **FR-003**: If an unsupported or persistent failure remains after recovery, the app MUST show an actionable failure message and the available retry or exit controls when the viewer reaches the error state.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. No unmeasured progress is presented as a percentage.
- **SC-002**: In acceptance scenario 2, verify the following result. The recoverable fixture resumes without repeated user actions.
- **SC-003**: In acceptance scenario 3, verify the following result. The viewer can leave the error state or explicitly retry without an endless retry loop.

## Assumptions

- Decoder behavior depends on device and codec. A fixture or device with the affected format is required to verify a particular recovery path.

## Sources

- [PlaybackRecovery.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackRecovery.kt), [PlaybackStatus.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackStatus.kt), [PlaybackSplash.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackSplash.kt), [CHANGELOG.md](../../CHANGELOG.md)
