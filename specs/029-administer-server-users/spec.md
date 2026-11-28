# Feature Specification: Administer Server Users and Devices

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for administer server users and devices.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Administer Server Users and Devices (Priority: P1)

As a server owner, I want to control who can use the server and remove their access when needed.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a regular user and their devices are listed, **When** the owner revokes a selected device, **Then** the app must remove that device's access without removing the user or their library.
2. **Given** a regular account has an active session, **When** the owner confirms blocking that account, **Then** the app must show the account as blocked and stop its access.
3. **Given** the last active owner is selected, **When** the owner attempts an operation that would remove the last owner, **Then** the app must prevent blocking or deleting that owner.

### Edge Cases

- Deleting an eligible account is irreversible and requires deliberate confirmation. Bulk device revocation leaves the account and its history in place.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a regular user and their devices are listed, the app MUST remove that device's access without removing the user or their library when the owner revokes a selected device.
- **FR-002**: If a regular account has an active session, the app MUST show the account as blocked and stop its access when the owner confirms blocking that account.
- **FR-003**: If the last active owner is selected, the app MUST prevent blocking or deleting that owner when the owner attempts an operation that would remove the last owner.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The revoked device loses access and the account still exists.
- **SC-002**: In acceptance scenario 2, verify the following result. The blocked account cannot continue using the managed server.
- **SC-003**: In acceptance scenario 3, verify the following result. At least one active owner remains.

## Assumptions

- These actions require administrative access. Invitation creation and acceptance have their own specification.

## Sources

- [UsersScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/UsersScreen.kt), [UsersController.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/UsersController.kt), [README.md](../../server/README.md)
