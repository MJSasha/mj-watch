# Feature Specification: Restart, Clean, or Restore the Server

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for restart, clean, or restore the server.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Restart, Clean, or Restore the Server (Priority: P1)

As a server owner, I want to perform maintenance with clear confirmation and recovery behavior.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a supported server is healthy and the owner can reauthenticate, **When** the owner confirms a restart or supported cache-clear operation, **Then** the app must run the selected operation and report its resulting state.
2. **Given** an eligible encrypted archive is present and the owner authorizes restore, **When** the owner supplies the archive passphrase and confirms restoration, **Then** the app must restore the verified archive and require fresh sign-in for affected sessions.
3. **Given** an archive fails preflight or its password is wrong, **When** the owner attempts restoration, **Then** the app must show the failure without replacing the current dataset.

### Edge Cases

- Documented bootstrap or owner password recovery can require authorized host access.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a supported server is healthy and the owner can reauthenticate, the app MUST run the selected operation and report its resulting state when the owner confirms a restart or supported cache-clear operation.
- **FR-002**: If an eligible encrypted archive is present and the owner authorizes restore, the app MUST restore the verified archive and require fresh sign-in for affected sessions when the owner supplies the archive passphrase and confirms restoration.
- **FR-003**: If an archive fails preflight or its password is wrong, the app MUST show the failure without replacing the current dataset when the owner attempts restoration.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The operation receipt reflects the chosen action.
- **SC-002**: In acceptance scenario 2, verify the following result. The restored dataset is visible after sign-in and prior sessions no longer grant access.
- **SC-003**: In acceptance scenario 3, verify the following result. The current dataset remains usable after the failed restore.

## Assumptions

- The server exposes these operations through supported owner maintenance. Backup creation and signed updates have separate specifications.

## Sources

- [HostPanel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/HostPanel.kt), [ServerScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerScreens.kt), [README.md](../../server/README.md), [SERVER-MANAGEMENT-V1.md](../../docs/testing/SERVER-MANAGEMENT-V1.md)
