/**
 * A path inside this app, never another site. Rejects dot segments and
 * backslashes, raw or percent-encoded: the URL parser resolves
 * "/engagement/%2e%2e/x" to "/x", and "//host" is another site.
 */
function isAppPath(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    /^\/(?!\/)/.test(value) &&
    !/\.\.|\\|%2e|%5c|\s/i.test(value)
  );
}

/**
 * Where a tapped daily-task push should land, or null when the push is not one.
 *
 * The engagement jobs send `{type: 'ENGAGEMENT', slotId, actionUrl}` for a task
 * and `{type: 'ENGAGEMENT_REVEAL', slotId, actionUrl}` when an answer is out.
 * `actionUrl` wins when it is a same-app path; a missing or foreign one falls
 * back to the same URLs the server builds (older servers send no actionUrl).
 * Only paths under /engagement are accepted, so a push can never send the app
 * to an arbitrary page or origin.
 */
export function engagementPushTarget(data: unknown): string | null {
  if (!data || typeof data !== 'object') return null;
  const d = data as Record<string, unknown>;
  const type = typeof d.type === 'string' ? d.type.toUpperCase() : '';
  if (type !== 'ENGAGEMENT' && type !== 'ENGAGEMENT_REVEAL') return null;
  const actionUrl = typeof d.actionUrl === 'string' ? d.actionUrl.trim() : '';
  if (/^\/engagement(?:[/?#]|$)/.test(actionUrl) && isAppPath(actionUrl)) {
    return actionUrl;
  }
  if (type === 'ENGAGEMENT_REVEAL') return '/engagement?tab=answers';
  const slotId = typeof d.slotId === 'string' ? d.slotId.trim() : '';
  return slotId ? `/engagement?slot=${encodeURIComponent(slotId)}` : '/engagement';
}

/**
 * The page a tapped push opens, or null when it names none. The server puts it
 * in `click_action`; the rest covers pushes from before it did.
 */
export function pushTarget(data: unknown): string | null {
  const engagement = engagementPushTarget(data);
  if (engagement) return engagement;
  if (!data || typeof data !== 'object') return null;
  const d = data as Record<string, unknown>;
  if (d.type === 'chat') {
    return d.conversationId
      ? `/chat?conversationId=${encodeURIComponent(String(d.conversationId))}`
      : '/chat';
  }
  return [d.click_action, d.path, d.actionUrl].find(isAppPath) ?? null;
}
