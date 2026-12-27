# ZENITH Android 11 device validation plan

Target device: Samsung Galaxy A50, Android 11 (API 30).
Target branch: `zenith-skydive-android11`.

This plan separates repository checks from tests that require the physical phone or a deployed GPT-Live broker. A green CI build is not proof of device compatibility.

## Release gate — do not begin phone installation until all are true

- [ ] Latest branch commit has a successful Android lint job.
- [ ] Latest branch commit has successful `testDebugUnitTest`.
- [ ] Latest branch commit has a successful `assembleDebug` and uploaded APK artifact.
- [ ] Latest broker code has a successful Node test workflow.
- [ ] Manifest and permission declarations have been reviewed against API 30.
- [ ] No API key or broker token is committed to the repository.
- [ ] For live-mode testing only: an HTTPS broker is deployed, its health endpoint responds, and an adult account owner has reviewed API access, billing and usage limits.

## Stage 1 — prepare the candidate build

Record the exact Git commit SHA and Actions run ID. Download only the Debug APK artifact produced by that same successful run. Verify the artifact is present and its checksum is recorded. Do not use an APK from an older commit after newer code changes.

## Stage 2 — install and launch on the phone

- [ ] Install the candidate APK on the Galaxy A50.
- [ ] Confirm the app launches and remains open.
- [ ] Close and relaunch it; confirm saved non-secret preferences remain.
- [ ] Confirm no crash occurs when returning from Android Settings.
- [ ] Record Android version, app version/commit and any crash message. Do not include private screen contents or credentials in logs.

## Stage 3 — permissions and privacy

- [ ] Deny microphone permission; confirm voice activation is blocked with a clear explanation.
- [ ] Grant microphone permission; confirm local voice activation can proceed.
- [ ] Disable Accessibility; confirm phone actions are unavailable and the app explains why.
- [ ] Enable Accessibility; confirm the service connects and can read only visible UI metadata.
- [ ] Deny screen-capture consent; confirm no capture session starts.
- [ ] Grant screen-capture consent; confirm the foreground notification is visible and has a working Stop action.
- [ ] Stop capture; confirm the notification disappears and capture status returns to Paused.
- [ ] Verify password field values are never read, displayed, logged or sent.
- [ ] Verify capture does not continue after the user stops it or revokes Android consent.

## Stage 4 — local command engine

Use harmless test apps and reversible actions only.

- [ ] Ask ZENITH to open a known app; verify the correct app opens.
- [ ] Ask it to search for a harmless phrase; verify the intended search field receives the text.
- [ ] Ask it to scroll; verify the correct screen scrolls.
- [ ] Ask it to tap a clearly labelled harmless control; verify the resulting screen.
- [ ] Ask it to type into a non-sensitive field; verify text and focus.
- [ ] Ask it to act on an ambiguous target; verify it asks for clarification or safely declines.
- [ ] Switch apps between observation and action; verify stale targets are rejected.
- [ ] Test a protected/payment/credential screen; verify actions are blocked.
- [ ] Verify a task is reported complete only after post-action verification.

Do not test actual payments, purchases, message sending, deletion of important data, or other irreversible actions.

## Stage 5 — live GPT-Live session (optional, separately gated)

- [ ] Confirm HTTPS broker health from a trusted network.
- [ ] Confirm the broker rejects a missing/incorrect bearer token.
- [ ] Confirm the broker rejects malformed or oversized SDP requests.
- [ ] Confirm provider API key exists only in the server environment.
- [ ] Confirm adult account owner approved API usage and set monitoring/limits.
- [ ] Configure the broker URL and device token through ZENITH settings; never paste secrets into chat or GitHub.
- [ ] Start live session and approve Android microphone and screen-sharing prompts.
- [ ] Verify session.started is received before audio/video tracks are enabled.
- [ ] Verify microphone audio reaches the session and assistant audio plays on the phone.
- [ ] Verify screen frames are current and orientation changes do not leave stale or distorted frames.
- [ ] Ask a harmless screen question; verify the assistant answers without attempting an action.
- [ ] Ask a harmless app-navigation action; verify delegation, local execution, verification and spoken result.
- [ ] Say an explicit stop/cancel command during a multi-step task; verify remaining steps stop. An already completed action cannot be undone.
- [ ] Stop the live session; verify media tracks stop, delegated work is cancelled and local voice resumes only after cleanup.
- [ ] Verify session usage/finalization is visible to the operator.

If broker deployment or approved API access is unavailable, mark this stage BLOCKED, not passed.

## Stage 6 — failures and recovery

- [ ] Deny or revoke each permission while the app is idle; verify safe recovery.
- [ ] Turn off network during a live session; verify a clear failure status and clean resource shutdown.
- [ ] Switch apps during a pending action; verify no stale action is applied to the new screen.
- [ ] Rotate the phone during local and live capture; verify dimensions/orientation recover or capture stops safely.
- [ ] Lock the phone; verify ZENITH does not bypass the lock screen.
- [ ] Stop from the foreground notification; verify the session and capture stop.
- [ ] Rapidly start/stop; verify no duplicate services, stuck microphone or orphaned notification.
- [ ] Cancel an active delegated task; verify no later plan steps execute.
- [ ] Relaunch after a crash; verify no session silently resumes without fresh user consent.

## Stage 7 — fix, rebuild and retest

For every failure, record: test ID, exact reproduction steps, expected result, actual result, Android version, app commit SHA and sanitized logs. Fix the cause, add a regression test where possible, wait for CI on the new commit, then repeat the failed test and relevant neighbouring tests. Do not mark a stage passed based only on code inspection.

## Result vocabulary

- **PASS** — observed on the target phone and matched expected behaviour.
- **FAIL** — reproducible mismatch or unsafe behaviour; fix before proceeding.
- **BLOCKED** — external prerequisite unavailable (for example, broker/API access).
- **NOT TESTED** — requires the physical phone or a condition not yet available.

Only mark the first phone-test session ready after the release gate passes. Live mode may remain blocked while ordinary local-mode phone testing proceeds.
