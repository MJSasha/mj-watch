# Feature Specification: View Film and Series Details

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for view film and series details.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - View Film and Series Details (Priority: P1)

As a viewer comparing titles, I want to see information, cast, and season or episode choices before deciding what to watch.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** metadata for a film contains a synopsis and cast, **When** the viewer opens the film, **Then** the app must show the title information and the available cast.
2. **Given** a series has more than one season, **When** the viewer selects a season on the detail page, **Then** the app must show episodes for that season, with available titles and viewing indicators.
3. **Given** a cast member has filmography data, **When** the viewer opens that person and selects one of their credits, **Then** the app must show the filmography and open the selected credit's title.

### Edge Cases

- Missing optional artwork or cast metadata must leave the main detail view usable.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If metadata for a film contains a synopsis and cast, the app MUST show the title information and the available cast when the viewer opens the film.
- **FR-002**: If a series has more than one season, the app MUST show episodes for that season, with available titles and viewing indicators when the viewer selects a season on the detail page.
- **FR-003**: If a cast member has filmography data, the app MUST show the filmography and open the selected credit's title when the viewer opens that person and selects one of their credits.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The expected synopsis and a known cast member are visible.
- **SC-002**: In acceptance scenario 2, verify the following result. Only episodes from the selected season are listed.
- **SC-003**: In acceptance scenario 3, verify the following result. The opened title matches the selected credit.

## Assumptions

- This covers detail navigation and available metadata. Choosing release files and starting playback have separate specs.

## Sources

- [TitleDetails.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/TitleDetails.kt), [TitleCast.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/TitleCast.kt), [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [CHANGELOG.md](../../CHANGELOG.md)
