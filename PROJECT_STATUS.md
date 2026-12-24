# SlotSpace — project status

_Updated: 2026-12-24. Every phase is built. Keep this file current; work resumes from it._

## How to read this

Status is **Done** (built, runs, verified) unless it says otherwise. Nothing is marked Done on the strength of compiling
alone — it has been exercised against the running application or a test.

---

## Phase 1 — Foundations · **Done**

| Item | Status | Evidence |
|---|---|---|
| Maven project, Java 21, Spring Boot 3.5.16 | Done | `mvn compile` clean |
| PostgreSQL 16 + Flyway | Done | V1 to V11 applied |
| Baseline schema, 25 tables | Done | Hibernate `ddl-auto: validate` passes against all 23 entities |
| Zone double-booking prevented in the database | Done | `excl_zone_overlap` GiST exclusion constraint; rejection proven by direct SQL |
| Spring Security, 3 roles, BCrypt(12) | Done | App boots with both filter chains; static paths public, role paths guarded |
| Typed configuration + startup validation | Done | Scoring weights must sum to 1.0 or the app refuses to start |
| Demonstration seed data | Done | 6 users, 4 warehouses, 14 zones loaded into an empty database |
| Design system (CSS) | Done | `slotspace.css` + `layout.css`, light and dark surfaces, reduced-motion respected |
| Bootstrap 5 | Done | Underneath the design system in its own layer: grid, menus, FAQ, confirmation box. All 118 pages compared before and after at two widths. 21 browser checks by mouse, keyboard and phone |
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

## Phase 4 — Customer marketplace · **Done**

| Item | Status | Evidence |
|---|---|---|
| Customer dashboard | Done | Quick search, recommendations from the last matchmaker request (matched again against what is free), bookings, saved warehouses, notifications, recent searches, details |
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

## Phase 7 — 3D warehouse system · **Done**
Done: the shared scene builder (floor, shell, racking, pallets, dock doors, zone
patches, resource disposal, resize, WebGL fallback), the landing hero, the
customer's interactive zone picker, and the owner's 2D drag editor with a 3D
preview of the same arrangement. Zones are dragged on the 2D plan, not in 3D,
which the brief allows.

## Phase 8 — Payments and trust · **Done, not tried with real Razorpay**

| Item | Status | Evidence |
|---|---|---|
| Listing verification by an administrator | Done | `/admin/verification`: queue, review page, five decisions, history. 19 unit tests, and the whole loop driven in a browser as administrator, owner, customer and visitor |
| Notifications page (`/notifications`) | Done | The bell led nowhere before; decisions and contact messages are read here |
| Paying for a booking | Built, **no payment made with real Razorpay** (no key). Its service answers and its script loads on the pay page; a wrong key is refused and reported as such | 58 browser and API checks against a stand-in that signs as Razorpay does: forged claims, replayed and lost webhooks, wrong amounts, outages, late money. No keys have been available, and `checkout.js` itself has never loaded here |
| Refunds (`/admin/refunds`) | Built, same caveat | Full, partial and none; the published terms are enforced; failed ones can be retried |
| Unpaid approvals lapse; finished stays complete | Done | Checked every five minutes. Neither happened before |
| Commission and owner payouts (`/admin/payouts`, `/owner/earnings`) | Done, as a record | The application works out what each owner is due; an administrator makes the bank transfer and records it. 28 browser checks with stand-in live payments |
| Reviews | Done | One per finished stay; owners answer or report but cannot remove; administrators take down with a reason. Ratings are recounted under a lock, so simultaneous reviews all count |
| Disputes | Done | Either side, until 30 days after the stay. Shared conversation with private evidence files, administrators' own notes, and a decision that can return money without cancelling the booking |
| Audit log screen | Done | `/admin/audit`, by date, area, person, booking or warehouse. Viewing it is not itself recorded, and neither is ordinary browsing by administrators |

**Commission and payouts.** An administrator sets the commission (none to start
with). A booking keeps the rate in force when it was accepted. An owner's share
is due once the stay is over, the 30 days for opening a dispute have passed, no
dispute is open and no refund is unfinished. **The application sends no money**
and stores no bank details. It refuses to record more than is due, the same bank
reference twice, or anything at all while payments are in test mode. A wrong
entry is cancelled with a reason, never deleted. A refund after a payout leaves a
negative balance that comes off the next one. GST on commission and tax deducted
at source are not worked out: ask an accountant before taking real money.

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

## Phase 9 — Admin and analytics · **Done**

