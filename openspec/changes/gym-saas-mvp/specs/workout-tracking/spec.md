# Workout Tracking Specification

Members record attendance and mark planned exercises as completed. No per-set weight, timers or streaks.

## ADDED Requirements

### Requirement: Log completed exercise

A MEMBER MUST be able to mark a planned exercise of their active program as completed for a scheduled date (see "Log date rules"). Dates MUST be evaluated in the gym timezone. Logging MUST be idempotent per (member, scheduled date, program exercise): repeating the request MUST NOT create a duplicate. A member MUST be able to un-check a logged exercise, removing the log, within the same loggable window.

#### Scenario: Check off today's exercise
- GIVEN M's active program has Bench Press scheduled today
- WHEN M marks it completed
- THEN one ExerciseLog exists, and a WorkoutSession exists with `scheduled_date` = today, `performed_on` = today and today's program day

#### Scenario: Repeat check-off
- WHEN M marks the same exercise again the same day
- THEN no duplicate is created and the response is success

#### Scenario: Uncheck
- WHEN M unchecks a logged exercise
- THEN the log is removed

#### Scenario: Exercise not in active program
- WHEN M logs an exercise that is not part of their active program
- THEN the request is rejected

#### Scenario: Other member's program
- WHEN M logs against another member's program exercise
- THEN the response is 403/404

### Requirement: Log date rules

Each program day maps to a fixed ISO weekday (see `training-programs`), so each calendar date has at most one scheduled program day. A workout session MUST carry two dates: `scheduled_date` (the plan date it fulfills) and `performed_on` (the date the log was made). `performed_on` MUST be set by the server from the gym-timezone clock and MUST NOT be accepted from the client. The client MAY send only `scheduled_date`, and the server MUST accept it only if it is today or yesterday (gym timezone).

On a given day the member MUST be able to log: (a) today's scheduled program day, and (b) a make-up of yesterday's scheduled program day when yesterday was a scheduled day not fully performed, logging only the exercises of that day that remain unlogged. Nothing older than yesterday MUST be loggable. Future dates MUST be rejected. An off-schedule day (no program day on that weekday) with no missed scheduled day yesterday MUST allow no logging. If the make-up day is itself a scheduled day, the member MUST be able to do both. The "today" boundary MUST follow the gym timezone, not the client or server clock.

#### Scenario: Normal logging today
- GIVEN today is a scheduled day of M's active program
- WHEN M logs an exercise of today's program day with `scheduled_date` = today
- THEN the log is stored with `scheduled_date` = `performed_on` = today

#### Scenario: Make-up of a missed yesterday
- GIVEN yesterday (Monday) was a scheduled day and M logged none of its exercises, and today is Tuesday
- WHEN M logs Monday's exercises with `scheduled_date` = yesterday
- THEN the logs are stored with `scheduled_date` = Monday and `performed_on` = Tuesday

#### Scenario: Make-up of a partially done day logs only remaining exercises
- GIVEN M logged 2 of 4 exercises of yesterday's scheduled day
- WHEN M opens the make-up
- THEN only the 2 unlogged exercises are offered, and logging an already-logged exercise is a no-op

#### Scenario: Make-up two days ago is rejected
- GIVEN a scheduled day two days ago was missed
- WHEN M logs with `scheduled_date` = 2 days ago
- THEN the request is rejected

#### Scenario: Make-up day is also a scheduled day
- GIVEN Monday and Tuesday are scheduled, M missed Monday, and today is Tuesday
- WHEN M logs Monday's exercises (`scheduled_date` = Monday) and Tuesday's exercises (`scheduled_date` = Tuesday)
- THEN both sets of logs are stored, each with its own `scheduled_date`

#### Scenario: Client-supplied performed date is ignored
- WHEN the request carries a `performed_on` value, or any date other than `scheduled_date`
- THEN the extra value is ignored and `performed_on` is set from the server clock in gym timezone

#### Scenario: Duplicate log is idempotent
- GIVEN an exercise is already logged for (M, scheduled_date, program exercise)
- WHEN M logs it again, including later as a make-up
- THEN no duplicate is created and the response is success

#### Scenario: Future date
- WHEN M logs with `scheduled_date` = tomorrow
- THEN the request is rejected

#### Scenario: Off-schedule day without missed yesterday
- GIVEN today is not a scheduled day and yesterday was not a missed scheduled day
- WHEN M tries to log any exercise
- THEN the request is rejected

#### Scenario: Timezone boundary
- GIVEN gym timezone `America/Lima` and server time 2027-03-01 03:00 UTC (22:00 on 02-28 local)
- WHEN M logs for today
- THEN `performed_on` is 2027-02-28

### Requirement: Attendance

A member MUST be able to toggle "attended" for a loggable scheduled date (today's scheduled day, or yesterday's as a make-up) independently of exercise checks. A scheduled date counts as attended if at least one exercise for it is logged (on the date or as a make-up) or "attended" was toggled for it (assumption A2). Attendance is unique per (member, program day, scheduled date).

#### Scenario: Attendance without exercises
- WHEN M toggles attended for today's scheduled day with no exercise logged
- THEN the date counts as attended

#### Scenario: Exercise implies attendance
- WHEN M logs one exercise for a scheduled date
- THEN that scheduled date counts as attended without toggling

#### Scenario: Make-up attendance
- WHEN M logs one exercise of yesterday's missed day today
- THEN yesterday's scheduled date counts as attended

### Requirement: Read-only and tenancy

Logging MUST be blocked for expired members (403 `MEMBERSHIP_EXPIRED`) and for users of inactive or expired gyms. Logs MUST carry `gym_id` and be visible to the member, their assigned trainer and the gym admin. A TRAINER MUST NOT write logs for a member.

#### Scenario: Expired member
- WHEN an expired member logs an exercise
- THEN the response is 403 `MEMBERSHIP_EXPIRED`

#### Scenario: Trainer writes log
- WHEN a TRAINER attempts to log for member M
- THEN the response is 403

#### Scenario: Trainer reads logs of assigned member
- THEN logs are returned; for a non-assigned member access is denied

### Requirement: Today's workout view

The system MUST provide "today's workout": the active program's day scheduled for today (gym timezone) with each exercise's completion state, plus, when yesterday was a scheduled day not fully performed, the make-up day with its remaining exercises. If today has no scheduled day, it MUST return a rest-day state (still including a pending make-up if any). If no active program exists, it MUST return a no-program state.

#### Scenario: Scheduled day
- THEN exercises of today's program day are returned with completed flags

#### Scenario: Rest day
- THEN a rest-day state is returned

## Assumptions

- A1: Fixed weekday per program day and a one-day make-up window are confirmed user decisions.
- A2: Attendance rule from explore Q7, applied per scheduled date.
- A3: Make-ups count toward the period of `scheduled_date` (see `progress-metrics`).
