# Spec Delta

## MODIFIED Requirements

### Requirement: Device limit
A new device SHALL be refused with 409 `/problems/device-limit`, listing the user's active devices, when the user already has as many active devices as the plan allows. Limits come from configuration (`app.plans.<code>.max-devices`): Free 1, Plus and Pro unlimited (`-1`). An unknown plan code gets the Free limit.

#### Scenario: Free user, second device
- **WHEN** a Free user with one active device signs in on a new install
- **THEN** the response is 409 with the existing device listed, a `pendingSignIn` value, and no tokens

#### Scenario: Unlimited plan
- **WHEN** a Plus or Pro user signs in on a fifth new install
- **THEN** the device is registered and no limit applies
