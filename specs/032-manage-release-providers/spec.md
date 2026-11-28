# Feature Specification: Manage Managed Release Search Providers

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for manage managed release search providers.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Manage Managed Release Search Providers (Priority: P1)

As a server owner, I want to configure and choose a release search provider for managed viewers.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a compatible server offers managed JacRed and Prowlarr settings, **When** the owner installs or configures a supported provider and checks its state, **Then** the app must show installation or connection status and the supported administration controls.
2. **Given** two managed providers are ready, **When** the owner activates one provider, **Then** the app must use the chosen provider for managed searches.
3. **Given** a provider is unavailable or installation fails, **When** the owner opens its management screen, **Then** the app must show the failure and leave the available management or recovery action usable.

### Edge Cases

- Internal JacRed includes collection status and supported jobs. Prowlarr requires a configured search-capable indexer.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a compatible server offers managed JacRed and Prowlarr settings, the app MUST show installation or connection status and the supported administration controls when the owner installs or configures a supported provider and checks its state.
- **FR-002**: If two managed providers are ready, the app MUST use the chosen provider for managed searches when the owner activates one provider.
- **FR-003**: If a provider is unavailable or installation fails, the app MUST show the failure and leave the available management or recovery action usable when the owner opens its management screen.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The selected provider reaches a ready state before activation.
- **SC-002**: In acceptance scenario 2, verify the following result. A managed test search reaches the selected provider.
- **SC-003**: In acceptance scenario 3, verify the following result. The failed provider is identifiable and is not falsely shown as ready.

## Assumptions

- The server controls managed provider choice. Direct connection settings do not follow these settings.

## Sources

- [ServerScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerScreens.kt), [JacredAdminScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/JacredAdminScreen.kt), [JacredJobsPanel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/JacredJobsPanel.kt), [README.md](../../server/README.md)
