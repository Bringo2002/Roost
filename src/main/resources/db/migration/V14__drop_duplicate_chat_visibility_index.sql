-- V14: Drop the redundant chat_visibility index added by V12.
--
-- chat_visibility has UNIQUE (user_id, partner_id), and PostgreSQL backs
-- every unique constraint with its own index on exactly those columns.
-- V12 also created idx_chat_visibility_user_partner on the same columns, so
-- every write to the table maintained two identical indexes.
--
-- The drop only happens when the table really has a unique constraint, so a
-- database without one (it should not exist, since the entity declares it)
-- keeps its lookup index. Safe to run repeatedly.

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'chat_visibility'::regclass AND contype = 'u'
    ) THEN
        DROP INDEX IF EXISTS idx_chat_visibility_user_partner;
    END IF;
END $$;
