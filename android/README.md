# Android app

Multi-module Android project (`:app`, `:core:network`, `:core:auth`, `:core:designsystem`, `:core:i18n`,
`:core:analytics`). The API client is generated from `contracts/openapi/openapi.yaml` at build time and is not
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
