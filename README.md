# SlotSpace

**AI-powered intelligent warehouse discovery, space allocation and booking.**

SlotSpace lists verified warehouses as separately bookable *physical zones*.
Spare square footage is not bookable space: a 600 sq ft gap split across three
bays, two out of forklift reach and one food-grade only, cannot take a 600 sq ft
consignment. Every booking is matched to a zone that passes dimension, height,
capacity, goods, access, facility and date checks — and PostgreSQL itself
refuses to let two bookings hold one zone on overlapping dates.

> **Current state:** foundations, the public landing page, the allocation engine
> and the booking lifecycle are built and verified. Many pages are not written
> yet. See [PROJECT_STATUS.md](PROJECT_STATUS.md) for an honest, per-phase list.

## Stack

Java 21 · Spring Boot 3.5 (MVC, Security, Data JPA, Validation) · Thymeleaf ·
HTML/CSS/vanilla JS · Three.js · Leaflet · Chart.js · PostgreSQL 16 · Flyway ·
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

Fill in `SLOTSPACE_DB_*`. Everything else is optional — the application starts
without an AI key, payment keys or SMTP, and says so in the log.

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

Set `SLOTSPACE_SEED_ENABLED=false` for a production database.

## Tests

```bash
mvn test
```

Unit tests need no database. Integration tests use `slotspace_test` with the
`test` profile:

```bash
mvn test -Dspring.profiles.active=test
```

## API documentation

With the application running: http://localhost:8080/swagger-ui.html
(OpenAPI JSON at `/v3/api-docs`). Disable both in production with
`springdoc.api-docs.enabled=false` and `springdoc.swagger-ui.enabled=false`.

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

Build a jar and run it with the environment variables set:

```bash
mvn -DskipTests package
java -jar target/slotspace-0.1.0-SNAPSHOT.jar
```

For production set at least:

```
SPRING_PROFILES_ACTIVE=prod
SLOTSPACE_SEED_ENABLED=false
SLOTSPACE_TEMPLATE_CACHE=true
SLOTSPACE_COOKIE_SECURE=true
```

Flyway migrates on start, so deploy the jar against the managed PostgreSQL
instance and let it run. Never point two instances at one database during a
migration.

## Documentation

- [PROJECT_STATUS.md](PROJECT_STATUS.md) — what is built, what is not
- [ARCHITECTURE.md](ARCHITECTURE.md) — design decisions and boundaries
- [DATABASE_DESIGN.md](DATABASE_DESIGN.md) — schema and integrity rules
- [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md) — phase order and sequencing

## Licence

Not yet chosen.
