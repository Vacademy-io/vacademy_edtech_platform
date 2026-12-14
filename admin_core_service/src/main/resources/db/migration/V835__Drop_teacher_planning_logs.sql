-- The old Planning / Activity (teacher diary) feature is removed from the code.
-- Its 77 rows were exported to a private backup on 2026-12-14 before this drop.
-- A new syllabus + batch plan feature replaces it (see the syllabus tracking spec).
DROP TABLE IF EXISTS teacher_planning_logs;
DROP FUNCTION IF EXISTS update_teacher_planning_logs_updated_at();
