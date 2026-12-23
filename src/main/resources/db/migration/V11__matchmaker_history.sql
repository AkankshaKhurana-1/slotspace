-- Who read a request: a model, the local rules, or the customer's own entries.
-- A fallback must stay recognisable as one in the stored record too.
ALTER TABLE recommendation_requests DROP CONSTRAINT ck_rec_source;
UPDATE recommendation_requests SET extraction_source = CASE extraction_source WHEN 'LLM' THEN 'LANGUAGE_MODEL' ELSE 'RULE_BASED' END;
ALTER TABLE recommendation_requests ALTER COLUMN extraction_source SET DEFAULT 'RULE_BASED';
ALTER TABLE recommendation_requests ADD CONSTRAINT ck_rec_source
    CHECK (extraction_source IN ('LANGUAGE_MODEL', 'RULE_BASED', 'RULE_BASED_AFTER_FAILURE', 'CUSTOMER_EDITED'));
