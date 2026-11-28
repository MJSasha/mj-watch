# Feature Specification: Import and Export Connection Settings

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for import and export connection settings.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Import and Export Connection Settings (Priority: P1)

As a viewer configuring a second device, I want to copy connection settings without sharing passwords or keys.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the device offers a file picker and the connection settings are valid, **When** the viewer exports the configuration, **Then** the app must save a portable configuration with secret and account fields excluded.
2. **Given** a compatible configuration file exists, **When** the viewer selects it for import, **Then** the app must preview the connection settings and wait for confirmation before filling the form.
3. **Given** a file is invalid or the device has no file picker, **When** the viewer tries to import, **Then** the app must show the failure and leave the current configuration available.

### Edge Cases

- Credentials omitted by export must be entered again after import.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the device offers a file picker and the connection settings are valid, the app MUST save a portable configuration with secret and account fields excluded when the viewer exports the configuration.
- **FR-002**: If a compatible configuration file exists, the app MUST preview the connection settings and wait for confirmation before filling the form when the viewer selects it for import.
- **FR-003**: If a file is invalid or the device has no file picker, the app MUST show the failure and leave the current configuration available when the viewer tries to import.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The file contains connection settings and none of the fixture's passwords, tokens, or account secrets.
- **SC-002**: In acceptance scenario 2, verify the following result. No settings take effect and no connection check occurs merely from opening the preview.
- **SC-003**: In acceptance scenario 3, verify the following result. The existing connection remains set after the failure.

## Assumptions

- This covers general connection settings. The public TV connection packet is covered by device pairing.

## Sources

- [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [MANAGED-V1.md](../../docs/contracts/MANAGED-V1.md)
