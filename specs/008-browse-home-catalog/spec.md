# Feature Specification: Browse the Home Catalog

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for browse the home catalog.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Browse the Home Catalog (Priority: P1)

As a viewer, I want to discover films and series from Home.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** catalog access is configured, **When** the viewer opens Home and chooses a catalog section, **Then** the app must show titles for the chosen section and allow a title to be opened.
2. **Given** the account has an unfinished title, **When** the viewer opens Home, **Then** the app must offer that title in Continue Watching.
3. **Given** a catalog refresh fails with cached results available, **When** the viewer returns to the catalog, **Then** the app must keep cached titles available and surface the refresh failure where reported.

### Edge Cases

- An empty catalog section has no title to open. Home layout and input follow the current device.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If catalog access is configured, the app MUST show titles for the chosen section and allow a title to be opened when the viewer opens Home and chooses a catalog section.
- **FR-002**: If the account has an unfinished title, the app MUST offer that title in Continue Watching when the viewer opens Home.
- **FR-003**: If a catalog refresh fails with cached results available, the app MUST keep cached titles available and surface the refresh failure where reported when the viewer returns to the catalog.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The chosen section and the opened title match their visible labels.
- **SC-002**: In acceptance scenario 2, verify the following result. The unfinished title can be opened from the Continue Watching shelf.
- **SC-003**: In acceptance scenario 3, verify the following result. Previously cached titles can still be opened.

## Assumptions

- A managed server or configured direct catalog supplies the title metadata.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [TvHomeShelves.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/TvHomeShelves.kt), [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt)
