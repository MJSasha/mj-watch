# Feature Specification: Confirm Exit and Return to the App

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for confirm exit and return to the app.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Confirm Exit and Return to the App (Priority: P1)

As a viewer leaving MJ Watch, I want to exit deliberately without confusing app exit with sign-out.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the viewer is in an eligible app screen, **When** the viewer chooses the exit action or presses Back on Home, **Then** the app must open an exit confirmation.
2. **Given** the exit confirmation is displayed, **When** the viewer cancels or dismisses it, **Then** the app must return to the current app context.
3. **Given** a managed account is signed in, **When** the viewer confirms exiting and later reopens MJ Watch, **Then** the app must leave the existing sign-in available subject to normal session validity.

### Edge Cases

- Back from a nested screen first follows that screen's navigation and editor rules.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the viewer is in an eligible app screen, the app MUST open an exit confirmation when the viewer chooses the exit action or presses Back on Home.
- **FR-002**: If the exit confirmation is displayed, the app MUST return to the current app context when the viewer cancels or dismisses it.
- **FR-003**: If a managed account is signed in, the app MUST leave the existing sign-in available subject to normal session validity when the viewer confirms exiting and later reopens MJ Watch.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. One confirmation appears before exit.
- **SC-002**: In acceptance scenario 2, verify the following result. The current screen remains available.
- **SC-003**: In acceptance scenario 3, verify the following result. Reopening after a normal exit does not by itself require sign-in.

## Assumptions

- This covers an intentional app exit. Signing out, stopping playback, and background downloads have their own specifications.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [AppLifecycleUi.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/AppLifecycleUi.kt), [CHANGELOG.md](../../CHANGELOG.md)
