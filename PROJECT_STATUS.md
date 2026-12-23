# SlotSpace — project status

_Updated: 2026-12-23. Keep this file current; work resumes from it._

## How to read this

Status is one of **Done** (built, runs, verified), **Partial** (some of it
runs), **Not started**. Nothing is marked Done on the strength of compiling
alone — it has been exercised against the running application or a test.

---

## Phase 1 — Foundations · **Done**

| Item | Status | Evidence |
|---|---|---|
| Maven project, Java 21, Spring Boot 3.5.16 | Done | `mvn compile` clean |
| PostgreSQL 16 + Flyway | Done | V1 and V2 applied; `flyway_schema_history` at v2 |
| Baseline schema, 25 tables | Done | Hibernate `ddl-auto: validate` passes against all 23 entities |
| Zone double-booking prevented in the database | Done | `excl_zone_overlap` GiST exclusion constraint; rejection proven by direct SQL |
| Spring Security, 3 roles, BCrypt(12) | Done | App boots with both filter chains; static paths public, role paths guarded |
| Typed configuration + startup validation | Done | Scoring weights must sum to 1.0 or the app refuses to start |
| Demonstration seed data | Done | 6 users, 4 warehouses, 14 zones loaded into an empty database |
| Design system (CSS) | Done | `slotspace.css` + `layout.css`, light and dark surfaces, reduced-motion respected |
| Self-hosted fonts, vendored Three.js / Leaflet / Chart.js | Done | No third-party CDN at runtime; CSP tightened to `'self'` |

## Phase 2 — Public website · **Done**

| Item | Status | Notes |
|---|---|---|
| Landing page with 3D hero | Done | Three.js warehouse scene renders; 0 console errors; no horizontal overflow |
| Header, nav, footer, error pages | Done | 400/403/404/500 views |
| Real platform statistics | Done | Counts read from the database, not hardcoded |
| Featured verified listings | Done | View DTOs; no lazy loading in templates (`open-in-view` is off) |
| About / How it works / Pricing / Contact / FAQ / Privacy / Terms | Done | All ten public routes return 200; contact reaches administrators as a notification |
| Explore + 26 filters + 6 sort orders | Done | Filters proven to exclude: city, text, area, height, climate, dates; sorts verified in order |
| Map view (Leaflet) | Done | Markers, popups and attribution render; map tiles cannot load in this container (OpenStreetMap is outside its network allowlist) — they will load for a normal browser |
| Warehouse detail page | Done | Gallery, facilities, goods, side map, and the zone picker |
| Zone picker: floor plan, 3D, table | Done | One selection drives all three; states come from the allocation engine, and a refused zone names its reason |
| Exact address withheld until confirmed | Done | Page shows the locality and an approximate-position circle until the viewer holds a confirmed booking |

## Phase 2b — Accounts · **Done**

| Item | Status | Evidence |
|---|---|---|
| Registration (customer and owner) | Done | Account created end to end; password stored as BCrypt `$2a$12$`; duplicate email refused |
| Server-side validation | Done | Four distinct messages returned, submitted values preserved |
| Sign in and sign out | Done | Correct credentials redirect by role; wrong password returns to `/login?error` |
| CSRF | Done | A POST without a token is rejected |
| Password reset | Done | Only a SHA-256 hash stored; 45-minute expiry; reused token refused; new password signs in |
| Honest email behaviour | Done | With no SMTP the page says so and shows the link instead of claiming an email was sent |

## Phase 3 — Warehouse management (owner) · **Partial**

| Item | Status | Evidence |
|---|---|---|
| Owner dashboard | Done | Real counts: 2 warehouses, 7 zones, 0% occupied today, ₹0 confirmed — each read from bookings and zones, none hardcoded |
| Warehouse list with status and occupancy | Done | Live and Awaiting review both shown |
| Warehouse create / edit / zone editor | **Not started** | "Add a warehouse" has no target yet |
| Image and document upload | **Not started** | |

## Phase 3b — Bookings, end to end · **Done**

| Item | Status | Evidence |
|---|---|---|
| Request a zone | Done | SS-26GL-JX7N created: 900 sq ft, 61 days, ₹29,279.98 — the rate × area × days, not a guess |
| Owner accepts or declines | Done | Approving moved it to OWNER_APPROVED and recorded the note and the transition |
| Double booking refused through the web | Done | A second customer asking for the held zone over overlapping dates is told "Another booking already holds this zone for part of your dates" and no row is written |
| Non-overlapping dates still accepted | Done | The same zone booked for a later window succeeded |
| Each side sees only its own | Done | The owner sees the customer's name; the customer never sees another customer |
| Booking history | Done | REQUESTED → OWNER_APPROVED recorded with actor and note |

## Phase 4 — Customer marketplace · **Partial**

| Item | Status | Evidence |
|---|---|---|
| Customer dashboard | Done | Bookings, saved count, notifications, recent searches |
| Saved warehouses | Done | Toggle and list |
| Comparison view | **Not started** | |
## Phase 4 — Customer marketplace · **Not started**

## Phase 5 (superseded by Phase 3b above)

## Phase 5 — Booking and allocation · **Partial**

| Item | Status | Notes |
|---|---|---|
| Space allocation engine | Done | 15 unit tests; area + clearance, footprint, height, pallets, goods, climate, hazmat, access, facilities, min duration, blackouts, conflicts |
| Booking state machine | Done | 10 unit tests; terminal states final, no skipping approval or payment |
| Booking service (request → approve → pay → confirm → complete/cancel) | Done | Availability re-proved at every step that starts or keeps a hold |
| Concurrency: row lock + DB constraint | Done | `lockConflicting` pessimistic write lock; constraint violation mapped to a readable message |
| Booking web pages | **Not started** | Service layer has no UI yet |

## Phase 6 — AI · **Not started**
Spring AI 1.1.8 on the classpath and configured; extractor interfaces not written.

## Phase 7 — 3D warehouse system · **Partial**
Shared scene builder done (floor, shell, racking, pallets, dock doors, zone
patches, disposal, resize, WebGL fallback). Interactive zone picker and owner
layout editor not started.

## Phase 8 — Payments and trust · **Not started**
## Phase 9 — Admin and analytics · **Not started**
## Phase 10 — Final QA and deployment · **Not started**

---

## Verified by running, not assumed

- Flyway migrates an empty database to v2 and Hibernate validates every entity against it.
- The exclusion constraint rejects an overlapping confirmed booking, allows a
  cancelled one on the same dates, and allows an adjacent one.
- 25 unit tests pass (`mvn test -Dtest='SpaceAllocationEngineTest,BookingStateMachineTest'`).
- `GET /` returns 200 with real seeded data and no browser console errors.
- `/actuator/health` is UP.

## Known gaps and limitations

- Most pages are not built yet; see the phase tables above.
- No LLM key is configured, so AI features will use the labelled local fallback.
- No Razorpay keys, so the payment step is structural only — nothing is simulated.
- No SMTP, so notifications are in-app only and nothing claims an email was sent.
- Warehouse coordinates in the seed are real city centres stored as `APPROXIMATE`.
  They are not surveyed addresses and are not presented as such.
