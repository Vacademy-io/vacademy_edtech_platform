-- Plot layout of a housing colony (or any plan with numbered units), shown by
-- the `sitePlan` section of a catalogue site.
--
-- site_plan.drawing is the picture: JSON with the canvas size, the background
-- shapes (roads, parks, boundary), text labels and one outline per unit.
-- site_plan_unit is what changes day to day: whether each plot is free. Status
-- is a row, not part of catalogue_json, so staff can mark a plot booked without
-- republishing the site, and two people changing different plots do not
-- overwrite each other.
--
-- status: AVAILABLE | BOOKED | ON_REQUEST (not confirmed: the site asks the
-- visitor to call). note is for staff only and is never sent to the public site.
CREATE TABLE IF NOT EXISTS site_plan (
    id           VARCHAR(36)  NOT NULL PRIMARY KEY,
    institute_id VARCHAR(36)  NOT NULL,
    name         VARCHAR(255) NOT NULL,
    drawing      TEXT         NOT NULL,
    created_by   VARCHAR(36),
    created_at   TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at   TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_site_plan_institute ON site_plan (institute_id);

CREATE TABLE IF NOT EXISTS site_plan_unit (
    id           VARCHAR(36)  NOT NULL PRIMARY KEY,
    site_plan_id VARCHAR(36)  NOT NULL REFERENCES site_plan (id) ON DELETE CASCADE,
    code         VARCHAR(32)  NOT NULL,
    sort_order   INTEGER      NOT NULL DEFAULT 0,
    dimensions   VARCHAR(64),
    area_sqft    NUMERIC(12, 2),
    status       VARCHAR(16)  NOT NULL DEFAULT 'ON_REQUEST',
    note         VARCHAR(500),
    updated_by   VARCHAR(36),
    updated_at   TIMESTAMP    NOT NULL DEFAULT now(),
    CONSTRAINT uq_site_plan_unit_code UNIQUE (site_plan_id, code)
);
