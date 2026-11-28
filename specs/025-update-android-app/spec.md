# Feature Specification: Update the Android App

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for update the android app.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Update the Android App (Priority: P1)

As a phone, tablet, or TV viewer, I want to find a compatible release and choose when to install it.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a compatible verified app update exists, **When** the viewer checks for updates and starts the download, **Then** the app must show release and transfer status and offer installation after verification.
2. **Given** an update is downloaded successfully, **When** the viewer chooses to install, **Then** the app must hand installation to Android for confirmation.
3. **Given** automatic checks are enabled on a supported phone, **When** a compatible update is found on an eligible network, **Then** the app must support background download and report readiness when notifications are allowed.

### Edge Cases

- An interrupted or unverified package must never be offered for installation.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a compatible verified app update exists, the app MUST show release and transfer status and offer installation after verification when the viewer checks for updates and starts the download.
- **FR-002**: If an update is downloaded successfully, the app MUST hand installation to Android for confirmation when the viewer chooses to install.
- **FR-003**: If automatic checks are enabled on a supported phone, the app MUST support background download and report readiness when notifications are allowed when a compatible update is found on an eligible network.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. One compatible verified package is offered for the current device.
- **SC-002**: In acceptance scenario 2, verify the following result. Installation proceeds only after the user confirms it in Android.
- **SC-003**: In acceptance scenario 3, verify the following result. The phone can reach the ready state without keeping the update screen open.

## Assumptions

- The supported update channel must have an APK compatible with the installed package and signing identity.

## Sources

- [UpdateSection.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/UpdateSection.kt), [Updates.kt](../../core/src/main/java/dev/mjwatch/core/Updates.kt), [BackgroundUpdateJob.kt](../../core/src/main/java/dev/mjwatch/core/BackgroundUpdateJob.kt), [CHANGELOG.md](../../CHANGELOG.md)
