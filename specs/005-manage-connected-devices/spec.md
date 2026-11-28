# Feature Specification: Manage Connected Devices

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for manage connected devices.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Manage Connected Devices (Priority: P1)

As a managed account holder, I want to recognize or disconnect devices that can use my account.

The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** an account has several paired devices, **When** the viewer opens the device list, **Then** the app must show the devices associated with that account.
2. **Given** an eligible device is listed, **When** the viewer renames the device and confirms, **Then** the app must show the updated name for that device.
3. **Given** a second device is connected to the account, **When** the viewer confirms its disconnection, **Then** the app must revoke that device's access without revoking the other devices.

### Edge Cases

- Two devices with the same display name still represent separate devices.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If an account has several paired devices, the app MUST show the devices associated with that account when the viewer opens the device list.
- **FR-002**: If an eligible device is listed, the app MUST show the updated name for that device when the viewer renames the device and confirms.
- **FR-003**: If a second device is connected to the account, the app MUST revoke that device's access without revoking the other devices when the viewer confirms its disconnection.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The list contains the devices registered under the test account.
- **SC-002**: In acceptance scenario 2, verify the following result. The selected device has the new name and its siblings retain their names.
- **SC-003**: In acceptance scenario 3, verify the following result. The selected device loses access and another device stays connected.

## Assumptions

- Administrator-level management of other people's devices belongs to server user administration.

## Sources

- [AccountScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/AccountScreens.kt), [DeviceRow.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/DeviceRow.kt), [README.md](../../server/README.md)
