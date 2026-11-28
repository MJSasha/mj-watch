# MJ Watch Constitution

## Core Principles

### I. Verify Each Affected Device Experience

Changes MUST preserve supported phone, tablet, and Android TV workflows. Verify shared features
on each affected device class using its normal input. On phones and tablets, check that navigation,
system insets, and the keyboard leave actions reachable. On TV, verify visible focus, selection,
and Back using real D-pad events. Dialogs and navigation MUST restore focus to the initiating or
nearest valid control. Loading, pagination, and late window callbacks MUST preserve a newer
user selection. Destructive actions MUST require deliberate confirmation.

### II. Preserve Contracts and User Data

API, integration, and storage changes MUST preserve supported clients and existing data or
provide a versioned transition with a verified migration. Scope managed history, favorites,
sessions, and pending mutations to the authenticated server and account. Retries MUST be
idempotent where they can repeat writes. Stale work MUST honor deletion and sync epochs.
Resume and sync MUST use stable content identity across devices and preserve the latest valid
position, including a rewind. Verify updates, restore, and host moves against existing data.
Managed host moves MUST verify the destination identity before reusing session credentials
and preserve local downloads. Restore MUST invalidate sessions as specified by the backup contract.

### III. Keep Credentials and Trust Scoped

Credentials MUST stay out of source, APKs, release bundles, logs, and test evidence. Diagnostics
MUST exclude sensitive values at collection, including raw URLs, filenames, search terms, and
exception messages. Managed requests MUST use authenticated
HTTPS with certificate and hostname verification, and private CA trust MUST be scoped to the
confirmed origin. Pairing MUST require explicit approval and enforce expiry before issuing a
session. The server MUST enforce account ownership and admin permissions. Routine in-app
administration MUST use the authenticated HTTPS API. SSH remains available for bootstrap
and documented maintenance or recovery. Privileged maintenance MUST follow the server contract
for reauthentication, signed packages, encrypted backups, and recovery on failure.

### IV. Match Verification to the Change

Verify changes through the affected user flow or service entry point. Add or update a regression
check when a defect can be reproduced in automated coverage. Use synthetic or openly licensed data
and authorized services. UI interaction regressions MUST exercise native input and wait for the
relevant screen or window state. For visual changes, record the rendered result on each affected
device class. Record the tested revision or artifact, environment, checks, and gaps. Identify
fixture, emulator, physical-device, and live-service evidence by what was actually exercised.

### V. Keep Development Work Reproducible

Contributors MUST keep builds and emulator runs focused. Run memory-heavy builds and emulators
serially unless wider coverage is needed to verify the change. Before finishing, remove temporary
files and stop processes created for the task when they are no longer needed. Verify that older
development artifacts are reproducible or disposable before deleting them. Preserve source changes,
release artifacts, credentials, device data, and evidence still in use.

### VI. Keep Playback and Downloads Recoverable

Preserve local and remote playback routes when changing shared controls, and verify account and
device ownership for managed playback commands. Persist progress across Back, episode changes,
and interruptions. Failed playback or transfer MUST expose the relevant state and recoverable
action. Distinguish a rejected session from a transient network failure and offer sign-in to
the same account when required. Automatic retries MUST be bounded and cancellable. On supported
devices, completed downloads MUST play without a server connection and remain available after
an in-place app update or a managed host move. Background transfers MUST report actual progress
and expose cancellation through their supported native controls.

## Technical Constraints

- Android phone and tablet and Android TV have separate app targets. Changes to shared code MUST
  account for every affected consumer. Validate remote playback through both the app and Android
  system media controls when the transport or session changes.
- Managed server releases, HTTPS API, and data schema versions are independent of the Android APK.
  Document compatibility and minimum versions for new capabilities. Preserve direct mode when
  changing managed providers. Verify provider-specific behavior, including pagination, timeouts,
  and rate limits, when those parts of the contract change.
- Keep managed TorrServer and server-hosted provider admin listeners on loopback. Authenticate
  TorrServer and gate provider administration through the managed HTTPS service. Verify pinned
  upstream artifacts against recorded hashes before packaging. Keep control calls and recovery
  bounded while allowing healthy media streams and downloads to continue.

## Verification and Review

- Use the applicable Android CI unit, lint, build, and runtime checks. For phone-to-TV routing or
  multi-device ownership changes, verify with the dedicated multi-device flow when contention
  between senders or receivers matters. Record the result whenever that workflow is needed.
- Use the applicable service and packaging checks in `server/check.sh`. For installation, update,
  restore, and migration changes, verify success and failure recovery with a fixture or an
  authorized environment. Include existing state and verify that a failed operation leaves a
  recoverable installation.
- Publish stable releases through CI from a push to the primary branch after server, build,
  runtime, and release preparation checks pass. Manual verification runs MUST be read-only.
  Verify the intended package, version, signing identity, and artifact hashes for both APKs.
  Changes to the update path MUST exercise an in-place upgrade from a supported signed release
  and verify preservation of app data. Android installation requires user confirmation.
- Before merge, reviewers MUST check the proposed change and its verification evidence against
  applicable principles. Any exception MUST record its scope, rationale, and follow-up.

## Governance

This constitution governs project specifications, implementation plans, and reviews.
`AGENTS.md` supplies repository working instructions. An amendment MUST document the proposed
change, its rationale, and any transition needed for active work. It requires maintainer approval
before merging. Update the amendment date and increment the version using semantic versioning.
Use MAJOR for incompatible changes to governance or existing principles, MINOR for new principles
or materially expanded guidance, and PATCH for clarifications that preserve meaning.

**Version**: 1.1.0 | **Ratified**: 2026-11-28 | **Last Amended**: 2026-11-28
