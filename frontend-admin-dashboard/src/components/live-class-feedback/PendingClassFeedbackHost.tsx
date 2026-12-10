import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { LIVE_SESSION_SETTINGS_QUERY_KEY } from '@/hooks/useLiveSessionSettings';
import { getLiveSessionSettings } from '@/services/live-session-settings';
import { fetchPendingFeedback, pendingFeedbackKey } from '@/services/live-class-feedback';
import { ClassFeedbackDialog } from './ClassFeedbackDialog';

/** How often an open admin tab looks for a class that has just ended. */
const POLL_MS = 60_000;

/** Query parameter of the presenter's exit link; the backend sets it (BbbMeetingManager.HOST_FEEDBACK_PARAM). */
const FOCUS_PARAM = 'classFeedback';

function readFocusedClass(): string | null {
    if (typeof window === 'undefined') return null;
    return new URLSearchParams(window.location.search).get(FOCUS_PARAM);
}

/** Drops the parameter from the address so a reload does not reopen the form. */
function clearFocusedClass() {
    const url = new URL(window.location.href);
    url.searchParams.delete(FOCUS_PARAM);
    window.history.replaceState(window.history.state, '', url.pathname + url.search + url.hash);
}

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
    // A presenter who leaves a class lands here with ?classFeedback=<scheduleId> (the host exit link the
    // join call builds): that class's form opens at once, without waiting for its scheduled end.
    const [focusId, setFocusId] = useState<string | null>(readFocusedClass);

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

    const { data: focused } = useQuery({
        queryKey: [...pendingFeedbackKey(instituteId), 'class', focusId],
        queryFn: () => fetchPendingFeedback(instituteId as string, focusId as string),
        enabled: !!instituteId && !!focusId && settings?.tutorFeedbackEnabled === true,
        retry: false,
        staleTime: 0,
    });

    // Once the focused class is handled (saved, skipped) or was never ours to answer, forget the link.
    useEffect(() => {
        if (focusId && focused && focused.length === 0) {
            clearFocusedClass();
            setFocusId(null);
        }
    }, [focusId, focused]);

    const next =
        (focusId ? (focused ?? [])[0] : undefined) ??
        (data ?? []).find((c) => !snoozed.has(c.schedule_id));
    if (!instituteId || !next) return null;

    return (
        <ClassFeedbackDialog
            key={next.schedule_id}
            instituteId={instituteId}
            cls={next}
            onLater={() => {
                setSnoozed((prev) => new Set(prev).add(next.schedule_id));
                if (focusId) {
                    clearFocusedClass();
                    setFocusId(null);
                }
            }}
        />
    );
}
