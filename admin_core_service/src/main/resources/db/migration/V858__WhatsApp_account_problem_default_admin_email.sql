-- Default emails (and bell text) for a WhatsApp account-level failure.
--
-- When the WhatsApp provider rejects every message of an institute, notification_service asks
-- WhatsAppAccountAlertService to tell the people the institute chose on Settings, WhatsApp
-- (WHATSAPP_ACCOUNT_ALERT_SETTING; every ADMIN when never set), at most once per institute,
-- error code and day.
--
-- One template per provider error, all editable. Shared rows (institute_id = DEFAULT), like
-- V622; an institute customises one by creating an EMAIL template with the same name in its
-- own Templates, and that row then wins. An unknown error code uses the general template.
--   131042 payment method      WhatsApp Account Problem - Payment - Admin Notification
--   131031 account restricted  WhatsApp Account Problem - Account Restricted - Admin Notification
--   131045 number registration WhatsApp Account Problem - Phone Number - Admin Notification
--   anything else              WhatsApp Account Problem - Admin Notification
-- The bell alert uses the rendered subject as its title and the text of the element with
-- id="summary" as its body. Values are filled in at send time, already HTML-escaped:
--   {{institute_name}} {{institute_theme_color}} {{recipient_name}} {{whatsapp_number}}
--   {{failed_at}} {{error_code}} {{error_message}}
-- Idempotent via NOT EXISTS.

INSERT INTO templates (
    id, type, institute_id, name, subject, content, content_type,
    setting_json, can_delete, status, template_category, created_by, updated_by
)
SELECT
    gen_random_uuid()::text,
    'EMAIL',
    'DEFAULT',
    'WhatsApp Account Problem - Payment - Admin Notification',
    'WhatsApp messages are not being delivered: payment problem on your Meta account',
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
          <p style="margin:0 0 16px;font-size:15px;">Hello,</p>
          <div style="margin:0 0 16px;padding:14px 16px;background:#fef2f2;border-left:3px solid #dc2626;border-radius:6px;">
            <p style="margin:0 0 6px;font-size:15px;font-weight:600;color:#991b1b;">Payment problem on your Meta account</p>
            <p id="summary" style="margin:0;font-size:14px;line-height:1.6;color:#374151;">Meta (WhatsApp) is rejecting every message sent from your WhatsApp Business number because there is a problem with the payment method on your Meta account. Until it is fixed, no WhatsApp message from {{institute_name}} reaches anyone, including login OTPs.</p>
          </div>
          <p style="margin:0 0 8px;font-size:14px;font-weight:600;color:#111827;">How to fix it</p>
          <ol style="margin:0;padding-left:20px;font-size:14px;line-height:1.6;color:#374151;">
            <li style="margin:0 0 6px;">Open Meta Business Suite (business.facebook.com) with an account that is an admin of your WhatsApp Business account.</li>
            <li style="margin:0 0 6px;">Go to WhatsApp Manager, then Billing &amp; payments (Payment settings).</li>
            <li style="margin:0 0 6px;">Add a valid card, or update the card that failed or expired, and clear any unpaid balance.</li>
            <li style="margin:0 0 6px;">Messages start getting delivered again a few minutes after the payment method is fixed.</li>
          </ol>
          <p style="margin:24px 0 8px;">
            <a href="https://business.facebook.com/" style="display:inline-block;background:{{institute_theme_color}};color:#ffffff;text-decoration:none;padding:10px 20px;border-radius:8px;font-size:14px;font-weight:600;">Open Meta Business Suite</a>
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
</html>
$html$,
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
      AND name = 'WhatsApp Account Problem - Payment - Admin Notification'
);

INSERT INTO templates (
    id, type, institute_id, name, subject, content, content_type,
    setting_json, can_delete, status, template_category, created_by, updated_by
)
SELECT
    gen_random_uuid()::text,
    'EMAIL',
    'DEFAULT',
    'WhatsApp Account Problem - Account Restricted - Admin Notification',
    'WhatsApp messages are not being delivered: your WhatsApp account is restricted',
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
          <p style="margin:0 0 16px;font-size:15px;">Hello,</p>
          <div style="margin:0 0 16px;padding:14px 16px;background:#fef2f2;border-left:3px solid #dc2626;border-radius:6px;">
            <p style="margin:0 0 6px;font-size:15px;font-weight:600;color:#991b1b;">Your WhatsApp Business account is restricted</p>
            <p id="summary" style="margin:0;font-size:14px;line-height:1.6;color:#374151;">Meta (WhatsApp) has restricted or locked your WhatsApp Business account, so every message sent from your number is rejected. Until it is resolved, no WhatsApp message from {{institute_name}} reaches anyone, including login OTPs.</p>
          </div>
          <p style="margin:0 0 8px;font-size:14px;font-weight:600;color:#111827;">How to fix it</p>
          <ol style="margin:0;padding-left:20px;font-size:14px;line-height:1.6;color:#374151;">
            <li style="margin:0 0 6px;">Open Meta Business Suite (business.facebook.com) and go to WhatsApp Manager.</li>
            <li style="margin:0 0 6px;">Open Account quality and read the reason Meta gives for the restriction.</li>
            <li style="margin:0 0 6px;">Follow the steps Meta asks for, or request a review if you think it is a mistake.</li>
          </ol>
          <p style="margin:24px 0 8px;">
            <a href="https://business.facebook.com/" style="display:inline-block;background:{{institute_theme_color}};color:#ffffff;text-decoration:none;padding:10px 20px;border-radius:8px;font-size:14px;font-weight:600;">Open Meta Business Suite</a>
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
</html>
$html$,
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
      AND name = 'WhatsApp Account Problem - Account Restricted - Admin Notification'
);

