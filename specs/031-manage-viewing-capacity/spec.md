# Feature Specification: Manage Viewing Limits and Active Streams

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for manage viewing limits and active streams.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Manage Viewing Limits and Active Streams (Priority: P1)

As a server owner, I want to limit concurrent usage and identify or stop a specific stream or download.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the server offers automatic and manual limits, **When** the owner saves valid server and per-account limits, **Then** the app must show the updated limits and apply them to new viewing requests.
2. **Given** the server has active playback and download activity, **When** the owner opens the active list, **Then** the app must show the available account, device, and file details.
3. **Given** a known stream and a separate stream are active, **When** the owner confirms stopping the chosen stream, **Then** the app must stop that stream without stopping the unrelated stream.

### Edge Cases

- HEAD requests do not use playback slots. An idle transfer releases capacity after the configured idle period.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the server offers automatic and manual limits, the app MUST show the updated limits and apply them to new viewing requests when the owner saves valid server and per-account limits.
- **FR-002**: If the server has active playback and download activity, the app MUST show the available account, device, and file details when the owner opens the active list.
- **FR-003**: If a known stream and a separate stream are active, the app MUST stop that stream without stopping the unrelated stream when the owner confirms stopping the chosen stream.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. A request at the configured limit is refused while existing supported streams continue.
- **SC-002**: In acceptance scenario 2, verify the following result. The test owner can distinguish the intended activity from another active item.
- **SC-003**: In acceptance scenario 3, verify the following result. Only the selected stream is stopped.

## Assumptions

- The server must support stream inspection and stopping. Limits cover managed activity reported by that server.

## Sources

- [PlaybackLimitsPanel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/PlaybackLimitsPanel.kt), [PlaybackStreamsPanel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/PlaybackStreamsPanel.kt), [README.md](../../server/README.md), [CHANGELOG.md](../../CHANGELOG.md)
