# Feature Specification: Synchronize Account Library

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for synchronize account library.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Synchronize Account Library (Priority: P1)

As a viewer on multiple devices, I want to keep managed progress and favorites in step while preserving legitimate offline changes.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** two devices use the same managed account, **When** the viewer updates progress or favorites on one device and both synchronize, **Then** the app must make the updated account data available on the other device.
2. **Given** a supported library change was made while the server was unavailable, **When** the device reconnects and synchronizes the same account, **Then** the app must submit the queued change and clear its pending state once accepted.
3. **Given** history was deleted after another device went offline, **When** the stale device reconnects with an older pending change, **Then** the app must preserve deletion and surface any conflict requiring a decision.

### Edge Cases

- Legacy local history is only imported through the explicit account action.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If two devices use the same managed account, the app MUST make the updated account data available on the other device when the viewer updates progress or favorites on one device and both synchronize.
- **FR-002**: If a supported library change was made while the server was unavailable, the app MUST submit the queued change and clear its pending state once accepted when the device reconnects and synchronizes the same account.
- **FR-003**: If history was deleted after another device went offline, the app MUST preserve deletion and surface any conflict requiring a decision when the stale device reconnects with an older pending change.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The same record and value appear on both devices.
- **SC-002**: In acceptance scenario 2, verify the following result. One final change is applied, including when delivery is retried.
- **SC-003**: In acceptance scenario 3, verify the following result. The old record stays deleted unless the user deliberately restores it.

## Assumptions

- Sync requires a managed account and a reachable server. Its data stays separate from other accounts on the device.

## Sources

- [AccountScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/AccountScreens.kt), [ManagedController.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ManagedController.kt), [MANAGED-V1.md](../../docs/contracts/MANAGED-V1.md)