| Item | Status | Evidence |
|---|---|---|
| Administrator overview (`/admin`) | Done | What is waiting, money, bookings, accounts, space booked ahead, and cities. Every figure was compared with a separate count over data planted around Indian month ends |
| Charts | Done | Drawn from the table under each one, which still works if the chart library does not load |
| Users (`/admin/users`) | Done | Search, filters, account page, suspend, reactivate, sign out everywhere, change a sign-in address. 67 browser checks |
| Owner analytics (`/owner/analytics`) | Done | Space booked, the next 12 weeks, money, requests, outcomes and zones, for one warehouse or all, over 3 to 24 months. Every figure was compared with a separate day-by-day count. 100 browser checks |
| Bookings (`/admin/bookings`) and listing search | Done | Every booking by text, dates and status; listings in any status by name, place or owner. 87 browser checks cover this row and the next four |
| Goods and facilities (`/admin/catalogue`) | Done | Add, rename, retire, bring back. A listing keeps a retired entry through later edits |
| Reports and downloads (`/admin/reports`) | Done | New accounts, listings by city and kind, review decisions and times. Three spreadsheet files; each download is on the audit log, and names cannot run as formulas |
| Settings (`/admin/settings`) | Done | Free cancellation, time to pay, longest booking, commission. Bookings already made keep their terms |
| Activity to check (`/admin/activity`) | Done | Stopped sign-ins, space held and not paid for, repeated disputes, one file or phone under two accounts. Reasons to look, never verdicts, and nothing acts by itself |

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
refunds, before any commission; what an owner is due is under Earnings. Page views
are not recorded, so none are shown.

The owner's dashboard shows the same money figure. It used to add up booking
prices, whether or not refunds had been made.

## Phase 10a — Ready for strangers · **Done**

| Item | Evidence |
|---|---|
| Wrong passwords are slowed down | Five tries for one address from one place, then 15 minutes. Wider limits per place and per address. A try is counted before it is made, so twelve at once are twelve. 31 checks |
| Nobody can lock an owner out | Guessing from many places stops new places only; one the person has signed in from before still works |
| Forms and AI pages are limited | Register, forgotten password, contact, matchmaker, assistant, password checks. Answered with 429 and how long to wait |
| First administrator | From `SLOTSPACE_ADMIN_EMAIL` and `SLOTSPACE_ADMIN_PASSWORD`, read only while there is none |
| Production profile | Will not start with a guessable database password, demonstration data or accounts, reset links on screen, plain cookies or a non-HTTPS address. Lists everything wrong at once |

The counts are kept in memory: a restart forgets them, and two servers would each
keep their own.

## Phase 10 — Tests, public API, performance, deployment · **Done**

| Item | Evidence |
|---|---|
| Tests in the repository | 241 unit tests (`mvn test`) and 84 that drive the whole application against PostgreSQL (`mvn verify`), including the owner's and customer's journeys, twelve simultaneous attempts on one zone, forged payments and who may open what |
| Continuous integration | GitHub runs `mvn verify` and builds the container on every push |
| Public API | `/api/public/**`, read-only and documented at `/swagger-ui.html` |
| Every page crawled | 126 page views as visitor, customer, owner and administrator, at three widths: no broken link, script error, sideways scrolling or WCAG 2.1 AA fault that the axe checker can find |
| Load | 5,000 warehouses, 20,000 zones and 40,000 bookings. Found and fixed: landing page 1.1 s to under 0.1 s, administrator's overview 2.8 s to 0.4 s |
| Deployment | `Dockerfile`, `compose.yaml` with Caddy for HTTPS, backup and restore scripts. The stack was started from nothing here, and a backup restored: 18 checks |

Faults found by this phase and fixed: a blank state or PIN code crashed the
warehouse form; empty lines in `.env` stopped the production application from
starting; the matchmaker looked at an arbitrary 200 listings, so on a large
catalogue it could miss the only one that fitted; "Active bookings" on the
customer's dashboard counted only the latest five; blue text was slightly too
pale on light backgrounds.

---

## Verified by running, not assumed

- Flyway migrates an empty database to the latest version and Hibernate validates every entity against it.
- The exclusion constraint rejects an overlapping confirmed booking, allows a
  cancelled one on the same dates, and allows an adjacent one.
- More than 750 checks in a real browser cover the features above, against the running
  application and stand-ins for Razorpay, S3, the mail server and the model. Those
  scripts are not in the repository.
- Each refusal in the owner's editor was triggered against the running application;
  the table in Phase 3c lists what each one said.

## Known gaps and limitations

**Never tried with the real thing**, because no keys were available: a language
model, Razorpay (including its checkout window), Amazon S3, a mail server. Each
has met a stand-in that behaves, lies and breaks. Map tiles were blocked where
this was built, so the maps were seen without their background.

**Left out on purpose**

- The application sends no money to owners. It records transfers made by hand.
- No escrow. Funds are not held in a regulated account and nothing says they are.
- GST and tax deducted at source are not worked out.

**Limits**

- One copy at a time: sessions and attempt counts are in memory.
- An email address is checked for its form, not confirmed by a message. Only an
  administrator can change one.
- Email carries password resets and account notices. Bookings are in-app only.
- Owners' documents are not scanned for viruses.
- The assistant recognises the names of 500 listings and considers 200 when asked
  to list them.
- Times are Indian time for everyone. The interface is in English.
- The terms and privacy pages describe the software. No lawyer has read them.
- Warehouse coordinates in the demonstration data are real city centres stored as
  `APPROXIMATE`. They are not surveyed addresses and are not presented as such.
