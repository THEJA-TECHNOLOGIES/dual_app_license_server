# Proposal

## Why

Before launch: Theja Admin is the `/admin` path of the one site (no subdomain, so no admin IP list or admin URL); client IPs must not be spoofable through `X-Forwarded-For`; committed config must not enable dev tools, send real email or name a domain by default; CI must never hold production secrets.

## What Changes

- Remove `app.admin.allowed-ips`, `AdminIpFilter`, `/problems/admin-ip-not-allowed` and `app.admin.console-url`; staff invites link to `<app.mail.site-url>/admin`; `app.mail.site-url` required under prod.
- Client IP: with `app.trust-proxy=true`, take the `X-Forwarded-For` entry `app.trusted-proxy-hops` (default 1) from the right; fewer entries use the socket address.
- `application.yaml`: dev tools off, mail host empty; `app.jwt.issuer` required under prod (default `http://localhost:8080` elsewhere).
- CI builds without secrets.

## Capabilities

### New Capabilities
- `production-hardening`: client IP from our proxy, required production settings, secret-free build.

### Modified Capabilities
- None archived.

## Impact

- `admin`, `common/web`, `common/security`, `notification`, `RequiredProductionSettings`, `application*.yaml`, `.github/workflows/ci.yml`, docs.
