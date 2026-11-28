# Feature Specification: Download Films and Episodes

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for download films and episodes.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Download Films and Episodes (Priority: P1)

As a phone or tablet viewer, I want to save a film or selected episodes so I can watch them away from the server.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a phone or tablet can access a playable release, **When** the viewer chooses a film or a selection of episodes and starts downloading, **Then** the app must queue the chosen files without opening the player.
2. **Given** a download is active and progress is measurable, **When** the viewer leaves the screen or backgrounds the app, **Then** the app must continue the supported transfer and show its progress through the available native notification.
3. **Given** an ongoing download is visible, **When** the viewer cancels it using an available download control, **Then** the app must stop the transfer and update the item's state.

### Edge Cases

- The app shows an estimated time only when it has enough transfer information. TV does not offer mobile downloads.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a phone or tablet can access a playable release, the app MUST queue the chosen files without opening the player when the viewer chooses a film or a selection of episodes and starts downloading.
- **FR-002**: If a download is active and progress is measurable, the app MUST continue the supported transfer and show its progress through the available native notification when the viewer leaves the screen or backgrounds the app.
- **FR-003**: If an ongoing download is visible, the app MUST stop the transfer and update the item's state when the viewer cancels it using an available download control.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The queue has one entry per selected file and no unselected episode is downloaded.
- **SC-002**: In acceptance scenario 2, verify the following result. The transfer advances outside the initiating screen and reports progress when notifications are allowed.
- **SC-003**: In acceptance scenario 3, verify the following result. The canceled transfer stops advancing and is not offered as a finished file.

## Assumptions

- The selected source must permit retrieval of the selected file and the device must have the necessary storage.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [OfflineScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/OfflineScreen.kt), [OfflineDownloadService.kt](../../core/src/main/java/dev/mjwatch/core/OfflineDownloadService.kt), [README.md](../../docs/testing/offline-0.10.0/README.md), [CHANGELOG.md](../../CHANGELOG.md)
