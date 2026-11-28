# Feature Specification: Account Invitations

**Feature Branch**: `main` (documentation baseline)

**Created**: 2026-11-28

**Status**: Draft

**Input**: Document the existing MJ Watch behavior for account invitations.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Account Invitations (Priority: P1)

As a server owner inviting a new viewer, I want to give that viewer a managed account without sharing my password.

The first scenario delivers the primary user goal.

**Independent Test**: Run the first acceptance scenario from a clean starting state. Reset
the specified data or account state before running each subsequent scenario.

**Acceptance Scenarios**:

1. **Given** the owner is signed in and has entered the viewer's name, **When** the owner creates an invitation, **Then** the app must offer a shareable invitation for that viewer.
2. **Given** the recipient has a valid invitation link or copied invitation and has verified the displayed server identity, **When** the recipient imports the invitation and supplies a password that meets the requirement, **Then** the app must create access to the invited account and open the signed-in experience.
3. **Given** an invitation already expired or was used, **When** the recipient attempts to accept it, **Then** the app must show the failure and withhold access.

### Edge Cases

- The recipient can fall back to manual paste when supported clipboard import yields no valid invitation.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: If the owner is signed in and has entered the viewer's name, the app MUST offer a shareable invitation for that viewer when the owner creates an invitation.
- **FR-002**: If the recipient has a valid invitation link or copied invitation and has verified the displayed server identity, the app MUST create access to the invited account and open the signed-in experience when the recipient imports the invitation and supplies a password that meets the requirement.
- **FR-003**: If an invitation already expired or was used, the app MUST show the failure and withhold access when the recipient attempts to accept it.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: In acceptance scenario 1, verify the following result. One invitation is available for the named viewer.
- **SC-002**: In acceptance scenario 2, verify the following result. The first acceptance opens the named account.
- **SC-003**: In acceptance scenario 3, verify the following result. Zero expired or reused invitations create an additional session.

## Assumptions

- This covers invitation issuance and account activation. Existing-account sign-in and device pairing have separate specifications.

## Sources

- [INVITATION-LINKS.md](../../docs/testing/INVITATION-LINKS.md), [InvitationScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/InvitationScreen.kt), [UsersScreen.kt](../../design-system/src/main/java/dev/mjwatch/designsystem/UsersScreen.kt), [README.md](../../server/README.md)
