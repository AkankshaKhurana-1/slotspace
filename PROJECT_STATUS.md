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
| Reset by email | Done, **not tried with a real mail server** | Sent in the background to a stand-in server; the link uses the configured address, never the request's |
| Honest email behaviour | Done | With no SMTP the page says that nothing was sent. The link goes to the log, and on the page only with `SLOTSPACE_SHOW_RESET_LINK=true` |
| Profile (`/profile`) | Done | Details, business details for owners, password, and signing out elsewhere. A new password or a reset ends every other session |

A change of company name or GST number by an owner with a live listing is applied
at once, logged with the old and new values, and sent to every administrator. The
listing stays live. The list of signed-in sessions is held in one server's memory;
running several needs a shared session store.

## Phase 3 — Warehouse management (owner) · **Done**

| Item | Status | Evidence |
|---|---|---|
| Owner dashboard | Done | Real counts: 2 warehouses, 7 zones, 0% occupied today, ₹0 confirmed — each read from bookings and zones, none hardcoded |
| Warehouse list with status and occupancy | Done | Live and Awaiting review both shown |
| Warehouse create / edit | Done | Created a listing end to end; area and PIN validation refuse bad input |
| Zone editor with a draggable floor plan | Done | Two zones added, dragged, saved; see Phase 5 below |
| Submit for verification | Done | Moves to PENDING_VERIFICATION and notifies administrators |
| Photo and document upload | Done | See Phase 8. Local disk and S3 both driven end to end; S3 against a local stand-in, not AWS |

## Phase 3b — Bookings, end to end · **Done**

| Item | Status | Evidence |
|---|---|---|
| Request a zone | Done | SS-26GL-JX7N created: 900 sq ft, 61 days, ₹29,279.98 — the rate × area × days, not a guess |
| Owner accepts or declines | Done | Approving moved it to OWNER_APPROVED and recorded the note and the transition |
| Double booking refused through the web | Done | A second customer asking for the held zone over overlapping dates is told "Another booking already holds this zone for part of your dates" and no row is written |
| Non-overlapping dates still accepted | Done | The same zone booked for a later window succeeded |
| Each side sees only its own | Done | The owner sees the customer's name; the customer never sees another customer |
| Booking history | Done | REQUESTED → OWNER_APPROVED recorded with actor and note |

## Phase 3c — the owner's warehouse and zone editor · **Done**

An owner can now create a listing, divide it into bookable zones, arrange those
zones on a floor plan and submit the result for verification.

**Routes** (`OwnerWarehouseController`, all under `/owner/warehouses`)

| Route | What it does |
| --- | --- |
| `GET /new`, `GET /{warehouseId}/edit` | the building's details |
| `POST /save` | creates or updates it |
| `GET /{warehouseId}/zones` | the plan, the zone table and the zone form |
| `GET /{warehouseId}/zones/{zoneId}/edit` | that zone loaded into the form |
| `POST /{warehouseId}/zones` | creates or updates a zone |
| `POST /{warehouseId}/zones/{zoneId}/delete` | removes an uncommitted zone |
| `POST /{warehouseId}/layout` | saves the dragged positions |
| `POST /{warehouseId}/submit` | sends the listing for verification |

**The floor plan** is an SVG in the warehouse's own feet, so what the owner
arranges is exactly what the customer's plan and 3D view draw. Zones are
dragged with a pointer or nudged with the arrow keys (shift moves five feet at
a time), positions are clamped inside the shell, and the save button stays
disabled until something actually moves. The same `warehouse-scene.js` module
powers a 3D preview of the arrangement, started through
`window.slotspace.startZone3D`.

**Refusals, each verified against the running application**

| Attempt | Outcome |
| --- | --- |
| Usable area above the total area | refused, field error |
| Usable area above length × width | refused, field error |
| A zone code already used in that warehouse | refused, case-insensitively |
| Shrinking a zone below a booking that holds it | refused, naming the 900 sq ft already committed |
| Deleting a zone with a live booking | refused, suggests marking it inactive |
| Submitting with no zones | refused: a warehouse is booked by the zone |
| Submitting with no coordinates | refused |
| Another owner opening the listing | 404, which does not confirm it exists |

