-- Departments (schools, faculties, wings) group an institute's courses. The department tree itself
-- is hr_department, already used for staff; these two tables give it its academic side.

-- A course sits in one department of an institute.
CREATE TABLE IF NOT EXISTS department_course (
    id            VARCHAR(255) PRIMARY KEY,
    institute_id  VARCHAR(255) NOT NULL,
    department_id VARCHAR(255) NOT NULL REFERENCES hr_department (id) ON DELETE CASCADE,
    package_id    VARCHAR(255) NOT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_department_course UNIQUE (institute_id, package_id)
);
CREATE INDEX IF NOT EXISTS idx_department_course_department ON department_course (department_id);

-- A department that collects its own fees does so as a centre (sub-org), which already carries
-- receipts, billing identity, day close and collection rights. No row = it only organises.
CREATE TABLE IF NOT EXISTS department_centre (
    department_id VARCHAR(255) PRIMARY KEY REFERENCES hr_department (id) ON DELETE CASCADE,
    institute_id  VARCHAR(255) NOT NULL,
    sub_org_id    VARCHAR(255) NOT NULL,
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
