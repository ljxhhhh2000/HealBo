-- General documents have a NULL department. Keep them in one unique scope.
ALTER TABLE knowledge_document
  DROP INDEX uk_knowledge_source_version,
  ADD COLUMN version_scope BIGINT GENERATED ALWAYS AS (COALESCE(department_id, 0)) STORED,
  ADD CONSTRAINT uk_knowledge_source_version UNIQUE (source_name, version_scope, version);
