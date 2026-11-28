# Feature Specification: Back Up Server Data and Set Retention

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for back up server data and set retention.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Back Up Server Data and Set Retention (Priority: P1)

As a server owner, I want to create encrypted backups and control how the server retains history and scheduled copies.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the owner has an eligible archive passphrase, **When** the owner creates a backup, **Then** the app must store an encrypted archive and list it with its available details.
2. **Given** an encrypted backup exists, **When** the owner reauthenticates and chooses to save it, **Then** the app must download the selected encrypted archive.
3. **Given** the owner enters valid history and schedule settings, **When** the owner saves the settings, **Then** the app must apply retention and backup scheduling with the selected UTC time and copy count.

### Edge Cases

- A blank replacement passphrase leaves the existing schedule passphrase in place.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the owner has an eligible archive passphrase, the app MUST store an encrypted archive and list it with its available details when the owner creates a backup.
- **FR-002**: If an encrypted backup exists, the app MUST download the selected encrypted archive when the owner reauthenticates and chooses to save it.
- **FR-003**: If the owner enters valid history and schedule settings, the app MUST apply retention and backup scheduling with the selected UTC time and copy count when the owner saves the settings.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. One newly created archive appears and is readable only with its passphrase.
- **SC-002**: In acceptance scenario 2, verify the following result. The selected archive reaches the chosen location with valid owner credentials.
- **SC-003**: In acceptance scenario 3, verify the following result. Reopening the page shows the saved settings.

## Assumptions

- The archive passphrase is kept separately. Restoring from an archive is covered by server maintenance.

## Sources

- [ServerScreens.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerScreens.kt), [README.md](../../server/README.md), [backup.go](../../server/internal/service/backup.go)
