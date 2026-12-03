-- Fixes every existing quiz slide question to the order learners are shown today, so no
-- letters move and answer keys stored as positions keep pointing at the same option.
-- Until now the slide reads stated no order and listed a question's options as the index on
-- quiz_slide_question_id returns them. The two settings make this read go the same way
-- whatever the planner would otherwise choose, and it joins nothing that could reorder it.
-- Kept apart from V790 so that it only locks rows, and slide reads carry on while it runs.
SET LOCAL enable_seqscan = off;
SET LOCAL enable_bitmapscan = off;

UPDATE quiz_slide_question_options AS target
SET option_order = shown.option_order
FROM (
    SELECT listed.value #>> '{}' AS id, CAST(listed.place - 1 AS INTEGER) AS option_order
    FROM quiz_slide_question q
    CROSS JOIN LATERAL json_array_elements((
        SELECT json_agg(o.id)
        FROM quiz_slide_question_options o
        WHERE o.quiz_slide_question_id = q.id
    )) WITH ORDINALITY AS listed(value, place)
) AS shown
WHERE target.id = shown.id
  AND target.option_order IS NULL;
