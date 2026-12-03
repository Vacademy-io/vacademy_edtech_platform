-- Quiz slide options had no stored order, so their letters (a, b, c, d) followed wherever
-- the database happened to keep the rows. The order is filled in by V791.
ALTER TABLE quiz_slide_question_options ADD COLUMN IF NOT EXISTS option_order INTEGER;