**Two rules worth stating plainly.** Editing a *verified* listing sends it back
to `PENDING_VERIFICATION`, because the verified badge has to describe what is on
the page now — this was verified end to end. And coordinates an owner types or
drops a pin on are stored as `APPROXIMATE`; only an administrator checking them
against the documents makes them verified. Nothing in this phase upgrades that.

**Bug found and fixed while testing.** Spring MVC binds URI template variables
into `@ModelAttribute` objects, so a path variable named `id` was landing in
`ZoneForm.id` and every zone POST was read as an edit of a non-existent zone
(`Zone 5 was not found`). The path variable is now `warehouseId`.

## Phase 3d — Availability, pausing and the booking list · **Done**

| Item | Status | Evidence |
|---|---|---|
| Closing dates | Done | One zone or all, up to 24 months ahead, with a private reason. All or nothing: a booking in the way is named. Takes the same zone lock as accepting a request; 12 simultaneous attempts never let both through |
| Availability calendar | Done | A month of zones by day, for the owner and on the public listing. Visitors see booked, requested or closed, never who or why |
| Pause and put back on sale | Done | No second review if nothing verified has changed; a change while paused needs one. Bookings stand |
| Delete a listing | Done | Only if it was never booked and no administrator closed it. Its files go too |
| Booking list | Done | Search, warehouse, and a count beside each group of statuses, for owners and customers |
| Messages with an answer | Done | Optional when accepting or declining |
| Address after a listing comes off sale | Done | A customer with a confirmed booking keeps the page, marked as not on sale |

## Phase 4 — Customer marketplace · **Partial**

| Item | Status | Evidence |
|---|---|---|
| Customer dashboard | Done | Bookings, saved count, notifications, recent searches |
| Saved warehouses | Done | Toggle and list |
| Comparison (`/compare`) | Done | Up to four side by side, checked for an area, dates and goods by the allocation engine; same price as the listing page. 98 browser checks with the profile |
| Saving a warehouse | Done | From its page or a comparison. The Saved page existed before, but nothing on the site could add to it |

## Phase 5 — Booking and allocation · **Done**

| Item | Status | Notes |
|---|---|---|
| Space allocation engine | Done | 19 unit tests; area + clearance, footprint, height, pallets, goods, climate, hazmat, access, facilities, min duration, blackouts, conflicts |
| Booking state machine | Done | 10 unit tests; terminal states final, no skipping approval or payment |
| Booking service (request → approve → pay → confirm → complete/cancel) | Done | Availability re-proved at every step that starts or keeps a hold |
| Concurrency: row lock + DB constraint | Done | `lockConflicting` pessimistic write lock; constraint violation mapped to a readable message |
| Booking web pages | Done | Request, list and detail pages for both sides (Phase 3b) |

## Phase 6 — AI · **Built, waiting for a real model to try**

| Item | Status | Evidence |
|---|---|---|
| Rule-based requirement reader | Done | 14 unit tests; labelled "Local rules" everywhere it is used |
| Language-model reader (Spring AI) | Built, **not tried with a real model** | Run against a local stand-in for the provider: invented codes dropped, no catalogue data in the request, a failing provider falls back within about a second and says so. No API key has been available, so prompt quality is unproven |
| Scoring engine | Done | 12 unit tests; removing the eligibility filter makes two of them fail |
| Matchmaker page and correction form | Done | Driven in a browser at desktop and phone widths, no console errors |
| Handoff to a booking request | Done | Zone, area and dates carry over; both pages quote the same total |
| Storage assistant (`/assistant`) | Done, **not tried with a real model** | Recommends, compares, answers on goods, facilities, free dates, prices, the customer's own bookings and policy. 57 browser checks, with no model and with a stand-in that lies, breaks and hangs |

