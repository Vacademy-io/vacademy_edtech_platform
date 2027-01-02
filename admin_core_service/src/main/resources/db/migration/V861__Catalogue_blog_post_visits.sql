-- Who reads each blog post, by day: one row per post, day and visitor.
--
-- The page showing a post (a Vacademy site, or an external website built from
-- the blog feed) tells us a reader opened it:
--   POST /admin-core-service/public/catalogue-blog/v1/post/view
-- with the post id, the browser's random visitor id (the same one likes use)
-- and whether the reader came from a search engine. views counts repeat opens
-- by the same visitor that day (capped), from_search is true when any of them
-- came from search. Admins see the totals per post and per Blog engine:
-- visitors = rows, views = SUM(views), from search = rows with from_search.
CREATE TABLE IF NOT EXISTS catalogue_blog_post_visit (
    post_id      VARCHAR(36) NOT NULL,
    day          DATE        NOT NULL,
    visitor_key  VARCHAR(64) NOT NULL,
    views        INTEGER     NOT NULL DEFAULT 1,
    from_search  BOOLEAN     NOT NULL DEFAULT FALSE,
    first_at     TIMESTAMP   NOT NULL DEFAULT now(),
    PRIMARY KEY (post_id, day, visitor_key)
);

CREATE INDEX IF NOT EXISTS idx_catalogue_blog_post_visit_day ON catalogue_blog_post_visit (day);
