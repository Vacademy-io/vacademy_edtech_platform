-- A PUBLIC live session / webinar can be published to the institute's course
-- catalogue (website + Catalogue API), the same opt-in a course has
-- (package.is_course_published_to_catalaouge). Default FALSE: existing public
-- sessions stay off the catalogue until an admin ticks the box.
ALTER TABLE live_session
    ADD COLUMN IF NOT EXISTS publish_to_catalogue BOOLEAN DEFAULT FALSE;
