# Spec Delta

## Purpose

Limits abuse of the public sign-in endpoints with fixed-window counters in MongoDB, generous enough per IP that many users behind one carrier NAT address are not blocked.

## ADDED Requirements

### Requirement: Fixed-window limits
Abuse-prone endpoints SHALL be limited per key in fixed one-hour windows stored in MongoDB with TTL, each with its own budget: code requests 5 per email and 100 per IP; code verifications 200 per IP; Google sign-ins 200 per IP; Apple sign-ins 200 per IP; completing a sign-in after removing a device 30 per IP. Over a limit returns 429 problem details with `Retry-After`.

#### Scenario: IP flood
- **WHEN** one IP requests codes for 101 different emails within an hour
- **THEN** the 101st request returns 429

#### Scenario: Budgets are separate
- **WHEN** one IP has used up its code-request budget
- **THEN** Google and Apple sign-ins and code verifications from that IP are still accepted
