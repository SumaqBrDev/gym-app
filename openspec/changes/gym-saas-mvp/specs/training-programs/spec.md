# Training Programs Specification

Programs made of weekly days and exercises, either trainer/admin-assigned or member self-created, with one active program per member.

## ADDED Requirements

### Requirement: Program structure

A program MUST have a name, `source` (TRAINER | SELF), an owner member, `days_per_week` (1-7), and 1..7 program days. Each day MUST have an index (1..7), a fixed ISO weekday (1..7, see weekly schedule), a label, and an ordered list of exercises, each with sets (>= 1) and reps (>= 1). Exercises MUST reference global or own-gym catalog entries. Time-based exercises are out of scope. A program day MAY contain zero exercises only while in draft; saved programs MUST contain at least one exercise overall.

#### Scenario: Create valid program
- GIVEN a trainer assigned to member M
- WHEN they create "Hypertrophy" with 3 days and exercises with sets and reps
- THEN the program is stored for M with source TRAINER

#### Scenario: Invalid values
- WHEN sets = 0, reps < 1, days_per_week = 8, or no exercises
- THEN the request is rejected with validation errors

#### Scenario: Exercise from another gym
- WHEN a program references a custom exercise of another gym
- THEN the request is rejected

### Requirement: Weekly schedule mapping

Each program day MUST have a fixed ISO weekday (`weekday` 1-7, Monday=1), set by whoever builds the program (trainer, gym admin, or the member for their own program). Weekdays MUST be distinct within a program, and the number of program days MUST equal `days_per_week`. Planned work per date is derived from this mapping.

#### Scenario: Weekday selection
- WHEN a program with 3 days is saved with weekdays Mon, Wed, Fri
- THEN planned exercises on any Monday equal day 1's exercise count

#### Scenario: Duplicate weekday
- WHEN two days are set to Monday
- THEN the request is rejected

#### Scenario: Missing weekday
- WHEN a program day is saved without a weekday
- THEN the request is rejected

#### Scenario: Day count mismatch
- WHEN `days_per_week` = 3 and the program has 4 days (or 2 days)
- THEN the request is rejected

#### Scenario: Member sets weekdays on own program
- WHEN a member creates a SELF program with weekdays Tue, Thu
- THEN the program is stored with those weekdays

### Requirement: Assigning programs

A TRAINER MUST be able to create and assign programs only to members assigned to them. A GYM_ADMIN MUST be able to create and assign programs to any member of their gym. Assignment MUST NOT automatically replace the member's active program (see active program).

#### Scenario: Trainer assigns to own member
- WHEN trainer T assigns a program to their member M
- THEN M sees it under "from trainer" and it is not yet active unless chosen

#### Scenario: Trainer assigns to non-assigned member
- WHEN trainer T targets member N not assigned to T
- THEN the response is 403/404

#### Scenario: Cross-gym assignment
- WHEN a GYM_ADMIN of gym A targets a member of gym B
- THEN the request fails

### Requirement: Self-created programs

A MEMBER MUST be able to create, edit and delete their own programs (source SELF). Members MUST NOT edit or delete programs with source TRAINER. An expired member MUST NOT create or edit programs (read-only).

#### Scenario: Member builds program
- WHEN member M creates a program from the catalog
- THEN it is stored with source SELF and visible only to M, M's trainer and the gym admin

#### Scenario: Member edits trainer program
- WHEN M edits a TRAINER program
- THEN the response is 403

#### Scenario: Expired member
- GIVEN M's membership has expired
- WHEN M creates a program
- THEN the response is 403 `MEMBERSHIP_EXPIRED`

### Requirement: Active program

A member MUST have at most one active program at a time. The member MUST be able to choose any of their programs (trainer-assigned or own) as active. Selecting a new active program MUST deactivate the previous one atomically. The active program is the only program used for progress metrics.

#### Scenario: Activate trainer program
- GIVEN M has a SELF program active and a TRAINER program
- WHEN M activates the TRAINER program
- THEN exactly one program is active (the TRAINER one)

#### Scenario: No program
- GIVEN M has no program
- THEN the active program is null and clients show an empty state

#### Scenario: Concurrent activation
- WHEN two activate requests race
- THEN the final state still has at most one active program

#### Scenario: Activate someone else's program
- WHEN M activates a program owned by another member
- THEN the response is 403/404

### Requirement: Editing and deleting programs

Editing a program in use MUST NOT corrupt historical logs: logged exercise records MUST keep their meaning (assumption A2: logs reference the program exercise; deleting a program exercise soft-retires it for history). Deleting the active program MUST leave the member with no active program.

#### Scenario: Edit active program
- GIVEN M logged exercises last week on a program
- WHEN the trainer edits the program (adds an exercise)
- THEN past logs remain, and planned counts after the edit use the new structure (assumption A3: no per-day historical schedule snapshot)

#### Scenario: Delete active program
- WHEN the active program is deleted
- THEN the member has no active program and logs are retained for history

### Requirement: Visibility

Programs MUST be visible to the owner member, the member's assigned trainer, and the gym admin. No other user MAY read them.

#### Scenario: Other trainer
- WHEN a trainer not assigned to M requests M's programs
- THEN access is denied

## Assumptions

- A1: Weekday per program day is fixed and chosen by the author (confirmed by the user); the proposal says "planned from active program schedule", so a weekly schedule is required.
- A2: Soft-retire of program exercises that have logs.
- A3: Editing re-computes planned for the whole period with the current structure; no versioned schedule history in MVP.
- A4: Trainer web access is not required; trainers use Android, GYM_ADMIN uses web.
