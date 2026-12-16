BEGIN;

ALTER TABLE majors DROP CONSTRAINT IF EXISTS uq_majors_name;
CREATE UNIQUE INDEX IF NOT EXISTS uq_majors_name ON majors (LOWER(BTRIM(major_name)));

ALTER TABLE education_systems DROP CONSTRAINT IF EXISTS uq_education_systems_name;
CREATE UNIQUE INDEX IF NOT EXISTS uq_education_systems_name ON education_systems (LOWER(BTRIM(education_system_name)));

ALTER TABLE cohorts DROP CONSTRAINT IF EXISTS uq_cohorts_name;
CREATE UNIQUE INDEX IF NOT EXISTS uq_cohorts_name ON cohorts (LOWER(BTRIM(cohort_name)));

ALTER TABLE departments DROP CONSTRAINT IF EXISTS uq_departments_name;
CREATE UNIQUE INDEX IF NOT EXISTS uq_departments_name ON departments (LOWER(BTRIM(department_name)));

COMMIT;
