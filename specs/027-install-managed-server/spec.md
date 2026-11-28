# Feature Specification: Install a Managed Server

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for install a managed server.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Install a Managed Server (Priority: P1)

As a server owner setting up MJ Watch, I want to install and connect to a managed server from the app.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a compatible authorized host and verified host fingerprint are available, **When** the owner verifies the host and starts installation, **Then** the app must show installation stages and establish the managed owner connection after a successful install.
2. **Given** an installation job has started, **When** the owner leaves and reopens the installation screen, **Then** the app must recover and show the job's actual state.
3. **Given** the host fails prerequisites or has conflicting services, **When** the owner attempts installation, **Then** the app must show the blocking condition and avoid replacing a conflicting installation.

### Edge Cases

- A changed SSH host key requires a fresh explicit trust decision.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a compatible authorized host and verified host fingerprint are available, the app MUST show installation stages and establish the managed owner connection after a successful install when the owner verifies the host and starts installation.
- **FR-002**: If an installation job has started, the app MUST recover and show the job's actual state when the owner leaves and reopens the installation screen.
- **FR-003**: If the host fails prerequisites or has conflicting services, the app MUST show the blocking condition and avoid replacing a conflicting installation when the owner attempts installation.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The app reports completion only after the installed server can be reached.
- **SC-002**: In acceptance scenario 2, verify the following result. Reopening shows the existing operation instead of starting a duplicate.
- **SC-003**: In acceptance scenario 3, verify the following result. The owner can identify the cause and existing service data remains available.

## Assumptions

- Installation requires an authorized host with supported resources and a verified server supply.

## Sources

- [InstallationScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/InstallationScreen.kt), [HostPanel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/HostPanel.kt), [README.md](../../server/README.md), [SERVER-MANAGEMENT-V1.md](../../docs/testing/SERVER-MANAGEMENT-V1.md)
