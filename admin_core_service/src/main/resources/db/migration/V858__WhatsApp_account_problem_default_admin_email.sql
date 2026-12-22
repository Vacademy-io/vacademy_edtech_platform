-- Default admin email for a WhatsApp account-level failure.
--
-- When the WhatsApp provider rejects every message of an institute (payment
-- problem, restricted account, number registration), notification_service asks
-- WhatsAppAccountAlertService to light the bell of every ADMIN and email them
-- with this template, at most once per institute, error code and day.
--
-- One shared row (institute_id = 'DEFAULT'), like V622. An institute customises
-- it by creating an EMAIL template with the same name in its own Templates; that
-- row then wins. Values are filled in at send time and are already HTML-escaped:
--   {{institute_name}} {{institute_theme_color}} {{recipient_name}}
--   {{problem_title}} {{problem_explanation}} {{fix_steps_html}}
--   {{whatsapp_number}} {{failed_at}} {{error_code}} {{error_message}}
--   {{meta_business_url}}
-- Idempotent via NOT EXISTS.
INSERT INTO templates (
    id, type, institute_id, name, subject, content, content_type,
    setting_json, can_delete, status, template_category, created_by, updated_by
)
SELECT
    gen_random_uuid()::text,
    'EMAIL',
    'DEFAULT',
    'WhatsApp Account Problem - Admin Notification',
    'Action needed: WhatsApp messages from {{institute_name}} are not being delivered',
    $html$<!DOCTYPE html>
<html>
<head><meta charset="UTF-8"><title>WhatsApp messages are not being delivered</title></head>
<body style="margin:0;padding:0;font-family:Arial,Helvetica,sans-serif;background:#f4f6f8;color:#1f2937;">
  <table width="100%" cellpadding="0" cellspacing="0" style="background:#f4f6f8;padding:24px 0;">
    <tr><td align="center">
      <table width="600" cellpadding="0" cellspacing="0" style="background:#ffffff;border-radius:12px;overflow:hidden;box-shadow:0 1px 3px rgba(0,0,0,0.06);">
        <tr><td style="background:{{institute_theme_color}};color:#ffffff;padding:20px 28px;">
          <p style="margin:0;font-size:12px;font-weight:600;letter-spacing:0.5px;text-transform:uppercase;opacity:0.85;">{{institute_name}}</p>
          <h1 style="margin:6px 0 0;font-size:20px;font-weight:600;">Action needed on your WhatsApp account</h1>
          <p style="margin:4px 0 0;font-size:13px;opacity:0.9;">Your users are not receiving WhatsApp messages or login OTPs.</p>
        </td></tr>
        <tr><td style="padding:28px;">
          <p style="margin:0 0 16px;font-size:15px;">Hi {{recipient_name}},</p>
          <div style="margin:0 0 16px;padding:14px 16px;background:#fef2f2;border-left:3px solid #dc2626;border-radius:6px;">
            <p style="margin:0 0 6px;font-size:15px;font-weight:600;color:#991b1b;">{{problem_title}}</p>
            <p style="margin:0;font-size:14px;line-height:1.6;color:#374151;">{{problem_explanation}}</p>
          </div>
          <p style="margin:0 0 8px;font-size:14px;font-weight:600;color:#111827;">How to fix it</p>
          <div style="font-size:14px;line-height:1.6;color:#374151;">{{fix_steps_html}}</div>
          <p style="margin:24px 0 8px;">
            <a href="{{meta_business_url}}" style="display:inline-block;background:{{institute_theme_color}};color:#ffffff;text-decoration:none;padding:10px 20px;border-radius:8px;font-size:14px;font-weight:600;">Open Meta Business Suite</a>
          </p>
          <p style="margin:16px 0 0;font-size:14px;line-height:1.6;color:#374151;">Until this is fixed, ask users to log in with email or with their username and password.</p>
          <table cellpadding="0" cellspacing="0" style="margin:20px 0 0;width:100%;font-size:12px;color:#6b7280;border-top:1px solid #e5e7eb;">
            <tr><td style="padding:10px 12px 2px 0;white-space:nowrap;">WhatsApp number</td><td style="padding:10px 0 2px;">{{whatsapp_number}}</td></tr>
            <tr><td style="padding:2px 12px 2px 0;white-space:nowrap;">Detected at</td><td style="padding:2px 0;">{{failed_at}}</td></tr>
            <tr><td style="padding:2px 12px 2px 0;white-space:nowrap;">Meta error</td><td style="padding:2px 0;">{{error_code}} {{error_message}}</td></tr>
          </table>
        </td></tr>
      </table>
    </td></tr>
  </table>
</body>
</html>$html$,
    'HTML',
    NULL,
    true,
    'ACTIVE',
    'NOTIFICATION',
    'system',
    'system'
WHERE NOT EXISTS (
    SELECT 1 FROM templates
    WHERE institute_id = 'DEFAULT'
      AND type = 'EMAIL'
      AND name = 'WhatsApp Account Problem - Admin Notification'
);
