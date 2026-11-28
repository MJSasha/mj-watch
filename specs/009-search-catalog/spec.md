# Feature Specification: Search for Titles

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for search for titles.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Search for Titles (Priority: P1)

As a viewer who knows a title, I want to find a film or series and return to my results after inspecting it.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a catalog with a known film and series is configured, **When** the viewer submits a matching query, **Then** the app must display matching titles that can be opened.
2. **Given** a query has no matching titles, **When** the viewer submits that query, **Then** the app must show the empty result with guidance to adjust the query.
3. **Given** the viewer opened a title from search, **When** the viewer goes Back from the title, **Then** the app must restore the query and results and return focus to the selected result on TV.

### Edge Cases

- The TV remote can move from a submitted query to the results without a touch input device.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a catalog with a known film and series is configured, the app MUST display matching titles that can be opened when the viewer submits a matching query.
- **FR-002**: If a query has no matching titles, the app MUST show the empty result with guidance to adjust the query when the viewer submits that query.
- **FR-003**: If the viewer opened a title from search, the app MUST restore the query and results and return focus to the selected result on TV when the viewer goes Back from the title.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The fixture's matching titles are selectable.
- **SC-002**: In acceptance scenario 2, verify the following result. Zero unrelated cards appear and the query can be edited.
- **SC-003**: In acceptance scenario 3, verify the following result. One Back action restores the prior search context.

## Assumptions

- This covers title discovery. Finding playable releases is a separate feature.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt), [CHANGELOG.md](../../CHANGELOG.md)
