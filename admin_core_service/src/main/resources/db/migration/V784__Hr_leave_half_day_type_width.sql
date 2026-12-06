-- half_day_type was VARCHAR(10): 'FIRST_HALF' (10 chars) fit, 'SECOND_HALF' (11) did not,
-- so every second-half half-day leave failed on insert. Widen it.
ALTER TABLE hr_leave_application ALTER COLUMN half_day_type TYPE VARCHAR(20);
