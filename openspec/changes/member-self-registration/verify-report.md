# Verify Report: member-self-registration

Mode: hybrid. Branch: pr/msr-8-android-pending-rejected (PRs 1-8 + merge of main). Strict TDD: off.

## Verdict: PASS WITH WARNINGS (0 CRITICAL, 2 WARNING, 3 SUGGESTION)

## Completeness
All 37 tasks (1.1-8.2) are [x]. Resolved inconsistencies 1-6 honoured (gym denial precedes pending/rejected in AccessGuard; ACCOUNT_REJECTED; 409 REGISTRATION_QUEUE_FULL; 429 REGISTRATION_RATE_LIMITED; uniform 404; V1-V17 untouched, only V18/V19 added; baselines not edited).

## Test evidence
- Backend `./gradlew test`: BUILD SUCCESSFUL, 6m20s, 123 suites, 1032 tests, 0 failures, 0 errors, 0 skipped.
- Web `npm run typecheck`: clean. `npx vitest run`: 62 files, 555 tests passed.
- Android `testDebugUnitTest -Pksp.incremental=false`: BUILD SUCCESSFUL (all 384 tasks UP-TO-DATE, i.e. Gradle reused the identical-input green results of the apply run; not re-executed).

## Spec compliance (requirement -> result)
| Requirement | Result | Evidence |
|---|---|---|
| Public registration request (5 scenarios) | PASS | RegistrationEndpointsTest, RegisterMemberUseCaseTest, ProvisionUserUseCaseTest |
| Uniform refusal (3) | PASS | RegistrationEndpointsTest (same 404), RegisterMemberUseCaseTest (4 causes identical) |
| Abuse controls (4) | PASS | RegistrationLimiterTest, RegistrationRateLimitEndpointsTest, RegisterMemberUseCaseTest cap/free, body 4KB test |
| Idempotency (2) | PASS | replay 200 without password, IDEMPOTENCY_KEY_REUSED |
| Password handling (1) | PASS | log capture test, toString redaction tests |
| Crashed never active (4) | PASS | ReconcileProvisioningUseCaseTest, SelfRegistrationMigrationTest CHECKs, ProvisionUserUseCaseTest |
| Approve/reject (6) | PASS | RegistrationApprovalEndpointsTest |
| Rejected reserves username (2) | PASS | RegistrationApprovalEndpointsTest |
| Pending purge (4) | PASS | PurgeRegistrationsUseCaseTest |
| Member experience Android (5) | PASS (WARNING W1) | SessionManagerTest, RegisterViewModelTest, SessionInterceptorTest, StringParityTest |
| Admin pending queue (2) | PASS | AdminHome/UsersPage/Approve/Reject vitest |
| account-provisioning (Who creates whom, Deactivate/delete) | PASS | approval endpoints + provision tests |
| identity-access (denial, public route only anonymous, deactivated) | PASS | AccessGuardTest, RegistrationEndpointsTest, approval endpoints |
| tenant-management (flag, branding mod.) | PASS | OwnGymEndpointsTest, SelfRegistrationSection.test, SelfRegistrationMigrationTest |

## Issues
CRITICAL: none.
WARNING:
- W1: Android pending/declined screens (BlockedScreen, "Check again" wiring in AppRoot) have no UI/compose test; behaviour is covered at SessionManager/interceptor level only, so scenarios "Register then wait" / "Rejected member" screen content are verified by source inspection.
- W2: Android suite result was Gradle up-to-date reuse, not a fresh run in this verify.
SUGGESTION:
- S1: Add an HTTP-level test for "gym block wins" for a pending user (currently unit-level in AccessGuardTest only).
- S2: Add an HTTP test of a pending user calling GET /me explicitly (covered via approval test flow).
- S3: Promote delta specs to gym-saas-mvp/specs at archive (resolved inconsistency 6).
