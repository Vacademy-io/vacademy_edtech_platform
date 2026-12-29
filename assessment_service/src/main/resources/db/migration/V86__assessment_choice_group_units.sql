-- Internal choice over whole questions whose parts were read as separate questions
-- ("Section B: attempt any FOUR of Q3-Q8", each with parts (i)-(iii)).
-- units = JSON array of arrays of question ids that split question_ids into whole
-- questions; attempt then counts units. NULL = every question is a unit of its own,
-- which is how every existing group keeps working.
ALTER TABLE assessment_choice_group ADD COLUMN IF NOT EXISTS units jsonb;
