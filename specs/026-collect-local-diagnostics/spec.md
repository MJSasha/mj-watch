# Feature Specification: Collect Local Diagnostics

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for collect local diagnostics.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Collect Local Diagnostics (Priority: P1)

As a viewer investigating a playback or connection issue, I want to choose whether to record recent diagnostics and copy them when needed.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** local diagnostics are disabled, **When** the viewer reproduces a supported failure before enabling collection, **Then** the app must leave collection disabled and avoid recording that failure.
2. **Given** local diagnostics are enabled, **When** the viewer triggers supported events and copies the report, **Then** the app must provide the bounded recent events and app and device context.
3. **Given** an error contains a sensitive URL, filename, search term, or raw exception text, **When** the event is recorded through diagnostics, **Then** the app must exclude sensitive values from the copied report.

### Edge Cases

- Diagnostic collection is available in managed account settings and in local device settings in direct mode.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If local diagnostics are disabled, the app MUST leave collection disabled and avoid recording that failure when the viewer reproduces a supported failure before enabling collection.
- **FR-002**: If local diagnostics are enabled, the app MUST provide the bounded recent events and app and device context when the viewer triggers supported events and copies the report.
- **FR-003**: If an error contains a sensitive URL, filename, search term, or raw exception text, the app MUST exclude sensitive values from the copied report when the event is recorded through diagnostics.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. No new diagnostic event is created for the disabled run.
- **SC-002**: In acceptance scenario 2, verify the following result. At most 20 recent events appear after generating more than 20.
- **SC-003**: In acceptance scenario 3, verify the following result. The generated test secrets are absent from the report.

## Assumptions

- Diagnostics stay on the device until the viewer deliberately copies the report.

## Sources

- [AccountScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/AccountScreens.kt), [Diagnostics.kt](../../core/src/main/java/dev/mjwatch/core/Diagnostics.kt), [CHANGELOG.md](../../CHANGELOG.md)
