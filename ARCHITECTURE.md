# SlotSpace — architecture

## Stack

| Layer | Choice | Version |
|---|---|---|
| Language | Java | 21 |
| Framework | Spring Boot (MVC, Security, Data JPA, Validation) | 3.5.16 |
| View | Thymeleaf + HTML5 + CSS3 + vanilla JavaScript | — |
| Layout and components | Bootstrap (vendored) under our own design system | 5.3.9 |
| 3D | Three.js (vendored, ES modules) | 0.188.0 |
| Maps | Leaflet + OpenStreetMap tiles (vendored) | 1.9.4 |
| Charts | Chart.js (vendored) | 4.6.3 |
| Database | PostgreSQL | 16 |
| Migrations | Flyway | Boot-managed |
| AI | Spring AI, OpenAI-compatible chat model | 1.1.8 |
| Payments | Razorpay REST API over Spring `RestClient` | v1 |
| API docs | springdoc-openapi | 2.10.2 |
| Tests | JUnit 5, Mockito, Spring Security Test | Boot-managed |

Bootstrap is loaded into its own cascade layer (`css/bootstrap-theme.css`), so
anything `slotspace.css` says wins whatever the selector, and it takes its colours
from our tokens. It supplies the grid, the account and phone menus, the FAQ and
the "are you sure?" box. Buttons, cards, badges and alerts are ours, although
they share Bootstrap's names. Our own flex helper is called `cluster`, because
`row` is Bootstrap's grid.

No React, Vue, Angular, Next.js or Node backend. There is no JavaScript build
step: scripts are plain ES modules served as static files.

## Package layout

```
dev.slotspace
├── config/       security, typed properties, seed data
├── domain/       JPA entities (+ domain/enums)
├── repository/   Spring Data repositories
├── service/      business logic
│   ├── allocation/  SpaceAllocationEngine — physical fit
│   ├── booking/     BookingService + BookingStateMachine — lifecycle
│   ├── ai/          requirement extraction, scoring, assistant
│   ├── payment/     Razorpay orders, signature verification, refunds
│   ├── storage/     pluggable file storage
│   └── ...
├── dto/          request and response records (views never see entities)
├── security/     AppUser principal, UserDetailsService, login handler, sessions
├── support/      exceptions and small utilities
└── web/
    ├── controller/  Thymeleaf pages
    ├── api/         JSON endpoints under /api
    └── advice/      global model attributes, error handling
```

## Three decisions that shape everything

### 1. A booking holds a zone, not an area

A warehouse's spare square footage is not bookable space. The unit of
allocation is a `warehouse_zone`: a bounded piece of floor with its own
dimensions, clear height, pallet capacity, access path, permitted goods and
price. `SpaceAllocationEngine` answers one question — can *this* zone take
*this* consignment on *these* dates — and returns every reason it cannot.

Checks applied, all hard filters:

| Check | Refusal |
|---|---|
| Zone active | `ZONE_INACTIVE` |
| Usable area ≥ request + 5% handling clearance | `AREA_TOO_SMALL` |
| Load fits between the walls, and shorter side ≥ max(8 ft, 0.55 × √needed area) | `FOOTPRINT_TOO_SMALL` |
| Clear height | `HEIGHT_TOO_LOW` |
| Pallet capacity | `PALLET_CAPACITY_EXCEEDED` |
| Zone (or warehouse) permits the goods | `GOODS_NOT_SUPPORTED` |
| *Zone* has the temperature / humidity control needed; *warehouse* is hazmat certified | three distinct refusals |
| Forklift reachable when the load needs it | `ACCESS_UNSUITABLE` |
| Customer's required facilities present | `FACILITY_MISSING` |
| Stay ≥ owner's minimum | `BELOW_MIN_DURATION` |
| No owner blackout | `OWNER_BLACKOUT` |
| No overlapping holding booking | `ALREADY_BOOKED` |

A high score never overrides a failed filter.

### 2. Double booking is impossible, not unlikely

Three layers, innermost last:

1. `BookingService` re-runs the allocation check at request, at owner approval
   and at payment confirmation. Availability is never trusted from an earlier step.
2. `BookingRepository.lockConflicting` takes a `PESSIMISTIC_WRITE` lock over the
   conflicting rows, so two concurrent requests for one zone serialise.
3. PostgreSQL holds the final word:

```sql
EXCLUDE USING gist (
  zone_id WITH =,
  daterange(start_date, end_date, '[]') WITH &&
) WHERE (status IN ('OWNER_APPROVED','PAYMENT_PENDING','CONFIRMED','COMPLETED'))
```

Statuses that do not hold the zone (`REQUESTED`, `CANCELLED`, `REJECTED`,
`REFUNDED`, `EXPIRED`) are outside the constraint, so several customers may
request the same zone and the owner chooses. The constraint violation is caught
and turned into a readable message rather than a 500.

### 3. Views never receive entities

`spring.jpa.open-in-view` is `false`. Controllers hand Thymeleaf flat records
(`WarehouseCardView` and friends) assembled inside a read transaction. A lazy
association can therefore never be touched during rendering.

## Recommendation scoring

Hard filters run first and decide eligibility. Only surviving candidates are
scored, and the score only ranks them.

