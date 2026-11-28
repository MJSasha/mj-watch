# Feature Specification: Move to Another Managed Host

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for move to another managed host.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Move to Another Managed Host (Priority: P1)

As a server owner changing hosts, I want to move data and keep existing devices connected to the same account.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the authorized source and eligible destination pass preflight, **When** the owner runs the supported migration and the destination passes health checks, **Then** the app must make the migrated service available and show the new host connection state to clients.
2. **Given** an existing device reaches the former server after a completed migration, **When** the device verifies the announced destination and resumes sync, **Then** the app must use the new server address with the existing valid account and keep local downloads available.
3. **Given** the announced destination has the wrong identity or fails verification, **When** the device attempts to follow the move, **Then** the app must keep credentials scoped and show that the new connection could not be verified.

### Edge Cases

- The prior host must remain reachable long enough for returning clients to discover the destination.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the authorized source and eligible destination pass preflight, the app MUST make the migrated service available and show the new host connection state to clients when the owner runs the supported migration and the destination passes health checks.
- **FR-002**: If an existing device reaches the former server after a completed migration, the app MUST use the new server address with the existing valid account and keep local downloads available when the device verifies the announced destination and resumes sync.
- **FR-003**: If the announced destination has the wrong identity or fails verification, the app MUST keep credentials scoped and show that the new connection could not be verified when the device attempts to follow the move.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The destination exposes the migrated server identity and data before the source announces the move.
- **SC-002**: In acceptance scenario 2, verify the following result. The same account connects at the new address and its local downloads remain visible.
- **SC-003**: In acceptance scenario 3, verify the following result. The unverified host receives no reused session credentials.

## Assumptions

- The app provides guidance and status. The owner initiates the host transfer using the documented tool with verified access to both hosts.

## Sources

- [ServerMigrationScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerMigrationScreen.kt), [ManagedController.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ManagedController.kt), [README.md](../../server/README.md), [migrate.py](../../server/migrate.py)
