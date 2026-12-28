-- V23: let a property document exist without an authority claim.
--
-- V6 made the rule "an identity document has no claim, every other document
-- has one". Listings now refer to their ownership documents directly
-- (private-doc:<id>), so a property document is saved with no claim and the
-- database refused every one of them. Keep the half of the rule that protects
-- identity documents, and drop the half that demanded a claim.
--
-- Every row that passed the old rule passes this one, so adding it cannot fail
-- on existing data. Does not touch V6, which Flyway has already checksummed.
ALTER TABLE verification_document DROP CONSTRAINT IF EXISTS ck_verification_document_scope;

ALTER TABLE verification_document ADD CONSTRAINT ck_verification_document_scope
    CHECK (doc_type NOT IN ('NATIONAL_ID_FRONT', 'NATIONAL_ID_BACK', 'PASSPORT') OR claim_id IS NULL);
