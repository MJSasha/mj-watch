# Feature Specification: Configure Catalog Access

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for configure catalog access.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Configure Catalog Access (Priority: P1)

As a viewer or managed server owner, I want to connect the catalog to obtain metadata and artwork.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a viewer uses direct connections, **When** the viewer configures and checks their supported catalog credentials, **Then** the app must use the configured catalog for available titles and artwork.
2. **Given** a managed owner has a valid replacement catalog credential, **When** the owner validates and saves it, **Then** the app must use it on the server for managed catalog requests without returning the credential.
3. **Given** a managed owner enters an invalid replacement credential, **When** the owner checks or saves it, **Then** the app must report the validation failure and retain the working saved credential.

### Edge Cases

- Non-owner managed clients can check the catalog connection and must not receive server credentials.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a viewer uses direct connections, the app MUST use the configured catalog for available titles and artwork when the viewer configures and checks their supported catalog credentials.
- **FR-002**: If a managed owner has a valid replacement catalog credential, the app MUST use it on the server for managed catalog requests without returning the credential when the owner validates and saves it.
- **FR-003**: If a managed owner enters an invalid replacement credential, the app MUST report the validation failure and retain the working saved credential when the owner checks or saves it.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. A known catalog entry can be loaded after valid credentials are saved.
- **SC-002**: In acceptance scenario 2, verify the following result. Managed clients can refresh metadata without entering the key on each device.
- **SC-003**: In acceptance scenario 3, verify the following result. The rejected candidate does not prevent the existing configuration from continuing to serve titles.

## Assumptions

- Credential ownership depends on connection mode. Catalog browsing and search have their own specs.

## Sources

- [SettingsComponents.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/SettingsComponents.kt), [ServerScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerScreens.kt), [README.md](../../server/README.md)
