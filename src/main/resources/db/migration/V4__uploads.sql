-- Photographs added to a listing that is already live wait for an administrator
-- before customers see them, so the verified badge cannot be kept while the
-- pictures under it are swapped.
ALTER TABLE warehouse_media
    ADD COLUMN approved     BOOLEAN NOT NULL DEFAULT FALSE,
    -- Where and when the camera said it was. Removed from the public file and
    -- shown to the owner and administrators only; trivially forged, so it is a
    -- question to ask and never an answer.
    ADD COLUMN captured_lat NUMERIC(10,7),
    ADD COLUMN captured_lng NUMERIC(10,7),
    ADD COLUMN captured_at  TIMESTAMPTZ;

UPDATE warehouse_media SET approved = TRUE
 WHERE warehouse_id IN (SELECT id FROM warehouses WHERE status = 'VERIFIED');

CREATE UNIQUE INDEX uk_media_key ON warehouse_media (storage_key);

ALTER TABLE warehouse_documents ADD COLUMN content_hash VARCHAR(128);
CREATE UNIQUE INDEX uk_doc_key ON warehouse_documents (storage_key);
CREATE INDEX idx_doc_hash ON warehouse_documents (content_hash);
