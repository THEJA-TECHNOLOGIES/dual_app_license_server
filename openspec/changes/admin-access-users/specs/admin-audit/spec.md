## ADDED Requirements

### Requirement: Reasons and staff audit
Every `/admin/v1` write except auth SHALL need `reason` (5 to 500 characters, else 400 field error) and SHALL append an audit event with `actorType: STAFF`, `scope: THEJA`, the staff id, name and role, the reason and the Business id when the target belongs to one. A reveal SHALL record the linked account's label, never its identifier. The Business console audit SHALL show only `scope: BUSINESS` events.

#### Scenario: Disable audited
- **WHEN** a SUPPORT member disables a Business member with a reason
- **THEN** a `user.disable` event with STAFF and THEJA and that reason exists, and the Business's console audit does not list it

### Requirement: Staff audit listing
`GET /admin/v1/audit-events` SHALL filter by staff, action, target, Business and time, paged; OWNER SHALL see all events, SUPPORT and FINANCE only their own, VIEWER none (403).

#### Scenario: Support sees own events only
- **WHEN** a SUPPORT member lists audit events
- **THEN** only events they did are returned
