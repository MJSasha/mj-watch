# Feature Specification: Find and Filter Releases

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for find and filter releases.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Find and Filter Releases (Priority: P1)

As a viewer with a selected title, I want to find a relevant playable release from configured search sources.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the fixture contains the requested movie, similarly named movies, and a collection, **When** the viewer opens available releases for that movie, **Then** the app must rank the relevant title and year first and separate collections where applicable.
2. **Given** the release result has selectable filters and more results available, **When** the viewer adjusts a filter and scrolls, **Then** the app must show releases matching the filter and load more when available without losing the selection.
3. **Given** one configured source fails while another returns results, **When** the viewer searches for releases, **Then** the app must retain the available releases and offer retry for the unavailable source where supported.

### Edge Cases

- On TV the filter dialog receives focus and returns it to the filter action on dismissal.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the fixture contains the requested movie, similarly named movies, and a collection, the app MUST rank the relevant title and year first and separate collections where applicable when the viewer opens available releases for that movie.
- **FR-002**: If the release result has selectable filters and more results available, the app MUST show releases matching the filter and load more when available without losing the selection when the viewer adjusts a filter and scrolls.
- **FR-003**: If one configured source fails while another returns results, the app MUST retain the available releases and offer retry for the unavailable source where supported when the viewer searches for releases.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The exact-title-and-year release precedes unrelated results.
- **SC-002**: In acceptance scenario 2, verify the following result. The active filter remains selected after an additional page becomes visible.
- **SC-003**: In acceptance scenario 3, verify the following result. The successful results are visible while the failed source is identifiable.

## Assumptions

- Provider access and capabilities vary. A source that reports categories may allow tighter filtering than a source without them.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt), [MovieReleases.kt](../../core/src/main/java/dev/mjwatch/core/MovieReleases.kt), [CHANGELOG.md](../../CHANGELOG.md)
