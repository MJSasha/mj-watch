# Feature Specification: Configure TorrServer and Its Cache

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for configure torrserver and its cache.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Configure TorrServer and Its Cache (Priority: P1)

As a server owner, I want to tune playback cache and network settings within server resource limits.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the owner opens TorrServer settings, **When** the server supplies current settings and resource estimates, **Then** the app must show editable settings and distinguish recommendations from limits.
2. **Given** the owner makes a valid supported change, **When** the owner saves the settings, **Then** the app must apply verified changes and preserve settings outside the submitted edits.
3. **Given** an increase exceeds current memory or disk headroom, **When** the owner attempts to apply it, **Then** the app must reject the increase without losing the current configuration.

### Edge Cases

- A decrease can remain available under resource pressure even when a further increase is unavailable.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the owner opens TorrServer settings, the app MUST show editable settings and distinguish recommendations from limits when the server supplies current settings and resource estimates.
- **FR-002**: If the owner makes a valid supported change, the app MUST apply verified changes and preserve settings outside the submitted edits when the owner saves the settings.
- **FR-003**: If an increase exceeds current memory or disk headroom, the app MUST reject the increase without losing the current configuration when the owner attempts to apply it.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The current setting and the applicable recommendation are separately identifiable.
- **SC-002**: In acceptance scenario 2, verify the following result. The changed value survives a reload and an unrelated value stays intact.
- **SC-003**: In acceptance scenario 3, verify the following result. The prior value stays active after the rejected change.

## Assumptions

- Recommendations are estimates for the server rather than guarantees of free space. Device playback buffering is a separate local feature.

## Sources

- [TorrServerEditor.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/TorrServerEditor.kt), [ServerScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerScreens.kt), [README.md](../../server/README.md)
