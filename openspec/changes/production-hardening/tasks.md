## 1. Admin IP list and console URL
- [x] 1.1 Remove the IP allow-list, its problem type and test, and `app.admin.console-url`; `app.mail.site-url` for the staff invite link (required under prod); tests

## 2. Client IP
- [x] 2.1 Nth entry from the right with `app.trusted-proxy-hops`; tests

## 3. Safe defaults
- [x] 3.1 Dev tools off, mail host empty, `app.jwt.issuer` required under prod; tests

## 4. CI
- [x] 4.1 Build without secrets

## 5. Docs and full suite
- [x] 5.1 CLAUDE.md, docs/design.md
- [x] 5.2 Full suite with -Dapp.dev-tools.enabled=false
