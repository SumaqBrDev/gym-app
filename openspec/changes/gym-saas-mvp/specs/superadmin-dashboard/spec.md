# Superadmin Dashboard Specification

Platform-wide gym metrics for SUPERADMIN on the web panel.

## ADDED Requirements

### Requirement: Dashboard metrics

The dashboard MUST show: total gyms, active gyms, inactive gyms, expired gyms, gyms expiring within 15 days, and total members (per gym and overall). Metrics MUST be computed at request time from current data. Only SUPERADMIN MAY access them.

#### Scenario: Metrics shown
- GIVEN 10 gyms: 7 ACTIVE valid, 1 INACTIVE, 1 ACTIVE expired, 1 ACTIVE expiring in 5 days
- WHEN the SUPERADMIN opens the dashboard
- THEN totals reflect 10 total, 8 active, 1 inactive, 1 expired, 1 expiring soon

#### Scenario: Empty platform
- GIVEN no gyms exist
- THEN all counters are 0 and an empty state invites creating a gym

#### Scenario: Non-superadmin denied
- WHEN a GYM_ADMIN calls the dashboard API
- THEN the response is 403

### Requirement: Expiring-soon list

A gym MUST be listed as expiring soon when it is ACTIVE and `valid_until` is within the next 15 days inclusive (constant, evaluated in each gym's timezone, assumption A1). Expired gyms MUST NOT appear in this list but MUST appear in an expired filter. The list MUST be ordered by `valid_until` ascending and show gym name, logo, admin username, days left.

#### Scenario: Boundary day 15
- GIVEN a gym with `valid_until` exactly 15 days from today (gym timezone)
- THEN it appears in expiring-soon

#### Scenario: Day 16
- GIVEN `valid_until` 16 days away
- THEN it does not appear

#### Scenario: Expires today
- GIVEN `valid_until` = today
- THEN it appears with 0 days left and is not yet expired

#### Scenario: Inactive gym excluded
- GIVEN an INACTIVE gym with `valid_until` in 3 days
- THEN it does not appear in expiring-soon

### Requirement: Gym list

The gym list MUST show logo, name, code, admin username, status, validity, and member count, with filters for status and expiry state, and search by name or code. Pagination MUST be supported.

#### Scenario: Filter by status
- WHEN the SUPERADMIN filters by INACTIVE
- THEN only inactive gyms are listed

#### Scenario: Member counts exclude other tenants
- THEN each row's member count includes only that gym's MEMBER users

### Requirement: Privacy boundary

Dashboard and gym list MUST expose only aggregate and administrative data. They MUST NOT expose any member's workouts, body data or photos.

#### Scenario: No member detail
- WHEN the SUPERADMIN inspects a gym
- THEN no member-level training or body data is available

## Assumptions

- A1: Threshold 15 days is a constant, not configurable in MVP.
- A2: "Member count" counts MEMBER-role users (active and inactive reported separately where cheap).
