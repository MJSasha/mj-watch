# Feature Specification: Set or Change the Owner Password

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for set or change the owner password.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Set or Change the Owner Password (Priority: P1)

As a server owner, I want to keep a valid owner password available for protected operations.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the owner has a current password and enters valid replacement credentials, **When** the owner confirms the password change, **Then** the app must save the replacement and report success.
2. **Given** the current password is incorrect, **When** the owner requests a replacement, **Then** the app must reject the change and leave the current password active.
3. **Given** the owner cannot use an app-based password change, **When** the owner opens the maintenance guidance, **Then** the app must show the supported bootstrap or host recovery path when applicable.

### Edge Cases

- A maintenance action that requires the owner password remains gated until a valid password is provided.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the owner has a current password and enters valid replacement credentials, the app MUST save the replacement and report success when the owner confirms the password change.
- **FR-002**: If the current password is incorrect, the app MUST reject the change and leave the current password active when the owner requests a replacement.
- **FR-003**: If the owner cannot use an app-based password change, the app MUST show the supported bootstrap or host recovery path when applicable when the owner opens the maintenance guidance.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The new password is accepted for a subsequent protected operation.
- **SC-002**: In acceptance scenario 2, verify the following result. The failed attempt does not change the password.
- **SC-003**: In acceptance scenario 3, verify the following result. The owner can identify the documented alternative without the app weakening reauthentication.

## Assumptions

- Host recovery requires authorized server access. This covers the owner password used for maintenance.

## Sources

- [HostPanel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/HostPanel.kt), [README.md](../../server/README.md)
