# Feature Specification: Pair Another Device

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for pair another device.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Pair Another Device (Priority: P1)

As a managed account holder, I want to connect another supported device without typing the account password on that device.

The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the signed-in phone and the receiving device are ready for QR setup, **When** the phone scans the receiving device's code and the user confirms the device and trust prompts, **Then** the app must connect the receiving device to the approved account.
2. **Given** the TV can reach the server and has trusted its connection settings, **When** the viewer uses the six-digit fallback and approves the displayed device from the authenticated account, **Then** the app must complete pairing with the chosen TV.
3. **Given** a setup code has expired, or the user rejects the proposal, **When** the receiver waits for approval, **Then** the app must keep the receiver signed out and allow a fresh setup attempt.

### Edge Cases

- If the QR path cannot be used, the TV can import connection settings before starting code pairing.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the signed-in phone and the receiving device are ready for QR setup, the app MUST connect the receiving device to the approved account when the phone scans the receiving device's code and the user confirms the device and trust prompts.
- **FR-002**: If the TV can reach the server and has trusted its connection settings, the app MUST complete pairing with the chosen TV when the viewer uses the six-digit fallback and approves the displayed device from the authenticated account.
- **FR-003**: If a setup code has expired, or the user rejects the proposal, the app MUST keep the receiver signed out and allow a fresh setup attempt when the receiver waits for approval.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The receiver opens the same account after approval.
- **SC-002**: In acceptance scenario 2, verify the following result. One approved TV is added to the account.
- **SC-003**: In acceptance scenario 3, verify the following result. Zero rejected or expired proposals sign a device in.

## Assumptions

- The QR flow requires supported camera access and reachability between participating devices. Connection settings alone carry no account credentials.

## Sources

- [TV-QR.md](../../docs/testing/TV-QR.md), [TV-PAIRING.md](../../docs/testing/TV-PAIRING.md), [TvQrScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/TvQrScreen.kt), [AccountScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/AccountScreens.kt)
