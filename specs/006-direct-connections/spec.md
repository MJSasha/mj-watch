# Feature Specification: Configure Direct Connections

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for configure direct connections.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Configure Direct Connections (Priority: P1)

As a viewer using external services directly, I want to configure release search and playback without a managed MJ Watch account.

The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** direct mode is selected, **When** the viewer enters and saves a supported release search provider and playback server, **Then** the app must use those connections for direct search and playback.
2. **Given** a provider address is invalid or unavailable, **When** the viewer checks that connection, **Then** the app must show the connection failure for the selected service.
3. **Given** saved direct connection settings are open for editing, **When** the viewer backs out and discards changes, **Then** the app must retain the previously saved settings.

### Edge Cases

- Direct mode does not use managed account history or managed sync.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If direct mode is selected, the app MUST use those connections for direct search and playback when the viewer enters and saves a supported release search provider and playback server.
- **FR-002**: If a provider address is invalid or unavailable, the app MUST show the connection failure for the selected service when the viewer checks that connection.
- **FR-003**: If saved direct connection settings are open for editing, the app MUST retain the previously saved settings when the viewer backs out and discards changes.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. A known title can reach release search and its file can be opened through the configured server.
- **SC-002**: In acceptance scenario 2, verify the following result. The failed service is identifiable and no successful check is shown for it.
- **SC-003**: In acceptance scenario 3, verify the following result. Reopening the screen shows the prior values.

## Assumptions

- The test setup provides authorized release search and playback endpoints. Direct catalog credentials are covered by catalog setup.

## Sources

- [SettingsComponents.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/SettingsComponents.kt), [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [README.md](../../docs/contracts/README.md)