**A model never writes an answer.** It may only pick a topic, listed warehouses
and help articles from closed lists; Java then looks the facts up and writes the
reply. That is the safeguard against invented prices, dates and policies. The
cost is that replies are plain rather than chatty. With no model, keywords do the
picking, and every reply says which it was.

**One source for policy.** `help/articles.yml` feeds both the FAQ page and the
assistant, with hours and limits filled in from the running settings. Edit it
there. Conversations live in the session and are not stored.

**Climate control now belongs to the zone (migration V3).** It was recorded per
building, so frozen goods could be offered an ambient hall in a cold store, by
the matchmaker and by booking alike. Existing zones start as *not* controlled:
owners of cooled zones must tick it in the zone editor.

**Engine change that affects every page.** The footprint check used to require a
square of the requested area to fit, which refused 2,000 sq ft in a 60 × 40 ft
bay. It now requires the load to fit between the walls and the bay not to be a
corridor (`MIN_ASPECT` 0.55, `MIN_WORKABLE_WIDTH_FT` 8). Those two numbers are
judgement calls and worth reviewing with someone who runs a warehouse.

## Phase 7 — 3D warehouse system · **Partial**
Done: the shared scene builder (floor, shell, racking, pallets, dock doors, zone
patches, resource disposal, resize, WebGL fallback), the landing hero, the
customer's interactive zone picker, and the owner's 2D drag editor with a 3D
preview of the same arrangement. Outstanding: nothing in the brief requires full
3D drag-and-drop, which the brief itself allows to be a 2D editor beside a 3D
preview — that is what is built.

## Phase 8 — Payments and trust · **Partial**

| Item | Status | Evidence |
|---|---|---|
| Listing verification by an administrator | Done | `/admin/verification`: queue, review page, five decisions, history. 19 unit tests, and the whole loop driven in a browser as administrator, owner, customer and visitor |
| Notifications page (`/notifications`) | Done | The bell led nowhere before; decisions and contact messages are read here |
| Paying for a booking | Built, **not tried with real Razorpay** | 58 browser and API checks against a stand-in that signs as Razorpay does: forged claims, replayed and lost webhooks, wrong amounts, outages, late money. No keys have been available, and `checkout.js` itself has never loaded here |
| Refunds (`/admin/refunds`) | Built, same caveat | Full, partial and none; the published terms are enforced; failed ones can be retried |
| Unpaid approvals lapse; finished stays complete | Done | Checked every five minutes. Neither happened before |
| Owner payouts and commission | **Not started** | Money stays in the platform's Razorpay account. The commission rate is undecided |
| Reviews | Done | One per finished stay; owners answer or report but cannot remove; administrators take down with a reason. Ratings are recounted under a lock, so simultaneous reviews all count |
| Disputes | Done | Either side, until 30 days after the stay. Shared conversation with private evidence files, administrators' own notes, and a decision that can return money without cancelling the booking |
| Audit log screen | Done | `/admin/audit`, by date, area, person, booking or warehouse. Viewing it is not itself recorded, and neither is ordinary browsing by administrators |

**How a listing goes live.** Only by an administrator approving one that is
waiting. Every decision needs a written note, is refused if the owner changed
the listing after the page was opened, and is saved together with its audit
entry or not at all. Approving does not confirm the map position; that is a
separate tick. Reject and suspend cannot be undone by the owner resubmitting.

**What sends a live listing back for review.** Any change to what was verified:
the building's details, a new zone, or a zone's size, climate or goods. Price,
minimum stay, availability and floor-plan positions stay the owner's to change.

**What approval requires.** At least one photo and one document an administrator
has accepted, and no document left flagged. This is what the public Terms and
FAQ say "verified" means. The three seeded live listings predate the rule.

**Photos.** Decoded and re-encoded, never copied, so GPS, camera details and
anything appended are gone from the public file. Where and when the camera
claimed it was is kept for the owner and administrators. A photo added to a live
listing waits, unseen by customers, until an administrator publishes it.

