# Feature Specification: Send Device Diagnostics

**Feature Branch**: `main`

**Created**: 2026-11-28

**Status**: Draft

**Input**: Send phone, tablet, and TV diagnostic events to the managed server for investigation.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Share Device Diagnostics (Priority: P1)

A viewer can enable diagnostic uploads on a signed-in device to help the owner investigate
playback, connection, and other supported failures.

**Acceptance Scenarios**

1. **Given** a signed-in device with uploads disabled, **when** a supported failure occurs,
   **then** the app does not collect or send its diagnostic event.
2. **Given** a phone, tablet, or TV with uploads enabled, **when** a supported failure occurs,
   **then** the app queues the event in memory and submits a small batch to its managed server.
3. **Given** the connection fails or the viewer changes accounts, **when** diagnostics are
   pending, **then** the app continues its normal work without creating a persistent local report.

### User Story 2 - Investigate from the Server (Priority: P2)

The server owner can review recent events in Server Resources and page through the available
history.

**Acceptance Scenarios**

1. **Given** devices have submitted valid events, **when** the owner requests the journal,
   **then** the server shows paginated events with time, device, app version, and diagnostic fields.
2. **Given** a non-owner is signed in, **when** that viewer requests the journal, **then** the
   server denies the read.
3. **Given** more than 1,000 events arrive or records expire, **when** maintenance runs,
   **then** the journal retains only the newest 1,000 events received within seven days.

### Edge Cases

- Uploads are unavailable in direct mode. Existing local-only consent does not enable uploads.
- If a connection or queue is unavailable, some events may be lost. Diagnostic requests must
  exclude URLs, filenames, search terms, raw exception text, and credentials.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Require explicit opt-in for uploads from the device's active managed account.
- **FR-002**: Use a bounded in-memory queue and authenticated batches. Persist events on the server.
- **FR-003**: Accept only supported events and bounded diagnostic fields, and grant journal
  read access only to owners.
- **FR-004**: Provide a paginated device journal and enforce the count and age limits.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: No events are submitted from a signed-out or non-consenting device.
- **SC-002**: An opted-in device sends at most 20 events per request and creates no local log.
- **SC-003**: A non-owner cannot read events. The owner can distinguish phone, tablet, and TV records.
- **SC-004**: A burst above 1,000 events and a period above seven days respect both retention limits.

## Assumptions

- The device and server both support diagnostic uploads. Diagnostic history belongs to that
  server and need not survive a host move.

## Sources

- [Android diagnostics](../../core/src/main/java/dev/mjwatch/core/Diagnostics.kt)
- [Server diagnostics](../../server/internal/service/client_diagnostics.go)
- [Server resources](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerResourcesScreen.kt)
