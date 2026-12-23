-- When money actually went back, which is not when the refund was decided.
ALTER TABLE refunds ADD COLUMN processed_at TIMESTAMPTZ;
UPDATE refunds SET processed_at = updated_at WHERE status = 'PROCESSED';

CREATE INDEX idx_audit_time ON audit_logs (created_at DESC, id DESC);
CREATE INDEX idx_pay_paid ON payments (paid_at) WHERE paid_at IS NOT NULL;