| Factor | Weight | Property |
|---|---:|---|
| Location suitability | 25% | `slotspace.scoring.location-weight` |
| Area suitability | 25% | `area-weight` |
| Budget suitability | 20% | `budget-weight` |
| Goods suitability | 15% | `goods-weight` |
| Facilities and security | 10% | `facilities-weight` |
| Rating | 5% | `rating-weight` |

The weights are validated at startup: if they do not sum to 1.0 the
application refuses to start. Every match is shown with its full breakdown.

At most 100 live listings are looked at closely for one request. They are taken
in order of promise (a big enough zone free on those dates, then the city, then
rating), so on a large catalogue the limit drops the hopeless ones.

A signed-in customer's last 20 requests are kept with the answers given, so an
answer can be explained later. The dashboard recommends from the latest one but
matches it again every time: a stored answer is stale once somebody books.

What counts as hard, in `WarehouseMatcher`: everything the allocation engine
checks, for *every* category of goods named, plus temperature control, humidity
control and hazardous certification. Other facilities, the city and the budget
are preferences: they are scored, and a shortfall is written on the card. An
over-budget or out-of-city warehouse can therefore appear, always labelled.

## AI boundaries

- The language model only **extracts structured requirements** from free text
  and nothing else. It is never shown the catalogue, and any goods or
  facility code it returns that the database does not hold is dropped. It never invents a warehouse, a price, an
  availability window or a policy.
- Candidate retrieval and scoring are plain Java over PostgreSQL.
- With no key configured, a deterministic rule-based extractor runs instead and
  every result is tagged `RULE_BASED`, or `RULE_BASED_AFTER_FAILURE` when a
  configured model could not be reached. The tag is shown in the UI. A fallback is
  never presented as a live model result.

## Payments

Three things can report a payment: the browser, the webhook, and a check every
five minutes. All end in `PaymentService.settle`, which locks the booking and acts
once, so their order and number do not matter.

- The browser is a hint. Its claim must carry Razorpay's signature, and the
  charge is then read from Razorpay. Amount and currency must match exactly.
- One open order per booking, enforced by a unique index. Razorpay takes one
  payment per order, so a second tab is not a second charge.
- Money that arrives after a booking has closed is refunded in full, unasked.
- A refund is written down before it is sent and carries our own number, so
  after a lost answer we can ask whether it exists instead of sending another.
- No database transaction is open while Razorpay is being called.
- Every booking status change starts with a row lock. Without it, a cancellation
  and a payment at the same moment can leave a customer charged for nothing.

### Commission and payouts

A booking keeps the commission rate in force when its owner accepted it. What an
owner is due is worked out from payments and refunds whenever it is asked for,
never kept as a running balance. A payout is a record of a bank transfer that an
administrator made: no code here sends money. Recording one locks the owner, so
two administrators cannot pay the same amount twice.

## Security

- BCrypt (strength 12); plaintext passwords are never stored or logged.
- Two filter chains: `/api/**` (401 JSON) and the web chain (redirect to login).
  Under `/api`, only `/api/public/**`, reading, and the signed payment webhook are
  open to visitors.
- Wrong passwords are counted per address and place, per place, and per address
  overall. A try is counted before it is made and given back if it succeeds, so
  simultaneous guesses do not slip through. The overall limit never stops a place
  the person has signed in from before, so guessing cannot lock an owner out.
- Registration, contact, password reset, the AI pages and the public API are
  limited too. The answer is 429 with the time to wait.
- `LaunchChecks` stops the production profile starting with unsafe settings.
- Authorisation at the URL *and* in the service layer; a hidden link is not a control.
- CSRF on by default, cookie-based token, exempt only for the signed payment webhook.
- CSP restricted to `'self'` plus the Razorpay checkout origins. Fonts, Three.js,
  Leaflet and Chart.js are self-hosted, so no third-party script host is allowed.
- Session fixation protection, HTTP-only cookies, `secure` flag via configuration.
- Verification documents are private: served to the owner and administrators only,
  never from the public media path. They are always sent as downloads.
- An upload is judged by its first bytes, not its name. Storage keys are made by
  the application, so a file name never becomes a path.
- Audit log for sign-ins, blocked sign-ins, verification decisions, booking
  transitions, payouts, settings and downloads; writes in
  its own transaction so auditing cannot break the operation it records.

## Running it

One copy of the application, one PostgreSQL. Sessions and the counts of failed
attempts are in that copy's memory. Background work (unpaid approvals lapsing,
stays completing, unfinished refunds and payments being asked about again) runs
in the application every five minutes. All of it takes the same row locks as the
pages do, so it is safe to repeat.

Lists are read a page at a time. With 5,000 warehouses, 20,000 zones and 40,000
bookings on a four-core machine, most pages answered in under 0.2 seconds, the
administrator's overview in about 0.4 and the matchmaker in about 0.6.

## What the platform does not claim

- It does not provide escrow. Funds are not held in a regulated escrow account.
- GPS metadata, photographs and documents are supporting evidence for a human
  verifier, not proof of property identity. Duplicate image hashes are flagged
  for review, never auto-rejected.
- Coordinates are `APPROXIMATE` until an administrator confirms them.
