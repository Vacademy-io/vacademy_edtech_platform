-- Quiz slide options had no stored order, so their letters (a, b, c, d) followed wherever
-- the database happened to keep the rows. A question's options are numbered whenever it is
-- created, saved or copied. Existing rows are deliberately not filled in: updating them would
-- move them, and with them the order any reader without this column sees.
ALTER TABLE quiz_slide_question_options ADD COLUMN IF NOT EXISTS option_order INTEGER;
