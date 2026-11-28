# Feature Specification: Select a File or Episode

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for select a file or episode.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Select a File or Episode (Priority: P1)

As a viewer who found a release, I want to choose the exact film or episode file to play.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a selected release contains more than one playable file, **When** the viewer opens it and chooses a file, **Then** the app must prepare the selected file for playback.
2. **Given** a series has a season and episode selected in details, **When** the viewer searches releases for that episode and chooses a compatible result, **Then** the app must carry the episode choice into release playback preparation.
3. **Given** a source or file cannot be prepared, **When** the viewer attempts to play it, **Then** the app must show the failed preparation state and provide the available recovery actions.

### Edge Cases

- On TV, backing out of release selection returns focus to the selected episode where applicable.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a selected release contains more than one playable file, the app MUST prepare the selected file for playback when the viewer opens it and chooses a file.
- **FR-002**: If a series has a season and episode selected in details, the app MUST carry the episode choice into release playback preparation when the viewer searches releases for that episode and chooses a compatible result.
- **FR-003**: If a source or file cannot be prepared, the app MUST show the failed preparation state and provide the available recovery actions when the viewer attempts to play it.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The played content matches the chosen file.
- **SC-002**: In acceptance scenario 2, verify the following result. Preparation refers to the selected episode rather than another episode in the pack.
- **SC-003**: In acceptance scenario 3, verify the following result. No different file starts silently and the viewer can exit preparation.

## Assumptions

- The configured playback server must expose files for the selected release. Release ranking and player operation are separate features.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt), [ManagedEpisodes.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ManagedEpisodes.kt), [README.md](../../docs/contracts/README.md)
