# Feature Specification: Manage Favorites

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for manage favorites.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Manage Favorites (Priority: P1)

As a viewer who wants to return to a title, I want to add a title to Favorites and remove it later without clearing its history.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a title is not yet a favorite, **When** the viewer activates its bookmark action, **Then** the app must mark the title as a favorite and list it in Favorites.
2. **Given** a favorite also has viewing history, **When** the viewer removes its bookmark, **Then** the app must remove the title from Favorites while keeping the viewing record.
3. **Given** the managed account has a favorite on another device, **When** the viewer opens Favorites after sync, **Then** the app must show the account's synced favorite on this device.

### Edge Cases

- A title can be a favorite before it has a playback position.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a title is not yet a favorite, the app MUST mark the title as a favorite and list it in Favorites when the viewer activates its bookmark action.
- **FR-002**: If a favorite also has viewing history, the app MUST remove the title from Favorites while keeping the viewing record when the viewer removes its bookmark.
- **FR-003**: If the managed account has a favorite on another device, the app MUST show the account's synced favorite on this device when the viewer opens Favorites after sync.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. One entry for the title is visible in Favorites.
- **SC-002**: In acceptance scenario 2, verify the following result. The title disappears from Favorites and its existing history remains.
- **SC-003**: In acceptance scenario 3, verify the following result. The saved title is available under the same account on both devices.

## Assumptions

- Managed favorites are account-scoped. Sync mechanics are covered separately.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt), [MANAGED-V1.md](../../docs/contracts/MANAGED-V1.md)
