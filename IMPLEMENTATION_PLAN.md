# SlotSpace — implementation plan

Phases are ordered by dependency. Each one ends with the build green, its tests
passing and [PROJECT_STATUS.md](PROJECT_STATUS.md) updated.

| # | Phase | Depends on | State |
|---|---|---|---|
| 1 | Foundations: build, schema, security, design system | — | **Done** |
| 2 | Public website: landing, 3D hero, static pages, explore, detail | 1 | **Partial** |
| 3 | Owner: warehouse CRUD, zones, media, availability | 1 | Not started |
| 4 | Customer marketplace: search, filters, sorting, map, saved, compare | 2, 3 | **Done** |
| 5 | Booking and allocation | 3 | **Partial** (services done, UI not) |
| 6 | AI: extraction, scoring, matchmaker, assistant | 4, 5 | Built; not yet tried with a real model |
| 7 | 3D: zone viewer, selection, owner layout editor | 3 | **Partial** (scene builder done) |
| 8 | Payments, verification, reviews, disputes, audit | 5 | Partial: payouts outstanding |
| 9 | Admin dashboards and analytics | 3–8 | Partial: overview, users, audit log and owner analytics done |
| 10 | QA, performance, security pass, deployment | all | Not started |

## Next actions, in order

1. **Static public pages** — About, How it works, Pricing, Contact, FAQ,
   Privacy, Terms. These routes currently return 500 because the templates are
   missing; that is the most visible defect right now.
2. **Auth pages** — login, register (customer and owner), forgot and reset
   password. Nothing role-specific can be demonstrated until these exist.
3. **Explore** — the 26 filters and 6 sort orders, server-side, paged, over a
   JPA `Specification`; list and map views.
4. **Warehouse detail** — gallery, facilities, zones, availability calendar,
   reviews, 3D zone viewer, booking entry point.
5. **Owner warehouse and zone management**, including the layout editor.
6. **Booking pages** on top of the finished `BookingService`.
7. **AI matchmaker and assistant** on top of the finished scoring contract.
8. **Payments**, then **admin**, then **analytics**.
9. **Integration tests** for the three journeys, then the QA sweep.

## Sequencing notes

- The allocation engine and booking state machine were built before any booking
  UI on purpose: they are the platform's correctness core and are easier to test
  without a web layer. Both are done and covered.
- The 3D scene builder is shared between the hero, the customer zone viewer and
  the owner layout preview, so it was written once, first.
- Payments come after bookings and before admin, because refund handling is part
  of the dispute workflow an administrator uses.
