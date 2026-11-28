# Feature Specification: Try the Demo

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for try the demo.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Try the Demo (Priority: P1)

As a viewer without a configured server, I want to try the app with bundled sample content.

The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** no personal server is configured, **When** the viewer opens the demo from the connection choices, **Then** the app must open the demonstration experience with sample content.
2. **Given** a bundled title is available, **When** the viewer opens it and starts playback, **Then** the app must play the bundled sample on the current device.
3. **Given** the viewer is using the demo, **When** the viewer opens connection settings to configure a real service, **Then** the app must offer the connection choices for leaving the demo.

### Edge Cases

- The demo uses bundled content and may differ from a live provider catalog.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If no personal server is configured, the app MUST open the demonstration experience with sample content when the viewer opens the demo from the connection choices.
- **FR-002**: If a bundled title is available, the app MUST play the bundled sample on the current device when the viewer opens it and starts playback.
- **FR-003**: If the viewer is using the demo, the app MUST offer the connection choices for leaving the demo when the viewer opens connection settings to configure a real service.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. At least one bundled title is visible without entering credentials.
- **SC-002**: In acceptance scenario 2, verify the following result. The sample reaches playback on the test device.
- **SC-003**: In acceptance scenario 3, verify the following result. A real connection can be configured from the demo experience.

## Assumptions

- Test with network access disabled when verifying bundled sample playback.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt), [CHANGELOG.md](../../CHANGELOG.md)
