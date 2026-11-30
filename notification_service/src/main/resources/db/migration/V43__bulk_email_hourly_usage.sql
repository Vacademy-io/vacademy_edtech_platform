-- Admin bulk email sent per hour across every institute. The last 24 hours of rows are summed before
-- each chunk of a blast goes out, so blasts never use up the email provider's daily quota and OTP,
-- enrollment and workflow mail always has room. Rows older than a few days are deleted by the app.
CREATE TABLE IF NOT EXISTS bulk_email_hourly_usage (
    hour_start  TIMESTAMP PRIMARY KEY,
    sent        INTEGER   NOT NULL DEFAULT 0,
    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
