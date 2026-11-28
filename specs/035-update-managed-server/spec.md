# Feature Specification: Update the Managed Server

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for update the managed server.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Update the Managed Server (Priority: P1)

As a server owner, I want to install a signed server release and recover if the new service fails health checks.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a supported signed server release is available, **When** the owner chooses it, reauthenticates, and confirms with a backup passphrase, **Then** the app must check prerequisites, create an encrypted backup, and install the selected release.
2. **Given** the new release fails startup or the post-update health check, **When** the update reaches that failure, **Then** the app must attempt rollback and report the verified outcome.
3. **Given** the supplied package cannot be verified, **When** the owner attempts the update, **Then** the app must reject the package before switching the installed release.

### Edge Cases

- The update can interrupt service briefly and its status remains available through the supported operation flow.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a supported signed server release is available, the app MUST check prerequisites, create an encrypted backup, and install the selected release when the owner chooses it, reauthenticates, and confirms with a backup passphrase.
- **FR-002**: If the new release fails startup or the post-update health check, the app MUST attempt rollback and report the verified outcome when the update reaches that failure.
- **FR-003**: If the supplied package cannot be verified, the app MUST reject the package before switching the installed release when the owner attempts the update.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The server reports the selected release after successful health verification.
- **SC-002**: In acceptance scenario 2, verify the following result. The previous release is reported only after its health is checked.
- **SC-003**: In acceptance scenario 3, verify the following result. The existing active release remains selected.

## Assumptions

- This covers server software updates. Android APK updates and host migration are separate features.

## Sources

- [ServerUpdateScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerUpdateScreen.kt), [ServerUpdate.kt](../../core/src/main/java/dev/mjwatch/core/ServerUpdate.kt), [README.md](../../server/README.md), [SERVER-UPDATE-FLOW.md](../../docs/testing/SERVER-UPDATE-FLOW.md)
