## ADDED Requirements

### Requirement: Staff invite email from a template
The Theja Admin staff invite email SHALL be rendered from the `staff-invite` template, laid out like the other templated emails (same head, header band, button and footer). It SHALL contain:
- the invitee's name and email;
- the role in words;
- the inviter's name;
- a button "Sign in to Theja Admin" linking to `<site-url>/admin`;
- the shared values (logo, help, privacy and terms links, year).

The header SHALL say "You're invited to Theja Admin". The body SHALL say "<inviter> added you to Theja Admin as <role>. Sign in with this email address, then set up an authenticator app (Google Authenticator, Microsoft Authenticator or similar) when asked." It SHALL end with "If you weren't expecting this, ignore this email." Values are HTML-escaped, and a missing value fails the send, as for every template.

#### Scenario: Staff invite rendered
- **WHEN** a staff OWNER invites a new staff member with role SUPPORT
- **THEN** the email names the inviter and the role "Support", links to `<site-url>/admin`, and has no `${` left

### Requirement: Business invite link by role
A Business invite email SHALL link to `<console-url>/invite/<token>` when the invite's Business role is OWNER, ADMIN or BILLING. Its button and first steps SHALL then describe joining from the console, not installing the app. An invite with no Business role SHALL link to the download page with the invite token (`<download-url>?invite=<token>`) and keep the app wording, whatever its workspace roles (MANAGER included).

#### Scenario: Admin invite
- **WHEN** an Owner invites an email as ADMIN
- **THEN** the email's button links to `<console-url>/invite/<token>`

#### Scenario: Billing invite
- **WHEN** an Owner invites an email as BILLING
- **THEN** the email's button links to `<console-url>/invite/<token>` and does not say to install Dual App

#### Scenario: Owner invite
- **WHEN** a Business is onboarded
- **THEN** the Owner invite links to `<console-url>/invite/<token>`

#### Scenario: Member and workspace manager invites
- **WHEN** an Owner invites an email with no Business role, with or without a MANAGER workspace role
- **THEN** the email's button links to `<download-url>?invite=<token>`
