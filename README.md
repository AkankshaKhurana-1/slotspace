# SlotSpace

**AI-powered intelligent warehouse discovery, space allocation and booking.**

SlotSpace lists verified warehouses as separately bookable *physical zones*.
Spare square footage is not bookable space: a 600 sq ft gap split across three
bays, two out of forklift reach and one food-grade only, cannot take a 600 sq ft
consignment. Every booking is matched to a zone that passes dimension, height,
capacity, goods, access, facility and date checks — and PostgreSQL itself
refuses to let two bookings hold one zone on overlapping dates.

> **Current state:** every feature in the plan is built and tested. The language
> model, Razorpay, Amazon S3 and email have been tried against local stand-ins
> only, because no keys were available. [PROJECT_STATUS.md](PROJECT_STATUS.md)
> says what was checked and how.

## Stack

Java 21 · Spring Boot 3.5 (MVC, Security, Data JPA, Validation) · Thymeleaf ·
HTML/CSS/vanilla JS · Bootstrap 5 · Three.js · Leaflet · Chart.js · PostgreSQL 16 · Flyway ·
Spring AI · Razorpay (test mode) · springdoc-openapi · JUnit 5 + Mockito.

No React, Vue, Angular or Node backend, and no JavaScript build step.

## Running it

### 1. Prerequisites

- JDK 21
- Maven 3.9+
- PostgreSQL 16 (or 14+; `btree_gist` must be installable)

### 2. Create the databases

```bash
sudo -u postgres psql -c "CREATE ROLE slotspace LOGIN PASSWORD 'slotspace_dev';"
sudo -u postgres psql -c "CREATE DATABASE slotspace OWNER slotspace;"
sudo -u postgres psql -c "CREATE DATABASE slotspace_test OWNER slotspace;"
```

### 3. Configure

```bash
cp .env.example .env
```

Set `SLOTSPACE_DB_PASSWORD` to the one you chose above. The development profile
reads `.env` from the folder you start in. Everything else is optional: the
application starts without an AI key, payment keys or a mail server, and says so
in the log. A line left empty counts as not set.

### 4. Run

```bash
mvn spring-boot:run
```

Flyway creates the schema on first start and the seeder loads demonstration
data into an empty database. Open http://localhost:8080.

### 5. Demo sign-ins

All seeded accounts use the password `SlotSpace#2026`.

| Role | Email |
|---|---|
| Administrator | `admin@slotspace.dev` |
| Warehouse owner | `owner.ludhiana@slotspace.dev` |
| Warehouse owner | `owner.pune@slotspace.dev` |
| Customer | `customer@slotspace.dev` |

`owner.chennai@slotspace.dev` and `buyer@slotspace.dev` exist too. The production
profile refuses to start with this data in the database.

## Tests

```bash
mvn test
```

runs the unit tests and needs no database.

```bash
mvn verify
```

also starts the whole application against PostgreSQL and drives it over HTTP:
registering, listing, booking, paying and reviewing, who may open what, and
simultaneous attempts on one zone. **It empties the database it uses**, so it
refuses any whose name does not end in `_test`. The default is `slotspace_test`
on this machine with the password `slotspace_dev`; `SLOTSPACE_TEST_DB_URL`,
`SLOTSPACE_DB_USERNAME` and `SLOTSPACE_DB_PASSWORD` change that. No test calls an
outside service. GitHub runs the same command on every push
(`.github/workflows/ci.yml`).

## API

With the application running, http://localhost:8080/swagger-ui.html describes the
public API and lets you try it. The OpenAPI document is at `/v3/api-docs`.

| Address | What it gives |
|---|---|
| `GET /api/public/warehouses` | Listings, with the Explore page's filters, sorting and pages |
| `GET /api/public/warehouses/{slug}` | One listing, its zones and what can be stored in each |
| `GET /api/public/cities` | Cities with something listed |
| `GET /api/public/catalogue` | Goods categories and facilities, with the ids the filters take |

It is read-only, needs no key, shows what a visitor could see and allows 120
requests a minute from one address. The addresses the site's own pages call are
not part of it and may change. To switch the documentation off, set
`SPRINGDOC_API_DOCS_ENABLED=false` and `SPRINGDOC_SWAGGER_UI_ENABLED=false`.

## Configuring the optional integrations

### AI

```bash
SLOTSPACE_AI_ENABLED=true
SLOTSPACE_AI_API_KEY=sk-...
SLOTSPACE_AI_MODEL=gpt-4o-mini
```

Left disabled, requirement extraction falls back to a deterministic local
parser and every result is labelled as such in the interface. The fallback is
never presented as a live model answer.

### Razorpay

```bash
SLOTSPACE_RAZORPAY_ENABLED=true
SLOTSPACE_RAZORPAY_KEY_ID=rzp_test_...
SLOTSPACE_RAZORPAY_KEY_SECRET=...
SLOTSPACE_RAZORPAY_WEBHOOK_SECRET=...
SLOTSPACE_PAYMENT_WINDOW_HOURS=48     # how long an unpaid approval holds a zone
```

1. In the Razorpay dashboard, switch to Test Mode and generate an API key.
2. Under Webhooks, add `https://<your site>/api/payments/webhook/razorpay` with a
   secret of your choosing, and the events `payment.authorized`,
   `payment.captured`, `payment.failed`, `order.paid`, `refund.processed` and
   `refund.failed`.
3. Restart. Pay with one of Razorpay's published test cards.

