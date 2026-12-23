# SlotSpace — database design

PostgreSQL 16. Schema is owned by Flyway (`src/main/resources/db/migration`);
Hibernate runs with `ddl-auto: validate` and will refuse to start if an entity
and the schema disagree.

## Migrations

| Version | File | Contents |
|---|---|---|
| V1 | `V1__baseline_schema.sql` | All tables, constraints and indexes |
| V2 | `V2__reference_data.sql` | 18 goods categories, 20 facilities |
| V3 | `V3__zone_climate_control.sql` | Climate control belongs to the zone |
| V4 | `V4__uploads.sql` | Photos and documents |
| V5 | `V5__payments.sql` | One open order per booking, refunds, payment deadline |
| V6 | `V6__reviews_and_disputes.sql` | Answers, reports, dispute messages and files |
| V7 | `V7__admin_reporting.sql` | Indexes for reports and the audit log |
| V8 | `V8__user_management.sql` | Suspension reasons and what was hidden with an account |
| V9 | `V9__owner_controls.sql` | Pausing a listing |
| V10 | `V10__settings_and_payouts.sql` | Settings, commission, payouts |
| V11 | `V11__matchmaker_history.sql` | Who read a matchmaker request |

## Tables

### Identity
- **users** — email (unique, citext-style lookup via `lower()`), `password_hash`,
  role (`CUSTOMER`/`OWNER`/`ADMIN`), status, `email_verified`, `last_login_at`.
- **owner_profiles** — 1:1 with a user; company, GST, opaque payout reference.
- **password_reset_tokens** — stores only a SHA-256 hash of the token.

### Listings
- **warehouses** — owner, address, `latitude`/`longitude` with
  `location_precision` (`APPROXIMATE` | `VERIFIED`), total and usable area,
  status, verification trail, denormalised rating.
- **warehouse_facilities**, **warehouse_goods** — join tables to the
  administrator-managed reference tables.
- **warehouse_media** — public images, with `content_hash` so the same bytes
  appearing on another listing can be flagged for human review. `approved` gates
  what customers see; `captured_*` holds what the camera claimed and is private.
- **warehouse_documents** — private verification evidence with its own review status.

### Physical space
- **warehouse_zones** — the bookable unit. Dimensions, usable area, clear
  height, pallet capacity, floor level, access path, price per sq ft per month,
  minimum booking days, status, and `layout_x/y/rotation` in feet for the 2D/3D
  layout.
- **zone_goods** — goods a zone permits (falls back to the warehouse list when empty).
- **zone_blackouts** — owner-declared unavailability.

### Bookings
- **bookings** — customer, warehouse, zone, dates (end date inclusive), area,
  goods, status, price, decision and cancellation trail.
- **booking_status_history** — every transition with actor and note.

### Money
- **payments** — provider order and payment ids, amount, status, `test_mode`,
  `signature_verified`. No card data.
- **refunds** — linked to a payment, with a `cause`. A payment can have several
  over disputes but only one that settles its cancellation (`uk_refund_settling`).
  Together they never exceed what was paid, checked under the booking's lock.

### Trust and engagement
- **reviews** (one per booking, unique), **disputes**, **notifications**,
  **saved_warehouses**, **search_history**.

### AI
- **recommendation_requests** — the last 20 of each signed-in customer: raw text, extracted criteria (JSONB),
  `extraction_source` (`LANGUAGE_MODEL` | `RULE_BASED` |
  `RULE_BASED_AFTER_FAILURE` | `CUSTOMER_EDITED`), clarifications.
- **recommendation_results** — rank, score, score breakdown (JSONB),
  explanation and limitations.

### Audit
- **audit_logs** — actor, action, entity, details (JSONB), IP.

## Integrity rules worth naming

| Rule | How |
|---|---|
| No duplicate accounts | `uk_users_email` |
| No plaintext passwords | Only `password_hash` exists |
| Usable area cannot exceed total | `ck_wh_area` |
| Zone usable area cannot exceed its footprint | `ck_zone_area` |
| Ratings stay in 0–5 and 1–5 | `ck_wh_rating`, `ck_review_rating` |
| Dates are ordered | `ck_bk_range`, `ck_blackout_range` |
| Status values are closed sets | `CHECK ... IN (...)` on every status column |
| **One booking per zone per date range** | `excl_zone_overlap`, GiST, `btree_gist` |
| One review per booking | `reviews.booking_id UNIQUE` |
| One payment per provider order | `uk_payment_order` |

## Indexing

Lookup paths that matter are indexed: `users(role)`, `users(status)`,
`warehouses(lower(city))`, `warehouses(pincode)`, `warehouses(latitude,longitude)`,
`warehouse_zones(warehouse_id)`, `warehouse_zones(usable_area_sqft)`,
`bookings(zone_id, start_date, end_date)`, `bookings(customer_id, created_at desc)`,
`notifications(user_id, read_at, created_at desc)`, plus the GiST index the
exclusion constraint creates.

Listing and admin queries are paged; no endpoint returns an unbounded result set
to a user.

## Reviews and disputes

- **reviews** — one per booking. `reported_at` marks one awaiting a second look;
  it stays published meanwhile. `warehouses.rating_*` is recounted from here.
- **disputes** — at most one open per booking (`uk_dispute_open`).
- **dispute_messages** — never edited or deleted. `internal` marks administrators'
  notes, which are filtered out in the service, files included.

## Settings and payouts

- **platform_settings** — one row per setting an administrator has changed.
  Without a row the value from the configuration applies.
- **bookings.free_cancel_hours**, **commission_percent** — copied onto a booking
  when it is requested and when it is accepted, so a later change never reaches it.
- **owner_payouts** — bank transfers an administrator has made and recorded. What
  is due is never stored; it is worked out from payments, refunds and these rows.
  Entries are cancelled (`voided_at`), not deleted, and one bank reference can be
  recorded once.
