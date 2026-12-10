import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { LIVE_SESSION_SETTINGS_QUERY_KEY } from '@/hooks/useLiveSessionSettings';
import { getLiveSessionSettings } from '@/services/live-session-settings';
import { fetchPendingFeedback, pendingFeedbackKey } from '@/services/live-class-feedback';
import { ClassFeedbackDialog } from './ClassFeedbackDialog';

/** How often an open admin tab looks for a class that has just ended. */
const POLL_MS = 60_000;

/**
 * Mounted once in the admin layout. While the tutor has the portal open it checks for finished
 * classes (that have the feedback switch on, that they teach, and have not handled) and opens the
 * feedback dialog for the oldest one. Only runs when the institute turned on Live Session
 * settings > Tutor Feedback. "Later" hides it until the next reload. The route is staff
 * only, so a failure (a learner session, an old backend) just shows nothing.
 */
export function PendingClassFeedbackHost() {
    const instituteId = getCurrentInstituteId();
    // Institutes that have not switched Tutor Feedback on (the default) never poll. This reads
    // only the live-session setting, under the key the other screens use, so it shares their
    // cache and adds one request (not the role display settings too) to every admin page load.
    const { data: settings } = useQuery({
        queryKey: LIVE_SESSION_SETTINGS_QUERY_KEY,
        queryFn: getLiveSessionSettings,
        staleTime: 5 * 60 * 1000,
        enabled: !!instituteId,
    });
    const [snoozed, setSnoozed] = useState<Set<string>>(new Set());

    const { data } = useQuery({
        queryKey: pendingFeedbackKey(instituteId),
        queryFn: () => fetchPendingFeedback(instituteId as string),
        enabled: !!instituteId && settings?.tutorFeedbackEnabled === true,
        refetchInterval: POLL_MS,
        refetchIntervalInBackground: false,
        refetchOnWindowFocus: true,
        retry: false,
        staleTime: POLL_MS / 2,
    });

    const next = (data ?? []).find((c) => !snoozed.has(c.schedule_id));
    if (!instituteId || !next) return null;

    return (
        <ClassFeedbackDialog
            key={next.schedule_id}
            instituteId={instituteId}
            cls={next}
            onLater={() => setSnoozed((prev) => new Set(prev).add(next.schedule_id))}
        />
    );
}
