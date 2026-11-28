# Feature Specification: Start and Control Playback on TV

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for start and control playback on tv.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Start and Control Playback on TV (Priority: P1)

As a phone user with a connected TV, I want to send a managed title to the TV and control the resulting session from the phone.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a managed account has an available paired TV, **When** the viewer chooses the TV playback action and selects that receiver, **Then** the app must start the chosen content on that TV and show the remote session on the phone.
2. **Given** the remote session is active, **When** the viewer sends a supported command from the phone or Android media controls, **Then** the app must apply the command to the receiver and reflect its updated state.
3. **Given** the user wants to watch on the phone while a TV is available, **When** the viewer chooses local playback, **Then** the app must play locally through the normal phone route.

### Edge Cases

- An unavailable or unauthorized TV cannot accept the command; standalone TV playback remains available.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a managed account has an available paired TV, the app MUST start the chosen content on that TV and show the remote session on the phone when the viewer chooses the TV playback action and selects that receiver.
- **FR-002**: If the remote session is active, the app MUST apply the command to the receiver and reflect its updated state when the viewer sends a supported command from the phone or Android media controls.
- **FR-003**: If the user wants to watch on the phone while a TV is available, the app MUST play locally through the normal phone route when the viewer chooses local playback.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The selected TV plays the content and an unselected receiver does not start it.
- **SC-002**: In acceptance scenario 2, verify the following result. The TV and the phone agree on the result of a pause or resume command.
- **SC-003**: In acceptance scenario 3, verify the following result. The phone starts its own player without requiring a TV selection.

## Assumptions

- Both devices must use the same managed account. This feature covers MJ Watch's paired-device playback.

## Sources

- [RemoteScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/RemoteScreens.kt), [RemotePlaybackService.kt](../../playback/src/main/java/dev/mjwatch/playback/RemotePlaybackService.kt), [README.md](../../docs/testing/phone-tv/README.md)
