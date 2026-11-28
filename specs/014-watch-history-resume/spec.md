# Feature Specification: Watch History and Resume

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for watch history and resume.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Watch History and Resume (Priority: P1)

As a returning viewer, I want to continue the correct film or episode from its saved position.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a managed title has an unfinished saved position, **When** the viewer resumes it from Home or Library, **Then** the app must open the same content at the saved position.
2. **Given** a second device has the synced episode but lacks the original device's release link, **When** the viewer resumes the episode after sync, **Then** the app must recover it from its saved content identity when possible and retain the saved position.
3. **Given** a title is in managed history, **When** the viewer confirms removing the history entry, **Then** the app must remove the history entry without removing its separate favorite.

### Edge Cases

- If neither a usable link nor a recoverable content identity is available, the app shows a recovery message.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a managed title has an unfinished saved position, the app MUST open the same content at the saved position when the viewer resumes it from Home or Library.
- **FR-002**: If a second device has the synced episode but lacks the original device's release link, the app MUST recover it from its saved content identity when possible and retain the saved position when the viewer resumes the episode after sync.
- **FR-003**: If a title is in managed history, the app MUST remove the history entry without removing its separate favorite when the viewer confirms removing the history entry.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The same file or episode resumes from its saved position within normal seek tolerance.
- **SC-002**: In acceptance scenario 2, verify the following result. The selected episode and its saved position match the original device.
- **SC-003**: In acceptance scenario 3, verify the following result. The history entry is absent and any existing favorite remains.

## Assumptions

- Managed viewing history is supported when account history is enabled. Direct mode does not persist managed viewing history.

## Sources

- [WatchModel.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchModel.kt), [WatchApp.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt), [SERIES-RESUME.md](../../docs/testing/SERIES-RESUME.md), [MANAGED-V1.md](../../docs/contracts/MANAGED-V1.md)
