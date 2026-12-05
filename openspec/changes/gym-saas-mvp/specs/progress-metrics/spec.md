# Progress Metrics Specification

Executed-vs-planned percentage for the member's ACTIVE program over the current week and calendar month in the gym timezone.

## ADDED Requirements

### Requirement: Periods

The system MUST compute two periods in the gym's timezone: the current week (Monday 00:00 to Sunday 23:59:59) and the current calendar month (day 1 to last day). Period boundaries MUST NOT depend on server or client timezone.

#### Scenario: Week boundaries
- GIVEN gym timezone `America/Sao_Paulo` and local date Wednesday 2027-03-10
- THEN the week is 2027-03-08 (Mon) to 2027-03-14 (Sun)

#### Scenario: Month boundaries
- GIVEN local date 2027-02-15
- THEN the month is 2027-02-01 to 2027-02-28

#### Scenario: Late-night UTC mismatch
- GIVEN server UTC is Monday 02:00 and gym local time is Sunday 23:00
- THEN the current week is still the week ending that Sunday

### Requirement: Planned count

`planned` MUST equal the sum, over every date in the period (full period, including future dates), of the number of exercises scheduled on that date's weekday by the active program (see `training-programs` weekly schedule; each program day has a fixed ISO weekday, confirmed). Only the ACTIVE program MUST be used.

#### Scenario: Weekly plan
- GIVEN active program with Mon: 4 exercises, Wed: 5, Fri: 4
- THEN `planned` for any full week = 13

#### Scenario: Month with 5 Mondays
- GIVEN Monday has 4 exercises and the month has 5 Mondays
- THEN Monday contributes 20 to the month's `planned`

### Requirement: Executed count

`executed` MUST equal the number of distinct ExerciseLog rows whose session `scheduled_date` falls in the period and whose program exercise belongs to the active program. Attribution MUST use `scheduled_date`, never `performed_on`, so a make-up counts toward the period of the day it fulfills. Logs of non-active programs MUST NOT count. Duplicate logs for the same (scheduled date, program exercise) MUST count once.

#### Scenario: Count only active program
- GIVEN M logged 6 exercises on program P1 and 3 on P2 (active) this week
- THEN `executed` = 3

#### Scenario: Idempotent
- WHEN the same exercise is checked twice the same day
- THEN it counts once

#### Scenario: Make-up across a week boundary
- GIVEN Sunday 2027-03-07 was a scheduled day with 4 exercises and M logged none, and on Monday 2027-03-08 M logs them as a make-up
- THEN the 4 exercises count toward the week 2027-03-01..2027-03-07 (not the week starting 03-08), and Sunday counts as attended

#### Scenario: Make-up across a month boundary
- GIVEN Sunday 2027-01-31 was a scheduled day that M missed, and on 2027-02-01 M logs its exercises as a make-up
- THEN they count toward January's `executed` and not February's

#### Scenario: Make-up and today's scheduled day on the same day
- GIVEN M logs yesterday's make-up and today's scheduled exercises on the same day
- THEN yesterday's logs count toward yesterday's period and today's toward today's period

### Requirement: Percentage and cap

`pct = min(100, round(executed / planned x 100))` when planned > 0. The result MUST NOT exceed 100. Rounding MUST be to the nearest integer (half up).

#### Scenario: Normal
- GIVEN planned = 13 and executed = 9
- THEN pct = 69

#### Scenario: Over-execution cap
- GIVEN planned = 10 and executed = 12
- THEN pct = 100 and executed is reported as 12

#### Scenario: Zero executed
- GIVEN planned = 10 and executed = 0
- THEN pct = 0

### Requirement: No-program and zero-plan states

If the member has no active program, the system MUST return a `NO_PROGRAM` state with no percentage. If planned = 0 for the period (for example, a program with no scheduled day in the period), the system MUST return a `NO_PLAN` state and MUST NOT divide by zero.

#### Scenario: No active program
- THEN response state is `NO_PROGRAM`; clients show an empty state instead of 0%

#### Scenario: Planned zero
- THEN response state is `NO_PLAN`; no pct is returned

### Requirement: Switching the active program mid-period

When the active program changes within a period, metrics MUST be recomputed using only the new active program for the whole period (assumption A1). Logs of the previous program MUST NOT count; the percentage MAY therefore drop or rise after the switch.

#### Scenario: Switch mid-week
- GIVEN M executed 6 exercises on P1 on Mon-Tue, then activates P2 on Wednesday
- THEN weekly `executed` counts only logs on P2 and `planned` uses P2's schedule over the whole week

#### Scenario: Switch back
- WHEN M reactivates P1
- THEN the earlier P1 logs count again

### Requirement: Attendance metric

The system MUST also return days attended and planned training days for each period: attended = distinct scheduled dates with attendance (per `workout-tracking`, make-ups attributed to their `scheduled_date`); planned training days = count of dates in the period whose weekday has a program day in the active program.

#### Scenario: Attendance ratio
- GIVEN planned training days in the week = 3 and M attended 2 distinct dates
- THEN the response is `2 of 3`

### Requirement: Access and tenancy

A member MUST read their own metrics. A TRAINER MUST read metrics only for assigned members. A GYM_ADMIN MUST read metrics for members of their own gym. Metrics MUST be computed only from rows of the member's gym. Expired members MUST still be able to read their metrics.

#### Scenario: Trainer reads assigned
- THEN metrics are returned

#### Scenario: Trainer reads non-assigned
- THEN the response is 403/404

#### Scenario: Cross-tenant
- WHEN a GYM_ADMIN of gym B requests metrics for a member of gym A
- THEN the response is 404/403

### Requirement: Trainer overview

A TRAINER MUST be able to list their assigned members with each member's current monthly pct (or state).

#### Scenario: Overview
- GIVEN trainer T has 3 assigned members
- THEN the list has 3 entries and no other members

## Assumptions

- A1: Full-period recomputation with the current active program (explore invariant 7, Q6); no historical program snapshots.
- A2: `planned` counts the whole period including future days, so the percentage reflects period completion, not on-pace progress.
- A3: Rounding is half-up to integer.
- A4: Weekday mapping (fixed ISO weekday per program day) and `scheduled_date` attribution of make-ups are confirmed user decisions.