INSERT INTO templates (
    id, type, institute_id, name, subject, content, content_type,
    setting_json, can_delete, status, template_category, created_by, updated_by
)
SELECT
    gen_random_uuid()::text,
    'EMAIL',
    'DEFAULT',
    'WhatsApp Account Problem - Phone Number - Admin Notification',
    'WhatsApp messages are not being delivered: problem with your WhatsApp number',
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
          <p style="margin:0 0 16px;font-size:15px;">Hello,</p>
          <div style="margin:0 0 16px;padding:14px 16px;background:#fef2f2;border-left:3px solid #dc2626;border-radius:6px;">
            <p style="margin:0 0 6px;font-size:15px;font-weight:600;color:#991b1b;">Your WhatsApp number is not properly registered</p>
            <p id="summary" style="margin:0;font-size:14px;line-height:1.6;color:#374151;">Meta (WhatsApp) is rejecting every message because your WhatsApp Business phone number is not properly registered or its certificate is invalid. Until it is fixed, no WhatsApp message from {{institute_name}} reaches anyone, including login OTPs.</p>
          </div>
          <p style="margin:0 0 8px;font-size:14px;font-weight:600;color:#111827;">How to fix it</p>
          <ol style="margin:0;padding-left:20px;font-size:14px;line-height:1.6;color:#374151;">
            <li style="margin:0 0 6px;">Open Meta Business Suite (business.facebook.com) and go to WhatsApp Manager.</li>
            <li style="margin:0 0 6px;">Open Phone numbers and check the status of your sending number.</li>
            <li style="margin:0 0 6px;">If it shows as pending, offline or not registered, complete the registration Meta asks for.</li>
          </ol>
          <p style="margin:24px 0 8px;">
            <a href="https://business.facebook.com/" style="display:inline-block;background:{{institute_theme_color}};color:#ffffff;text-decoration:none;padding:10px 20px;border-radius:8px;font-size:14px;font-weight:600;">Open Meta Business Suite</a>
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
</html>
$html$,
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
      AND name = 'WhatsApp Account Problem - Phone Number - Admin Notification'
);

INSERT INTO templates (
    id, type, institute_id, name, subject, content, content_type,
    setting_json, can_delete, status, template_category, created_by, updated_by
)
SELECT
    gen_random_uuid()::text,
    'EMAIL',
    'DEFAULT',
    'WhatsApp Account Problem - Admin Notification',
    'WhatsApp messages are not being delivered from {{institute_name}}',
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
          <p style="margin:0 0 16px;font-size:15px;">Hello,</p>
          <div style="margin:0 0 16px;padding:14px 16px;background:#fef2f2;border-left:3px solid #dc2626;border-radius:6px;">
            <p style="margin:0 0 6px;font-size:15px;font-weight:600;color:#991b1b;">Problem with your WhatsApp Business account</p>
            <p id="summary" style="margin:0;font-size:14px;line-height:1.6;color:#374151;">Meta (WhatsApp) is rejecting every message sent from your WhatsApp Business number because of a problem with your account. Until it is fixed, no WhatsApp message from {{institute_name}} reaches anyone, including login OTPs.</p>
          </div>
          <p style="margin:0 0 8px;font-size:14px;font-weight:600;color:#111827;">How to fix it</p>
          <ol style="margin:0;padding-left:20px;font-size:14px;line-height:1.6;color:#374151;">
            <li style="margin:0 0 6px;">Open Meta Business Suite (business.facebook.com) and go to WhatsApp Manager.</li>
            <li style="margin:0 0 6px;">Check Account quality, Phone numbers and Billing &amp; payments for any warning, and fix it.</li>
          </ol>
          <p style="margin:24px 0 8px;">
            <a href="https://business.facebook.com/" style="display:inline-block;background:{{institute_theme_color}};color:#ffffff;text-decoration:none;padding:10px 20px;border-radius:8px;font-size:14px;font-weight:600;">Open Meta Business Suite</a>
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
</html>
$html$,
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
