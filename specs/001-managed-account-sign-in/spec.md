# Feature Specification: Managed Account Sign-In

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch features one at a time, starting with password sign-in for an existing managed account.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Sign In to an Existing Account (Priority: P1)

As someone who already has an MJ Watch account, I can enter my server address, username, and
password on a phone, tablet, or Android TV so I can reach my account and resume using its library.

**Why this priority**: Signing in is how an existing account holder gains access on a new device.

**Independent Test**: Begin signed out with a reachable trusted server and a valid test account.
Use manual sign-in on each supported device class, then check the library against the test account.

**Acceptance Scenarios**:

1. **Given** a valid existing account and a reachable trusted server, **When** the user submits
   the server address, username, and password, **Then** the app opens Home under that account and
   makes the account's managed library available.
2. **Given** an empty required field, **When** the user completes the other fields, **Then** the
   sign-in action remains disabled until all required fields have a value.
3. **Given** incorrect credentials, **When** the user submits the form, **Then** the app shows a
   failure, leaves the attempted account disconnected, and lets the user try again.
4. **Given** a server certificate the device does not trust, **When** the user attempts sign-in,
   **Then** the app refuses the connection. With a valid private certificate authority (CA)
   obtained from the owner, the user can verify its fingerprint and explicitly trust it for
   that server before retrying.
5. **Given** Android TV is showing connection options, **When** the user follows the manual
   sign-in path with the remote, **Then** they can reach the form, enter credentials, and
   submit without a touch input device.

---

### User Story 2 - Sign In Again to Restore Account Access (Priority: P2)

As a signed-in user whose session the server has rejected, I can see that I need to sign in
again and recover access to the same account.

**Why this priority**: A clear recovery action lets the user restore sync and distinguishes an
account issue from a server connection problem.

**Independent Test**: Sign in with a test account, have the server reject its session renewal,
and verify the recovery path using both matching and non-matching account credentials.

**Acceptance Scenarios**:

1. **Given** an active managed account whose session cannot be renewed because the server
   rejects it, **When** the app detects that rejection, **Then** it displays that sign-in is
   required and provides an action to open the sign-in flow.
2. **Given** sign-in is required, **When** the user opens the manual form, **Then** it shows the
   existing server address, fills the existing username if available, and leaves the password blank.
3. **Given** sign-in is required, **When** the user signs in to the same account on the same
   server, **Then** the app clears the sign-in notice and resumes account sync.
4. **Given** sign-in is required, **When** valid credentials identify a different account or
   server, **Then** the app rejects them for recovery and tells the user to use the same account.
5. **Given** a temporary connection failure without a session rejection, **When** the app
   cannot reach the server, **Then** it preserves the account and leaves its sign-in requirement
   unchanged.

### Edge Cases

- Repeated button presses while a sign-in request is pending leave one attempt in progress.
- An untrusted certificate or a hostname mismatch prevents sign-in.
- While playback is active, the app asks the user to stop playback before changing accounts.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: Offer manual password sign-in to an existing managed account on phones, tablets,
  and Android TV. The TV flow MUST be operable with a remote.
- **FR-002**: Require a server address, username, and password. Accept credentials only over a
  verified HTTPS connection, and disable submission while a sign-in attempt is in progress.
- **FR-003**: Allow explicit trust of a private CA after fingerprint verification for the
  selected server address and port. Continue checking the hostname and certificate on connection.
- **FR-004**: Verify the returned identity before connecting the account. On success, open Home
  and make the account's managed library available. On failure, show a user-readable error and
  allow another attempt.
- **FR-005**: Keep the password blank when the sign-in form opens and clear it after submission.
  Exclude the password from diagnostics and connection exports.
- **FR-006**: Present a sign-in-required state and recovery action when the server rejects
  session renewal. A connectivity failure alone MUST leave the existing session state intact.
- **FR-007**: Prefill the current server and any known username in recovery. Resume sync only
  after confirming the same server and account, and clear the notice after successful recovery.
- **FR-008**: Require the user to stop active playback before changing accounts.

### Key Entities *(include if feature involves data)*

- **Managed server connection**: The address of the user's server, its verified identity, and any
  explicitly trusted private CA for that address.
- **Managed account**: The existing account on a particular managed server.
- **Session**: A device's signed-in access to that account, which can require renewal or sign-in.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A valid manual sign-in opens the correct account's Home on all three device classes
  covered by the feature. The TV journey can be completed with a remote alone.
- **SC-002**: In the incorrect-password, untrusted-certificate, and mismatched-hostname scenarios,
  zero sign-in attempts connect the attempted account.
- **SC-003**: In session recovery, the existing account restores access and clears the notice
  in one successful sign-in. A different valid account cannot complete recovery.
- **SC-004**: In a test that interrupts connectivity without rejecting the session, restoring the
  connection lets the existing session resume without asking the user to sign in again.

## Assumptions

- The account already exists. This spec covers manual sign-in and the recovery prompt for that
  account. Invitations, QR pairing, password changes, sign-out, and direct connections are
  separate features.
- The test environment includes a reachable managed server, valid accounts, and a way to
  simulate temporary connectivity loss and rejected session renewal independently.
- The private-CA path assumes the user can obtain the CA and verify its fingerprint with the
  server owner through a trusted channel.

## Sources

- [Managed account contract](../../docs/contracts/MANAGED-V1.md)
- [Sign-in and recovery screen](../../design-system/src/main/java/dev/mjwatch/designsystem/ServerScreens.kt)
- [Managed account controller](../../design-system/src/main/java/dev/mjwatch/designsystem/ManagedController.kt)
- [Release 0.12.57 notes](../../CHANGELOG.md#01257)
