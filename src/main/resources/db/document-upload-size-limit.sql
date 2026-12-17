ALTER TABLE documents
	DROP CONSTRAINT chk_documents_size_bytes,
	ADD CONSTRAINT chk_documents_size_bytes
		CHECK (size_bytes > 0 AND size_bytes <= 52428800);
