# SlotSpace — implementation plan

The phases, in the order their dependencies allowed. Each ended with the build
green and its tests passing. [PROJECT_STATUS.md](PROJECT_STATUS.md) holds the
evidence.

| # | Phase | State |
|---|---|---|
| 1 | Foundations: build, schema, security, design system | Done |
| 2 | Public website: landing, 3D hero, information pages, accounts | Done |
| 3 | Owner: warehouses, zones, photos and documents, availability | Done |
| 4 | Customer marketplace: search, filters, map, saved, compare, dashboard | Done |
| 5 | Booking and physical allocation | Done |
| 6 | AI: requirement reading, scoring, matchmaker, assistant | Done; no real model tried |
| 7 | 3D: zone viewer, selection, owner's layout editor | Done |
| 8 | Payments, refunds, verification, reviews, disputes, commission | Done; no real Razorpay tried |
| 9 | Administration, reports and analytics | Done |
| 10 | Security limits, tests, public API, performance, deployment | Done |

## To do once there are accounts to do it with

1. **A language model.** Set the key, then try twenty real requests in the
   matchmaker, some vague and some in mixed Hindi and English. The prompt has
   never met a real model.
2. **Razorpay test keys.** One booking through to payment, one failed card, one
   refund, and the webhook from a public address.
3. **A mail server.** One password reset, checking that it is not filed as spam.
4. **S3**, if it is used: one photo and one document up, viewed and removed.

## What could come next

Nothing here was asked for in the brief or is needed to run one server.

- Confirming a new address by email. The address is only checked for its form.
- Bookings by email as well as inside the application.
- A shared session store, so that several copies can run at once.
- Virus scanning of owners' documents.
- GST invoices, once an accountant has settled how they should read.
- Sending payouts through a provider instead of recording transfers by hand.
- More than one language.

## Why this order

- The allocation engine and the booking states came before any booking page. They
  are what must never be wrong, and are easiest to test without a web layer.
- The 3D scene is shared by the landing page, the customer's zone picker and the
  owner's layout, so it was written once, early.
- Payments came before administration, because an administrator settling a dispute
  may have to return money.
