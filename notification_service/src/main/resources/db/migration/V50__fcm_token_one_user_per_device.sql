-- One device belongs to one person. Where a push token is active for several users, keep the most recent
-- and switch the others off (they switch on again when that person next signs in on the device).
UPDATE fcm_tokens o
SET is_active = false
WHERE o.is_active
  AND EXISTS (
      SELECT 1 FROM fcm_tokens n
      WHERE n.token = o.token
        AND n.is_active
        AND n.user_id <> o.user_id
        AND (COALESCE(n.updated_at, n.created_at, 'epoch'::timestamp), n.id)
            > (COALESCE(o.updated_at, o.created_at, 'epoch'::timestamp), o.id)
  );
