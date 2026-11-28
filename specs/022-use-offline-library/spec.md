# Feature Specification: Watch and Manage Offline Downloads

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for watch and manage offline downloads.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Watch and Manage Offline Downloads (Priority: P1)

As a phone or tablet viewer with saved files, I want to watch offline and remove files I no longer need.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a film or episode finished downloading before the network was lost, **When** the viewer opens Downloads and plays that item, **Then** the app must open the saved file without contacting the server.
2. **Given** several downloaded episodes belong to the same season, **When** the viewer opens the season in Downloads, **Then** the app must show the grouped episodes and their availability.
3. **Given** one or more completed items are selected, **When** the viewer confirms deletion, **Then** the app must remove the selected local files from the Downloads view.

### Edge Cases

- A partially downloaded item is not offered as a completed offline copy.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a film or episode finished downloading before the network was lost, the app MUST open the saved file without contacting the server when the viewer opens Downloads and plays that item.
- **FR-002**: If several downloaded episodes belong to the same season, the app MUST show the grouped episodes and their availability when the viewer opens the season in Downloads.
- **FR-003**: If one or more completed items are selected, the app MUST remove the selected local files from the Downloads view when the viewer confirms deletion.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The fixture renders a frame and advances position while offline.
- **SC-002**: In acceptance scenario 2, verify the following result. Every completed selected episode can be opened under its season.
- **SC-003**: In acceptance scenario 3, verify the following result. Selected files no longer play from Downloads and unselected files remain available.

## Assumptions

- Offline media is local to the phone or tablet. Download queueing and transfer recovery are covered separately.

## Sources

- [OfflineScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/OfflineScreen.kt), [OfflineDownloads.kt](../../core/src/main/java/dev/mjwatch/core/OfflineDownloads.kt), [README.md](../../docs/testing/offline-0.10.0/README.md), [CHANGELOG.md](../../CHANGELOG.md)
