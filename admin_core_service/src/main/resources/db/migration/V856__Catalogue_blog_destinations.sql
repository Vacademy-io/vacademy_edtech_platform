-- Websites outside the platform that show an institute's blog posts.
--
-- A destination is one external site (telleo.ai, evalezy.com, a client's own
-- site) that builds its blog pages from our feed:
--   GET /admin-core-service/public/catalogue-blog/v1/feed/{destination id}
-- and is rebuilt by calling its deploy hook (a URL from Cloudflare Pages,
-- Vercel, Netlify or the site itself) whenever a post goes live, changes or
-- comes down.
--
-- blog_url is where the site shows a post: a post's public link is
-- blog_url + '/' + slug, and the feed hands that out as the canonical URL.
-- categories (JSON array) limits the destination to those post categories, so
-- one institute can feed two sites without a post landing on both; empty or
-- null = every published post.
--
-- hook_url and hook_secret are stored encrypted (EncryptedStringConverter):
-- anyone holding a deploy hook can rebuild the site.
--
-- Rebuilds are batched: a post change only stamps pending_since, and the
-- BlogDestinationSyncJob calls the hook a minute later, so publishing five
-- posts in a row rebuilds the site once. last_synced_at is the moment the site
-- was last asked to rebuild; a scheduled post whose publish time passes after
-- it also triggers a rebuild.
CREATE TABLE IF NOT EXISTS catalogue_blog_destination (
    id                   VARCHAR(36)  NOT NULL PRIMARY KEY,
    institute_id         VARCHAR(36)  NOT NULL,
    name                 VARCHAR(255) NOT NULL,
    blog_url             TEXT         NOT NULL,
    hook_url             TEXT,
    hook_secret          TEXT,
    categories           TEXT,
    status               VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    pending_since        TIMESTAMP,
    last_synced_at       TIMESTAMP,
    last_triggered_at    TIMESTAMP,
    last_result          VARCHAR(32),
    last_http_status     INTEGER,
    last_error           TEXT,
    consecutive_failures INTEGER      NOT NULL DEFAULT 0,
    created_by           VARCHAR(36),
    updated_by           VARCHAR(36),
    created_at           TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at           TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_catalogue_blog_destination_institute
    ON catalogue_blog_destination (institute_id);

-- The sync job looks only at destinations waiting for a rebuild.
CREATE INDEX IF NOT EXISTS idx_catalogue_blog_destination_pending
    ON catalogue_blog_destination (pending_since)
    WHERE pending_since IS NOT NULL;