Leave the webhook secret empty until the site has a public address. If the pay
button says payments are not working, the log says why; "did not accept our key"
means the ID and secret are not an active pair.

On a laptop Razorpay cannot reach the webhook. Payments still confirm, from the
browser or from a check that runs every five minutes.

Without keys, bookings stop once the owner approves, and every page says that
payments are off. A payment counts only when Razorpay itself says it was
captured, for the exact amount. Taking real money needs both a live key and
`SLOTSPACE_RAZORPAY_TEST_MODE=false`; either alone stops startup.

### File storage

`SLOTSPACE_STORAGE_PROVIDER=local` writes under `SLOTSPACE_STORAGE_PATH`. Back
that folder up with the database: neither is much use without the other. On a
host that discards its disk on redeploy, every upload is lost, so use `s3` there.

```bash
SLOTSPACE_STORAGE_PROVIDER=s3
S3_BUCKET=...
S3_REGION=ap-south-1
S3_ACCESS_KEY=...
S3_SECRET_KEY=...
# S3_ENDPOINT=https://...   only for S3-compatible services other than AWS
```

Keep the bucket private. The application serves every file itself, because it
has to check who is asking. The key needs `s3:PutObject`, `s3:GetObject` and
`s3:DeleteObject` on `photos/*` and `documents/*`, plus `s3:ListBucket` so that a
missing file is reported as missing. The application refuses to start if any of
these settings is absent.

### Email

Email carries password reset links, and tells someone when an administrator suspends
or reactivates their account or changes its address. Everything else is an in-app
notification.
Set `SLOTSPACE_MAIL_HOST` and credentials, `SLOTSPACE_MAIL_FROM`, and
`SLOTSPACE_PUBLIC_URL`, the address people reach the site at. The connection must
offer STARTTLS, usually on port 587, unless `SLOTSPACE_MAIL_REQUIRE_TLS=false`.

Without a mail server the page says that no email was sent, and the reset link is
written to the application log for whoever runs the site to pass on. To try a
reset on your own computer set `SLOTSPACE_SHOW_RESET_LINK=true`, which shows the
link on the page. Never do that where others can reach the site.

## Deployment

### On one server, with Docker

You need a server with Docker, ports 80 and 443 open, and a domain name that
already points at it.

```bash
cp deploy/production.env.example .env
```

Fill in the domain, a database password and the first administrator, then:

```bash
docker compose up -d --build
```

This starts PostgreSQL, the application and Caddy, which gets an HTTPS
certificate and renews it. Only ports 80 and 443 are reachable from outside.
Sign in as the administrator, change the password under Profile, and remove
`SLOTSPACE_ADMIN_PASSWORD` from `.env`.

To see how it is doing, or why it did not start:

```bash
docker compose logs -f app
```

To update, fetch the new code, take a backup, and run the `up` command again.
The database is migrated as the application starts. Expect about half a minute
of downtime.

### Backups

```bash
deploy/backup.sh /var/backups/slotspace
```

saves the database and the uploaded files together and keeps the last 14. Run it
daily from cron, and copy that folder to another machine. To put one back, which
**replaces everything on the site**:

```bash
deploy/restore.sh /var/backups/slotspace/slotspace-2026-12-24T030000
```

With `s3` storage the files live in your bucket, not in these backups. Turn on
versioning there.

### On a hosting platform, or without Docker

```bash
mvn -DskipTests package
```

Run `java -jar target/slotspace-0.1.0-SNAPSHOT.jar` (Java 21), or give the
platform the `Dockerfile`. Set at least:

| Variable | Value |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `SLOTSPACE_DB_URL`, `_USERNAME`, `_PASSWORD` | Your managed PostgreSQL. It must allow the `btree_gist` extension. Add `?sslmode=require` if it is reached over a network |
| `SLOTSPACE_PUBLIC_URL` | `https://` and your address |
| `SLOTSPACE_ADMIN_EMAIL`, `SLOTSPACE_ADMIN_PASSWORD` | The first administrator, 12 characters or more |
| `SLOTSPACE_STORAGE_PROVIDER` | `s3`, unless the disk survives a redeploy |
| `PORT` | If the platform does not set it |

The site must sit behind something that provides HTTPS and sets
`X-Forwarded-For` and `X-Forwarded-Proto` itself. Do not leave the application's
own port reachable as well: a visitor could then claim any address and avoid the
limits on wrong passwords. `/actuator/health` answers health checks.

The production profile refuses to start, and lists every reason at once, with a
guessable database password, demonstration data, reset links shown on screen,
cookies allowed over plain HTTP or an address that is not HTTPS.

### Run one copy

Sign-in sessions and the counts of failed attempts are kept in memory. A restart
signs everyone out, and a second copy would not share them. Running several
needs a shared session store first.

### Before real customers

- Set up email. Without it nobody can reset their own password.
- Have the terms and privacy pages reviewed by a lawyer. They describe the
  software. They are not legal advice.
- Try a full booking with Razorpay test keys, including a refund.
- Decide with an accountant how GST and tax deducted at source are handled. The
  application calculates neither.
- If the map gets busy, use a paid tile provider. OpenStreetMap's own servers are
  for light use.

## Documentation

- [PROJECT_STATUS.md](PROJECT_STATUS.md) — what is built, what is not
- [ARCHITECTURE.md](ARCHITECTURE.md) — design decisions and boundaries
- [DATABASE_DESIGN.md](DATABASE_DESIGN.md) — schema and integrity rules
- [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md) — the phases, and what could come next

## Licence

Not yet chosen.
