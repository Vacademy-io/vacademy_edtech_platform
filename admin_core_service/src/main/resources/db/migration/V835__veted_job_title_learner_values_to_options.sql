-- Vet Education: map free-text Job Title answers on learner records onto the dropdown options.
--
-- Field b5669492-80b3-4e29-b40f-01242f642fc3 (Job Title, DROPDOWN: Veterinarian, Vet Nurse /Tech,
-- Practice Manager, Other) exists only in the Vet Education database, so this is a no-op everywhere else.
-- About 1,100 learner answers (mostly old enrolment-record values from imports: Vet, Nurse, Vet Nurse,
-- Tech, DVM, RVN ...) matched no option, so those learners never showed up under a Job Title filter
-- on the students list or in email-campaign audiences.
--
-- Scope, on purpose:
--   * learner records only (USER and the two enrolment source types). Lead-form answers
--     (AUDIENCE_RESPONSE) are the raw enquiry data and are left untouched.
--   * only values that clearly mean one option. Students, dual roles (eg Vet Nurse/Practice Manager),
--     people or clinic names and anything unclear stay as they are.
--   * "Others" is NOT renamed to "Other" - the filters already treat them as the same option.
-- Matching ignores case, spaces and punctuation, the same key the filter code uses.
-- Only UPDATEs existing rows - the table has an insert-only trigger, so no workflow or email fires.
-- Old values are kept in custom_field_values_job_title_backup_v835 for rollback:
--   UPDATE custom_field_values c SET value = b.old_value FROM custom_field_values_job_title_backup_v835 b
--   WHERE c.id = b.id AND c.value = b.new_value

CREATE TABLE IF NOT EXISTS custom_field_values_job_title_backup_v835 (
    id          VARCHAR(255) PRIMARY KEY,
    source_type VARCHAR(255),
    source_id   VARCHAR(255),
    old_value   TEXT,
    new_value   TEXT,
    backed_up_at TIMESTAMP NOT NULL DEFAULT now()
);

WITH job_title_map (match_key, target) AS (
    VALUES
        ('vet', 'Veterinarian'),
        ('veterinarysurgeon', 'Veterinarian'),
        ('vetsurgeon', 'Veterinarian'),
        ('dvm', 'Veterinarian'),
        ('locumvet', 'Veterinarian'),
        ('locumveterinarian', 'Veterinarian'),
        ('leadveterinarian', 'Veterinarian'),
        ('leadveterinarysurgeon', 'Veterinarian'),
        ('seniorveterinarysurgeon', 'Veterinarian'),
        ('graduateveterinarysurgeon', 'Veterinarian'),
        ('smallanimalveterinarian', 'Veterinarian'),
        ('nurse', 'Vet Nurse /Tech'),
        ('vetnurse', 'Vet Nurse /Tech'),
        ('veterinarynurse', 'Vet Nurse /Tech'),
        ('tech', 'Vet Nurse /Tech'),
        ('vettech', 'Vet Nurse /Tech'),
        ('vetnursetechnician', 'Vet Nurse /Tech'),
        ('vetnursevettech', 'Vet Nurse /Tech'),
        ('vetnursevettechnician', 'Vet Nurse /Tech'),
        ('vetnurestech', 'Vet Nurse /Tech'),
        ('rvt', 'Vet Nurse /Tech'),
        ('rvn', 'Vet Nurse /Tech'),
        ('vn', 'Vet Nurse /Tech'),
        ('lvtvtsecc', 'Vet Nurse /Tech'),
        ('seniorveterinarynurse', 'Vet Nurse /Tech'),
        ('headnurse', 'Vet Nurse /Tech'),
        ('nurselevel3', 'Vet Nurse /Tech'),
        ('traineeveterinarynurse', 'Vet Nurse /Tech'),
        ('veterinarytechnologist', 'Vet Nurse /Tech')
),
targets AS (
    SELECT cfv.id, cfv.source_type, cfv.source_id, cfv.value AS old_value, m.target AS new_value
    FROM custom_field_values cfv
    JOIN job_title_map m
      ON m.match_key = regexp_replace(lower(cfv.value), '(\W|_)+', '', 'g')
    WHERE cfv.custom_field_id = 'b5669492-80b3-4e29-b40f-01242f642fc3'
      AND cfv.source_type IN ('USER', 'STUDENT_SESSION_INSTITUTE_GROUP_MAPPING', 'STUDENT_SESSION_MAPPING')
)
INSERT INTO custom_field_values_job_title_backup_v835 (id, source_type, source_id, old_value, new_value)
SELECT id, source_type, source_id, old_value, new_value FROM targets
ON CONFLICT (id) DO NOTHING;

UPDATE custom_field_values cfv
SET value = b.new_value,
    updated_at = now()
FROM custom_field_values_job_title_backup_v835 b
WHERE cfv.id = b.id
  AND cfv.custom_field_id = 'b5669492-80b3-4e29-b40f-01242f642fc3'
  AND cfv.value = b.old_value;
