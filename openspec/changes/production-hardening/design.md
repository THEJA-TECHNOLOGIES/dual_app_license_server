# Design

- Client IP: our proxy appends the address it saw, so the entry it added is the last one; with N proxies in front, the Nth from the right. Entries before that are written by the caller and ignored. All client IP reads (rate limits, audit, staff sessions) already go through `ClientAddressArgumentResolver` (`@ClientAddress` and the request context), so only it changes.
- `app.mail.site-url` defaults to `http://localhost:3000` in `application.yaml`; `application-prod.yaml` blanks it so prod must set `APP_MAIL_SITE_URL`. `app.jwt.issuer` has a code default (`http://localhost:8080`) that is not in the environment, so the prod check still requires `APP_JWT_ISSUER`.
