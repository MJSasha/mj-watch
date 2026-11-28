# Feature Specification: Manage an Account Session

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for manage an account session.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Manage an Account Session (Priority: P1)

As a signed-in viewer, I want to disconnect this device while choosing what happens to my local account data.

The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a signed-in account has unsent changes, **When** the viewer opens the sign-out confirmation, **Then** the app must show the unsent-change count and the local data choices.
2. **Given** the viewer chooses to retain local account data, **When** the viewer confirms sign-out and later signs back into the same account, **Then** the app must disconnect the session and allow that account to regain its retained local data.
3. **Given** the viewer chooses to remove local account data, **When** the viewer confirms sign-out, **Then** the app must clear the local account history, favorites, and unsent changes while preserving the server copies.

### Edge Cases

- Canceling the confirmation leaves the current account connected.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a signed-in account has unsent changes, the app MUST show the unsent-change count and the local data choices when the viewer opens the sign-out confirmation.
- **FR-002**: If the viewer chooses to retain local account data, the app MUST disconnect the session and allow that account to regain its retained local data when the viewer confirms sign-out and later signs back into the same account.
- **FR-003**: If the viewer chooses to remove local account data, the app MUST clear the local account history, favorites, and unsent changes while preserving the server copies when the viewer confirms sign-out.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The confirmation exposes both local-data choices.
- **SC-002**: In acceptance scenario 2, verify the following result. Only the original account regains the retained local changes.
- **SC-003**: In acceptance scenario 3, verify the following result. The local account data is cleared and the server records still exist.

## Assumptions

- This feature covers leaving the current account on this device. Device revocation and account data synchronization are documented separately.

## Sources

- [AccountScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/AccountScreens.kt), [ManagedController.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ManagedController.kt), [MANAGED-V1.md](../../docs/contracts/MANAGED-V1.md)
