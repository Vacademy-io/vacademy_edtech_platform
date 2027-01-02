-- Several blog engines in one institute: one per external website.
--
-- An institute that runs several products (CustomInsti: telleo.ai, evalezy.com,
-- tutezy, voomsales) wants each website to get its own posts, about its own
-- product. So a blog_topic_agent may now belong to one website
-- (catalogue_blog_destination): its brief comes from that website and its
-- context, not from the institute's courses and leads, and the posts it
-- writes go to that website only.
--
-- destination_id NULL = the institute's own engine (as before): one per
-- institute. Set = the engine of that website: one per website.
ALTER TABLE blog_topic_agent ADD COLUMN IF NOT EXISTS destination_id VARCHAR(36) NULL;
ALTER TABLE blog_topic_agent ADD COLUMN IF NOT EXISTS name VARCHAR(120) NULL;

DROP INDEX IF EXISTS uq_blog_topic_agent_institute_live;
CREATE UNIQUE INDEX IF NOT EXISTS uq_blog_topic_agent_institute_live
    ON blog_topic_agent (institute_id)
    WHERE status <> 'ARCHIVED' AND destination_id IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_blog_topic_agent_destination_live
    ON blog_topic_agent (destination_id)
    WHERE status <> 'ARCHIVED' AND destination_id IS NOT NULL;

-- Which website a post is for. NULL = the institute's own sites and every
-- external website (the meaning before this column). Set = that website
-- only: it is in that website's feed and never on the institute's own
-- catalogue sites.
ALTER TABLE catalogue_blog_post ADD COLUMN IF NOT EXISTS destination_id VARCHAR(36) NULL;
CREATE INDEX IF NOT EXISTS idx_catalogue_blog_post_destination
    ON catalogue_blog_post (destination_id)
    WHERE destination_id IS NOT NULL;
