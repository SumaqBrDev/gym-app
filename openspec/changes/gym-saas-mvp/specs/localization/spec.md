# Localization Specification

Languages `es`, `en`, `pt-BR` across web panels and Android. Language is set per gym.

## ADDED Requirements

### Requirement: Supported languages

All user-facing strings on web and Android MUST be available in `es`, `en` and `pt-BR`. A gym MUST have exactly one language from this set. Unsupported values MUST be rejected.

#### Scenario: Valid language
- WHEN a SUPERADMIN creates a gym with `pt-BR`
- THEN it is accepted

#### Scenario: Unsupported language
- WHEN a gym is saved with `fr`
- THEN the request is rejected

### Requirement: Gym language applies to its users

After login, clients MUST use the gym's language for all UI text of that gym's users (assumption A1). The login screen, shown before the gym is known, MUST use the device or browser language if supported, otherwise `es` (assumption A2). SUPERADMIN panel language follows the browser, else `es`.

#### Scenario: Login in gym language
- GIVEN gym language `pt-BR` and a device in `en`
- WHEN a member logs in
- THEN the UI switches to `pt-BR`

#### Scenario: Language change
- WHEN a GYM_ADMIN changes the gym language to `en`
- THEN users see `en` on their next app load

#### Scenario: Unsupported device language
- GIVEN a device in `fr` at the login screen
- THEN the login screen is shown in `es`

### Requirement: Translated server content

Global exercises MUST be returned in the gym language (see `exercise-catalog`). API error responses MUST use stable machine codes; clients MUST translate them. Server MUST NOT return user-facing prose that clients cannot translate.

#### Scenario: Error code
- WHEN the API rejects with `MEMBERSHIP_EXPIRED`
- THEN the client shows the translated message in the gym language

#### Scenario: Custom exercise
- GIVEN a custom exercise authored in `es` in a `pt-BR` gym
- THEN it is displayed unchanged (single-language, assumption A3)

### Requirement: Locale formatting

Dates, times and numbers MUST be formatted per the gym language and displayed in the gym timezone. Percentages and weights MUST use the locale's decimal separator.

#### Scenario: Decimal separator
- GIVEN weight 82.5 kg
- THEN `es` and `pt-BR` show `82,5` and `en` shows `82.5`

#### Scenario: Photo timestamp
- GIVEN a photo taken at 2027-03-01T03:00Z in `America/Lima`
- THEN the displayed time is 22:00 on 2027-02-28

### Requirement: Translation completeness

Releases MUST NOT ship with a missing key in any of the three languages. Missing keys MUST fall back to `en` rather than showing raw keys.

#### Scenario: Missing key
- GIVEN a key missing in `pt-BR`
- THEN `en` text is shown and the gap is detectable by a completeness check

## Assumptions

- A1: Gym language applies to all its users; per-user language selection is out of scope.
- A2: Pre-login language follows device/browser, default `es`.
- A3: Custom exercise content is not auto-translated.
- A4: Email/push content is not applicable (notifications out of scope).
