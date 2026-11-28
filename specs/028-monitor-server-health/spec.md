# Feature Specification: Monitor Server Health and Resources

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for monitor server health and resources.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Monitor Server Health and Resources (Priority: P1)

As a server owner, I want to see whether the server and its services are healthy and have capacity.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the managed server is reachable, **When** the owner opens the server overview, **Then** the app must show current server health and available service status.
2. **Given** the owner has opened Server Resources, **When** the screen completes repeated readings, **Then** the app must show available memory, disk, and CPU readings as they become available.
3. **Given** the last status check cannot reach the server, **When** the owner views the status, **Then** the app must show the failed or unavailable status without presenting it as a fresh successful reading.

### Edge Cases

- A separate data disk is shown when the server reports one.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the managed server is reachable, the app MUST show current server health and available service status when the owner opens the server overview.
- **FR-002**: If the owner has opened Server Resources, the app MUST show available memory, disk, and CPU readings as they become available when the screen completes repeated readings.
- **FR-003**: If the last status check cannot reach the server, the app MUST show the failed or unavailable status without presenting it as a fresh successful reading when the owner views the status.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The status reflects the fixture's healthy or unhealthy service state.
- **SC-002**: In acceptance scenario 2, verify the following result. CPU appears after readings are sufficient and the displayed resources match the fixture.
- **SC-003**: In acceptance scenario 3, verify the following result. The failure is distinguishable from a newly healthy check.

## Assumptions

- Host resource details depend on server capability and owner access.

## Sources

- [ServerStatusOverview.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerStatusOverview.kt), [ServerResourcesScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerResourcesScreen.kt), [README.md](../../server/README.md)
