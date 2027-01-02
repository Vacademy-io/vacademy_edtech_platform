-- Simulations, step 2: an attempt remembers how it was played.
--
-- (Number 866 is left free on purpose: other work in progress was already using it when
--  this file was numbered. Migrations of this service may be applied out of order.)
--
--   mode:       PRACTICE or ASSESSMENT, as the slide said when the attempt started.
--   preview:    a play by someone who is not a learner of the slide (staff), or of a slide
--               that is not published. Kept out of class numbers, attempt limits and progress.
--   counted:    FALSE once a teacher has given the attempt back, so it no longer uses up one
--               of the attempts the learner has. counted_changed_by / counted_changed_at say
--               who changed it last and when.
--   chapter_id: the chapter the attempt was played in, as checked when it started. Progress
--               is written there when the attempt ends.
-- Plain ADD COLUMN with a constant default, so no table is rewritten. The attempt limit
-- counts on uq_slide_sim_attempt_key (user_id, slide_id, ...): no new index.
ALTER TABLE public.slide_sim_attempt ADD COLUMN IF NOT EXISTS mode VARCHAR(20) NOT NULL DEFAULT 'PRACTICE';
ALTER TABLE public.slide_sim_attempt ADD COLUMN IF NOT EXISTS preview BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE public.slide_sim_attempt ADD COLUMN IF NOT EXISTS counted BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE public.slide_sim_attempt ADD COLUMN IF NOT EXISTS counted_changed_by VARCHAR(255);
ALTER TABLE public.slide_sim_attempt ADD COLUMN IF NOT EXISTS counted_changed_at TIMESTAMP;
ALTER TABLE public.slide_sim_attempt ADD COLUMN IF NOT EXISTS chapter_id VARCHAR(255);
