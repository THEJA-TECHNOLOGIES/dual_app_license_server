# Spec Delta

## ADDED Requirements

### Requirement: Fixed-window limits
Abuse-prone endpoints SHALL be limited per key in fixed windows stored in MongoDB with TTL: code requests 5/hour per email and 20/hour per IP; code verifications and social sign-ins 30/hour per IP. Over the limit returns 429 problem details with `Retry-After`.

#### Scenario: IP flood
- **WHEN** one IP requests codes for 21 different emails within an hour
- **THEN** the 21st request returns 429
