import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { LIVE_SESSION_SETTINGS_QUERY_KEY } from '@/hooks/useLiveSessionSettings';
import { getLiveSessionSettings } from '@/services/live-session-settings';
import { fetchPendingFeedback, pendingFeedbackKey } from '@/services/live-class-feedback';
import { ClassFeedbackDialog } from './ClassFeedbackDialog';
import { HOSTED_CLASS_ENDED_EVENT, type HostedClassEnded } from './hostedClassWatch';
import { useSyllabusTrackingGate } from '@/services/syllabus-tracking';
import { ClassSheetDialog } from '@/routes/study-library/courses/course-details/-components/syllabus/ClassSheetDialog';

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
 * Mounted once in the admin layout. The feedback form opens exactly once, at the moment the
 * presenter ends a class: the room sends them back here with ?classFeedback=<scheduleId> (the host
 * exit link the join call builds) and that class's form opens. It never opens on login or on an
 * ordinary page visit, and not again once it is saved or skipped (the backend then reports the
 * class as handled). A tutor who skipped it, or who left the room another way, fills the remark
 * on the attendance sheet instead. Zoom and BBB come back through a link; Google Meet and Zoho run in a
 * tab of their own, so closing that tab is the signal (hostedClassWatch). Only runs when the institute turned on Live Session settings >
 * Tutor Feedback, and only for a class the caller teaches. The route is staff only, so a failure
 * (a learner session, an old backend) just shows nothing.
 */
export function PendingClassFeedbackHost() {
    const instituteId = getCurrentInstituteId();
    const [focusId, setFocusId] = useState<string | null>(readFocusedClass);
    // A Google Meet / Zoho class tab the presenter just closed: same one-time form as the exit link.
    useEffect(() => {
        const onEnded = (e: Event) => {
            const id = (e as CustomEvent<HostedClassEnded>).detail?.scheduleId;
            if (id) setFocusId(id);
        };
        window.addEventListener(HOSTED_CLASS_ENDED_EVENT, onEnded);
        return () => window.removeEventListener(HOSTED_CLASS_ENDED_EVENT, onEnded);
    }, []);
    // Reads only the live-session setting, under the key the other screens use, so it shares their cache.
    // Only when an exit link names a class: an ordinary page visit makes no request here at all.
    const { data: settings, isError: settingsFailed } = useQuery({
        queryKey: LIVE_SESSION_SETTINGS_QUERY_KEY,
        queryFn: getLiveSessionSettings,
        staleTime: 5 * 60 * 1000,
        enabled: !!instituteId && !!focusId,
    });

    const { data: focused, isError: focusedFailed } = useQuery({
        queryKey: [...pendingFeedbackKey(instituteId), 'class', focusId],
        queryFn: () => fetchPendingFeedback(instituteId as string, focusId as string),
        enabled: !!instituteId && !!focusId && settings?.tutorFeedbackEnabled === true,
        retry: false,
        staleTime: 0,
    });

    // Syllabus tracking: with tutor feedback off, the "what did this class cover?" sheet opens on its own
    // (with it on, the feedback form carries it). Asked only when an exit link names a class.
    const syllabus = useSyllabusTrackingGate(!!focusId);
    const [sheetFor, setSheetFor] = useState<string | null>(null);

    // Forget the link once there is nothing to show: the class is handled (saved, skipped) or was never
    // ours to answer, the switch is off, or a request failed. It must not linger in the address and
    // reopen the form on a later reload, since the form is offered once.
    useEffect(() => {
        if (!focusId) return;
        const handled = !!focused && !focused.some((c) => c.schedule_id === focusId);
        const switchedOff = !!settings && settings.tutorFeedbackEnabled !== true;
        if (handled || switchedOff || settingsFailed || focusedFailed) {
            if (syllabus.isLoading) return; // decide once the syllabus switch is known
            if (syllabus.enabled && !handled) setSheetFor(focusId);
            clearFocusedClass();
            setFocusId(null);
        }
    }, [focusId, focused, settings, settingsFailed, focusedFailed, syllabus.isLoading, syllabus.enabled]);

    const next = focusId ? (focused ?? []).find((c) => c.schedule_id === focusId) : undefined;
    if (instituteId && !next && sheetFor) {
        return <ClassSheetDialog open onOpenChange={(o) => !o && setSheetFor(null)} scheduleId={sheetFor} />;
    }
    if (!instituteId || !next) return null;

    return (
        <ClassFeedbackDialog
            key={next.schedule_id}
            instituteId={instituteId}
            cls={next}
            onLater={() => {
                clearFocusedClass();
                setFocusId(null);
            }}
        />
    );
}
