# Android app

Multi-module Android project (`:app`, `:core:network`, `:core:auth`, `:core:designsystem`, `:core:i18n`,
`:core:analytics`, `:core:data`, `:feature:home`, `:feature:training`, `:feature:progress`, `:feature:body`, `:feature:programs`, `:feature:trainer`). The API client is generated from `contracts/openapi/openapi.yaml` at build time and is not
committed.

## Build

```bash
./gradlew testDebugUnitTest      # JVM unit tests
./gradlew assembleDebug lint
```

## Backend URL per build type

| Build type | `API_BASE_URL` | Cleartext HTTP |
|------------|----------------|----------------|
| debug | `http://10.0.2.2:8080/` (the host machine from the emulator), overridable with `-PapiBaseUrl=...` | only to `10.0.2.2` and `localhost` (debug-only network security config) |
| release | **required**: `-PapiBaseUrl=https://...` | never (`usesCleartextTraffic="false"` in the main manifest) |

A release build without an `https://` `-PapiBaseUrl` fails with a clear message:

```bash
./gradlew assembleRelease -PapiBaseUrl=https://api.example.com/
```

The check runs only when a release variant is built (`preReleaseBuild`), so `assembleDebug`, unit tests and lint do
not need the property. The URL must end with `/` (Retrofit requirement).

## Sign-in, analytics and locale configuration

Secrets and endpoints are Gradle properties (`-P...` or `~/.gradle/gradle.properties`), never committed:

| Property | Debug | Release |
|----------|-------|---------|
| `clerkPublishableKey` | empty: the app shows a configuration error screen and does not reach Clerk | **required**, must be `pk_live_...` (`pk_test_...` is for debug only), else `verifyReleaseClerkKey` fails |
| `posthogApiKey` | empty: analytics is a no-op | empty: analytics is a no-op |
| `posthogHost` | defaults to `https://us.i.posthog.com` | same |

Accounts are created by gym admins without an email. The sign-in form composes the Clerk identifier as
`{gymCode}_{username}` (trimmed, lowercased). Only members and trainers use the app; after sign-in `/me` decides the
screen (web-only role, forced password change, blocked gym or account, or the app). Analytics receives only the local
user id and the gym id, never a name or username. The app language comes from the gym language in `/me` (en, es, pt-BR).

## Member data lifetime and expired memberships

- Member screens (home, training, progress) get their view models from a store that belongs to the signed-in member
  (`MemberViewModelStores`). It survives rotation, and it is destroyed on sign-out or when another member signs in, so
  one member's data is never shown to the next. The repository keeps no cache; the expired-membership flag is kept per
  member.
- The server decides about expired memberships: a tap is never blocked by the cached flag. `/me` reports
  `membership.expired` for a member, and the app seeds the renewal banner from it when the session loads
  (`MembershipStatus.seedFrom`). A refused write (403 `MEMBERSHIP_EXPIRED`) rolls back and sets the banner too, which
  stays the fallback for a server that does not report it. Only a successful write (or a `/me` saying active) clears
  the flag; a successful read does not, because the server answers reads for expired members too.
- `/me` also reports `activeProgramId`: the training screen requests that program alongside `today`, and `today` stays
  the judge (a different program id there replaces it).
- My programs (opened from the Training tab, `:feature:programs`): the member creates, edits and deletes only programs of
  their own (source SELF); programs a trainer assigned are read-only but can be chosen as active. After choosing or
  clearing the active program the session reads `/me` again (`SessionManager.refreshProfile`) and the home, training and
  progress screens reload when they come back into view. Creating has no `Idempotency-Key`: after a network or 5xx
  failure the builder warns that the program may exist already instead of retrying silently. Editing keeps the `id`
  of every untouched exercise; a day is identified by its weekday, and moving an exercise to another day is a removal
  plus a new row.
- Trainer (`:feature:trainer`, the whole app of a TRAINER session): the members assigned to the trainer with this
  month's progress (OK percent, NO_PROGRAM, NO_PLAN; search on the phone, refresh button), and a read-only detail per
  member: progress for the week or the month, today's workout, and the programs. A trainer creates, edits and deletes
  only programs of source TRAINER, through the same builder as the member (`ProgramBuilderViewModel.start(id, BuilderTarget)`);
  the member's own programs are read-only and only the member sets the active program. Body data and photos are not shown
  to trainers yet. View models live in the same per-user store as the member's (`MemberScope`, keyed by the user id), so
  signing out or switching account destroys them and wipes the image caches.
- Enum parameters of the generated client are sent by their wire value (`WireEnumConverterFactory`): Retrofit would send
  the constant name (`MONTHLY_PROGRESS`), which the server rejects.

## Shrinking (R8)

`isMinifyEnabled` is `false` for now. `app/proguard-rules.pro` already holds keep rules for kotlinx.serialization,
Retrofit interfaces and the generated models, so enabling R8 is a one-line change; verify a release build against a
real backend before turning it on.

## Build notes

- The configuration cache is enabled (`org.gradle.configuration-cache=true`); the generator patch in
  `core/network/build.gradle.kts` is written to stay compatible with it.
- The generated `ApiClient` references `HttpLoggingInterceptor`, so `okhttp-logging` must stay on the compile
  classpath even though `NetworkModule` never uses that default builder.
- CI installs `platforms;android-37.2` and `build-tools;36.0.0` explicitly after `setup-android`.

## Bundled fonts

`:core:designsystem` bundles Barlow Condensed (SemiBold, Bold) and Lexend (variable, weight axis) under
`core/designsystem/src/main/res/font`. Both are licensed under the SIL Open Font License 1.1; the license texts live in
`core/designsystem/licenses/`. Barlow Condensed drives the display and headline roles, Lexend the title, body and label roles.
