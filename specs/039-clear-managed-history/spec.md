# Feature Specification: Clear Account Viewing History

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for clear account viewing history.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Clear Account Viewing History (Priority: P1)

As a managed account holder, I want to erase the openings and positions for my account while keeping favorites.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the current account has viewing openings, positions, and favorites, **When** the viewer confirms clearing that account's history, **Then** the app must remove its openings and positions while retaining favorites.
2. **Given** another account has viewing history on the same server, **When** the viewer clears only the current account's history, **Then** the app must leave the other account's history intact.
3. **Given** an offline device was holding an edit from before the clear, **When** the device reconnects, **Then** the app must reject stale history that would silently re-create the deleted record.

### Edge Cases

- Canceling confirmation leaves existing history available.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the current account has viewing openings, positions, and favorites, the app MUST remove its openings and positions while retaining favorites when the viewer confirms clearing that account's history.
- **FR-002**: If another account has viewing history on the same server, the app MUST leave the other account's history intact when the viewer clears only the current account's history.
- **FR-003**: If an offline device was holding an edit from before the clear, the app MUST reject stale history that would silently re-create the deleted record when the device reconnects.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. Viewing history is empty and fixture favorites remain accessible.
- **SC-002**: In acceptance scenario 2, verify the following result. The second account's saved records still exist.
- **SC-003**: In acceptance scenario 3, verify the following result. None of the stale entries reappears without an explicit resolution.

## Assumptions

- This is the account-wide clear operation. Removing an individual item and setting server-wide retention have separate specs.

## Sources

- [ServerScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerScreens.kt), [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt), [MANAGED-V1.md](../../docs/contracts/MANAGED-V1.md)
