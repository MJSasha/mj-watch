# Feature Specification: Continue Through a Series

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for continue through a series.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Continue Through a Series (Priority: P1)

As a series viewer, I want to choose the next episode and use available opening or ending skip controls.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the current season has a next episode available, **When** the viewer selects Next Episode, **Then** the app must open the next episode and update the player context.
2. **Given** the current episode has valid skip markers and the viewer enabled their use, **When** playback reaches a marked segment and the viewer invokes the displayed skip action, **Then** the app must skip to the matched segment end.
3. **Given** the next episode is loading on TV, **When** the viewer presses Back before playback starts, **Then** the app must respond to Back and leave the appropriate playback layer.

### Edge Cases

- An episode with no valid markers has no marker-based skip action for that missing segment.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the current season has a next episode available, the app MUST open the next episode and update the player context when the viewer selects Next Episode.
- **FR-002**: If the current episode has valid skip markers and the viewer enabled their use, the app MUST skip to the matched segment end when playback reaches a marked segment and the viewer invokes the displayed skip action.
- **FR-003**: If the next episode is loading on TV, the app MUST respond to Back and leave the appropriate playback layer when the viewer presses Back before playback starts.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. Exactly the next episode starts.
- **SC-002**: In acceptance scenario 2, verify the following result. The position advances to the marker's intended end within normal seek tolerance.
- **SC-003**: In acceptance scenario 3, verify the following result. The player does not trap the remote until the episode loads.

## Assumptions

- Skip markers depend on available metadata and playback preferences. Basic transport is documented separately.

## Sources

- [PlaybackEpisode.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackEpisode.kt), [PlaybackActivity.kt](../../playback/src/main/java/dev/mjwatch/playback/PlaybackActivity.kt), [SkipDb.kt](../../core/src/main/java/dev/mjwatch/core/SkipDb.kt), [CHANGELOG.md](../../CHANGELOG.md)