**Documents.** Stored exactly as sent, readable only by the owner and
administrators, always as a download. Each administrator opening one is
recorded. Not scanned for viruses.

## Phase 9 — Admin and analytics · **Partial**

| Item | Status | Evidence |
|---|---|---|
| Administrator overview (`/admin`) | Done | What is waiting, money, bookings, accounts, space booked ahead, and cities. Every figure was compared with a separate count over data planted around Indian month ends |
| Charts | Done | Drawn from the table under each one, which still works if the chart library does not load |
| Users (`/admin/users`) | Done | Search, filters, account page, suspend, reactivate, sign out everywhere, change a sign-in address. 67 browser checks |
| Owner analytics (`/owner/analytics`) | Done | Space booked, the next 12 weeks, money, requests, outcomes and zones, for one warehouse or all, over 3 to 24 months. Every figure was compared with a separate day-by-day count. 100 browser checks |
| Administrators' booking list, categories, reports, settings | **Not started** | |

**What suspending does.** In one step: every session ends, live listings are
hidden, and requests nobody has paid for are withdrawn, with both sides told but
not why. Paid bookings stay, and the administrator is shown them to decide. The
person reads the reason when they sign in with the right password; a wrong one
gets the same answer as an unknown address. A pending listing cannot be approved
while its owner is suspended. An administrator cannot suspend themselves, and two
cannot suspend each other at the same moment.

**What reactivating does.** Listings taken down with the account return to the
review queue, not to live. One suspended for its own reason stays suspended.
Withdrawn requests stay withdrawn.

**Changing an address** hands the account to whoever reads the new inbox, so it
takes the administrator's own password, ends every session and open reset link,
and is recorded with both addresses.

Test and real payments are never added together, and test money is labelled as
such. "Collected" is what customers paid, not what the platform earned.

**How an owner's figures are counted.** By zone and by day. A zone counts from
the day it was added, or first booked if that is earlier. A day both booked and
closed counts as booked. Zones switched off are left out of the shares because
the date they were switched off is not recorded. Conversion leaves out requests
still waiting for an answer or for payment. Money is what customers paid less
refunds, before any commission; nothing is paid out to owners yet. Page views
are not recorded, so none are shown.

The owner's dashboard shows the same money figure. It used to add up booking
prices, whether or not refunds had been made.

## Phase 10 — Final QA and deployment · **Not started**

---

## Verified by running, not assumed

- Flyway migrates an empty database to the latest version and Hibernate validates every entity against it.
- The exclusion constraint rejects an overlapping confirmed booking, allows a
  cancelled one on the same dates, and allows an adjacent one.
- 212 unit tests pass (`mvn test`).
- `GET /` returns 200 with real seeded data and no browser console errors.
- `/actuator/health` is UP.
- The owner's editor was driven in a real browser: a zone dragged 160 px across
  the plan wrote `translate(40.9,24)` and the matching hidden fields, arrow keys
  nudged it a foot at a time, the 3D preview produced a canvas, and the console
  stayed clean.
- Each refusal in the editor was triggered against the running application
  rather than reasoned about; the table in Phase 3c lists what each one said.

## Known gaps and limitations

- Payouts, and the administrators' booking list, categories, reports and settings, are not built yet; see the phase tables above.
- Times are shown in Indian time for everyone.
- Nothing slows down repeated wrong passwords yet, at sign-in or on the profile page. Needed before launch.
- An email address can only be changed by an administrator, under Users.
- With demonstration data off there is no way to create the first administrator except in the database. Needed before launch.
- No LLM key is configured, so AI features will use the labelled local fallback.
- No Razorpay keys have been available, so payments have only met a stand-in. Nothing is simulated in the application itself.
- No SMTP, so notifications are in-app only and nothing claims an email was sent.
- Warehouse coordinates in the seed are real city centres stored as `APPROXIMATE`.
  They are not surveyed addresses and are not presented as such.
