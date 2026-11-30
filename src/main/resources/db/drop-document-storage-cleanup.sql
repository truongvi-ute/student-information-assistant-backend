-- Run after the old cleanup worker has drained the queue and old instances have stopped.
DO $$
BEGIN
    IF to_regclass('document_storage_cleanup') IS NOT NULL THEN
        LOCK TABLE document_storage_cleanup IN ACCESS EXCLUSIVE MODE;
        IF EXISTS (SELECT 1 FROM document_storage_cleanup) THEN
            RAISE EXCEPTION 'Draft files still await cleanup. Drain the queue before dropping it.';
        END IF;
        DROP TABLE document_storage_cleanup;
    END IF;
END;
$$;
