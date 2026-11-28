# Feature Specification: Recover Interrupted Downloads

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for recover interrupted downloads.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Recover Interrupted Downloads (Priority: P1)

As a phone or tablet viewer whose download was interrupted, I want to continue downloading the selected content without substituting another file.

**Why this priority**: The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** a partial file exists for the selected content, **When** the app can resume after an interruption, **Then** the app must continue the transfer from the saved position when the source and response permit it.
2. **Given** managed session renewal succeeds and the server's file identifier changes, **When** the transfer is recovered against the managed source, **Then** the app must verify that the resolved content matches the saved file before continuing.
3. **Given** the resolved content differs from the partial download, **When** the app attempts recovery, **Then** the app must avoid adding mismatched bytes to the existing partial file.

### Edge Cases

- When progress stalls, the estimate can disappear until the device can calculate it again.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If a partial file exists for the selected content, the app MUST continue the transfer from the saved position when the source and response permit it when the app can resume after an interruption.
- **FR-002**: If managed session renewal succeeds and the server's file identifier changes, the app MUST verify that the resolved content matches the saved file before continuing when the transfer is recovered against the managed source.
- **FR-003**: If the resolved content differs from the partial download, the app MUST avoid adding mismatched bytes to the existing partial file when the app attempts recovery.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. The completed file matches the source without duplicated or missing bytes.
- **SC-002**: In acceptance scenario 2, verify the following result. The resumed transfer is still for the same film or episode.
- **SC-003**: In acceptance scenario 3, verify the following result. No finished item combines data from two source files.

## Assumptions

- This covers interruption and identity verification. The download queue and finished offline library have separate specs.

## Sources

- [OfflineTransfer.kt](../../core/src/main/java/dev/mjwatch/core/OfflineTransfer.kt), [OfflineDownloads.kt](../../core/src/main/java/dev/mjwatch/core/OfflineDownloads.kt), [README.md](../../docs/testing/offline-0.10.0/README.md), [CHANGELOG.md](../../CHANGELOG.md)
