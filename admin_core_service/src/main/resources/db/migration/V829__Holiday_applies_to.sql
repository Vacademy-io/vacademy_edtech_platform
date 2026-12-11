-- Who a holiday is for: EVERYONE, STUDENTS (no classes, staff work) or STAFF (staff off, classes run).
-- Every holiday so far was entered for staff and closes the institute.
ALTER TABLE hr_holiday ADD COLUMN IF NOT EXISTS applies_to VARCHAR(20) NOT NULL DEFAULT 'EVERYONE';
