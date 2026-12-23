-- Unpaid approvals hold a zone, so they need an end. Null means no deadline has
-- been given yet, which is the case for as long as payments are switched off.
ALTER TABLE bookings
    ADD COLUMN pay_by          TIMESTAMPTZ,
    ADD COLUMN full_refund_due BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE payments ADD COLUMN paid_at TIMESTAMPTZ;
-- Set when a refund request is about to be sent, so two workers never both send it.
ALTER TABLE refunds ADD COLUMN attempted_at TIMESTAMPTZ;

-- One order per booking at a time: a second tab must not be a second charge.
CREATE UNIQUE INDEX uk_payment_open ON payments (booking_id) WHERE status IN ('CREATED', 'PENDING', 'PAID');
CREATE UNIQUE INDEX uk_payment_provider_payment ON payments (provider, provider_payment_id);
CREATE UNIQUE INDEX uk_refund_live ON refunds (payment_id) WHERE status IN ('PENDING', 'PROCESSED');
CREATE UNIQUE INDEX uk_refund_provider ON refunds (provider_refund_id);
CREATE INDEX idx_booking_unpaid ON bookings (pay_by) WHERE status IN ('OWNER_APPROVED', 'PAYMENT_PENDING');

-- Booking notices pointed at the numeric id; the pages are addressed by reference.
UPDATE notifications n SET link = '/bookings/' || b.reference
  FROM bookings b
 WHERE n.link IN ('/bookings/' || b.id, '/owner/bookings/' || b.id);
