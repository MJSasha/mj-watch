# Feature Specification: Set Appearance and Navigate

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for set appearance and navigate.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Set Appearance and Navigate (Priority: P1)

As a viewer using a phone, tablet, or TV, I want to choose an appearance and reach the main sections with my device's input.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the viewer can open appearance settings, **When** the viewer chooses light, dark, or the system preference, **Then** the app must apply the chosen appearance and retain it on reopening the app.
2. **Given** the viewer is in a scrollable phone screen with floating navigation, **When** the viewer scrolls the content and activates an action near the bottom, **Then** the app must keep the action reachable without the navigation intercepting it.
3. **Given** the TV's side navigation has focus, **When** the viewer moves into the selected section and presses Back, **Then** the app must return focus to the active navigation section.

### Edge Cases

- A nested TV editor with unsaved changes must preserve its save or discard flow.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the viewer can open appearance settings, the app MUST apply the chosen appearance and retain it on reopening the app when the viewer chooses light, dark, or the system preference.
- **FR-002**: If the viewer is in a scrollable phone screen with floating navigation, the app MUST keep the action reachable without the navigation intercepting it when the viewer scrolls the content and activates an action near the bottom.
- **FR-003**: If the TV's side navigation has focus, the app MUST return focus to the active navigation section when the viewer moves into the selected section and presses Back.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The selected appearance is shown after a restart.
- **SC-002**: In acceptance scenario 2, verify the following result. A scrolled release or settings action can be tapped without hitting the navigation instead.
- **SC-003**: In acceptance scenario 3, verify the following result. The remote can enter the section and return to the active tab without touch.

## Assumptions

- This covers common navigation and appearance choices. Individual feature screens specify their own actions and focus behavior.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [Theme.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/Theme.kt), [FAMILY-CONTROLS.md](../../docs/testing/FAMILY-CONTROLS.md), [CHANGELOG.md](../../CHANGELOG.md)
