# Spec Delta

## Purpose
Plans and their limits are stored in the database and editable without a restart, and each paid plan has prices per region and period, linked to Razorpay plans and listed publicly.

## ADDED Requirements

### Requirement: Plans are stored in the database and seeded once
The service SHALL keep one plan document per plan code (`free`, `plus`, `pro`, `business-free`, `business-plus`, `business-pro`) with edition, display name, limits (the same fields as `app.plans`), `paid` (false for the two free plans), `revenuecatEntitlement` (the code, for Personal paid plans), `active`, `updatedAt` and `updatedBy`. At startup it SHALL insert any plan code from `app.plans` that has no document, and SHALL NOT change an existing document.

#### Scenario: First start seeds every plan
- **WHEN** the service starts with an empty plans collection
- **THEN** a document exists for each plan code in `app.plans`, with its limits and `paid` false only for `free` and `business-free`

#### Scenario: An edited plan survives a restart
- **WHEN** a plan was edited in Theja Admin and the service restarts with different `app.plans` values
- **THEN** the stored plan keeps the edited values

### Requirement: Limits come from the stored plans
Every limit the service applies (licenses, `/v1/me`, device and linked-account limits, Business limits and seats) SHALL come from the stored plans, with an unknown plan code treated as `free` as today. An edit SHALL take effect on the instance that made it at once and on every instance within 60 seconds. Users get new limits at their next license or `/v1/me`; lowering a limit SHALL NOT delete anything.

#### Scenario: A raised limit reaches the next license
- **WHEN** staff raise `plus` `max-linked-accounts` from 4 to 6 and a Plus user then requests a license
- **THEN** the license `lim.linkedAccounts` is 6

#### Scenario: Another instance picks up an edit
- **WHEN** a plan is changed directly in the database
- **THEN** within 60 seconds the service applies the new limits

### Requirement: Theja Admin edits plans
`GET /admin/v1/plans` SHALL list the plans for every staff role. `PUT /admin/v1/plans/{code}` with `name`, `limits`, `active`, `reason` and `totpCode` SHALL be allowed only to staff OWNER with a valid step-up code, SHALL return the plan before and after, and SHALL be audited as `plan.update` with both. An unknown code SHALL be 404 `/problems/plan-not-found`.

#### Scenario: Owner edits a plan
- **WHEN** a staff OWNER puts new limits for `pro` with a reason and a current code
- **THEN** the response has `before` and `after`, and a `plan.update` audit event holds both

#### Scenario: Wrong role or no step-up
- **WHEN** a staff FINANCE member, or an OWNER with a wrong code, puts a plan
- **THEN** the response is 403 `/problems/admin-role-required` or 401 `/problems/step-up-required`, and the plan is unchanged

### Requirement: Prices per plan, region and period
A price SHALL record plan code, region (ISO country code; `US` is the fallback for every country without its own price), period (`MONTHLY` or `YEARLY`), currency, amount in minor units (per seat for Business plans), the Razorpay plan id, `active`, `createdAt` and `createdBy`. Prices SHALL never be edited; a new price replaces an old one, and the newest active price for a plan, region and period SHALL be the one offered. Existing subscribers keep the Razorpay plan they bought.

#### Scenario: Newest price wins
- **WHEN** two active prices exist for `plus`, `IN`, `MONTHLY`
- **THEN** checkout and the public list use the one created last

### Requirement: Theja Admin manages prices
For staff OWNER and FINANCE with step-up, and audited:
- `GET /admin/v1/plans/{code}/prices` lists a plan's prices.
- `POST /admin/v1/plans/{code}/prices {region, period, currency, amount, reason, totpCode}` creates a Razorpay plan (period monthly or yearly, interval 1, item name, amount, currency and description, notes with plan code, region and period) and stores the price with its Razorpay plan id. A Razorpay refusal SHALL be 502 `/problems/payment-provider-error` with Razorpay's message, and nothing is stored.
- `GET /admin/v1/razorpay/plans` lists the Razorpay account's plans not yet linked (id, name, period, amount, currency).
- `POST /admin/v1/plans/{code}/prices/link {razorpayPlanId, region, reason, totpCode}` stores a price for an existing Razorpay plan, reading period, currency and amount from Razorpay.
- `POST /admin/v1/plans/{code}/prices/{id}/deactivate {reason}` hides a price from new checkouts.

Free plans SHALL refuse prices (400).

#### Scenario: Create a price
- **WHEN** a staff FINANCE member posts `{region: IN, period: MONTHLY, currency: INR, amount: 5000}` for `plus`
- **THEN** Razorpay receives a plan with period `monthly`, interval 1, item amount 5000 INR and notes `planCode plus`, `region IN`, `period MONTHLY`, and the stored price has Razorpay's plan id

#### Scenario: Razorpay refuses
- **WHEN** Razorpay answers the plan creation with an error
- **THEN** the response is 502 `/problems/payment-provider-error` carrying Razorpay's description, and no price is stored

#### Scenario: Link an existing plan
- **WHEN** staff link a Razorpay plan id that isn't linked yet to `pro` for `IN`
- **THEN** the price takes that plan's period, currency and amount, and the plan no longer appears in the unlinked list

### Requirement: Public plan list
`GET /v1/plans?region=` SHALL need no token and SHALL return every active plan with edition, name, limits, `paid`, and for each period the price for that region, else the US price with `region` saying which was used, else null. A missing or unknown region SHALL be treated as `US`. The response SHALL carry `Cache-Control: public, max-age=300`.

#### Scenario: Region with its own price
- **WHEN** `GET /v1/plans?region=IN` and `plus` has an `IN` monthly price
- **THEN** `plus` monthly shows that price with `region: IN`

#### Scenario: Fallback to US
- **WHEN** `GET /v1/plans?region=DE` and `plus` has only a `US` monthly price
- **THEN** `plus` monthly shows the US price with `region: US`, and yearly is null when no yearly price exists

### Requirement: Price coverage
`GET /admin/v1/plans/coverage` (every staff role) SHALL list, for each paid active plan, the regions and periods that have no active price, considering the regions that have any price plus `US`.

#### Scenario: Missing yearly price
- **WHEN** `pro` has an `IN` monthly price only
- **THEN** coverage lists `pro` missing `IN YEARLY`, `US MONTHLY` and `US YEARLY`
