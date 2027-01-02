export enum SessionStatus {
    LIVE = 'Live',
    UPCOMING = 'Upcoming',
    PAST = 'Past',
    DRAFTS = 'Drafts',
}
export enum RecurringType {
    ONCE = 'once',
    WEEKLY = 'weekly',
    MONTHLY = 'monthly',
}
export enum AccessType {
    PUBLIC = 'public',
    PRIVATE = 'private',
}
// Per-session waiting room behaviour during the waiting-room window.
// WAITING_ROOM = learner enters the waiting-room screen.
// PRE_JOINING = learner joins the live class directly (pre-join).
export enum WaitingRoomType {
    WAITING_ROOM = 'WAITING_ROOM',
    PRE_JOINING = 'PRE_JOINING',
}
export enum InputType {
    TEXT = 'text',
    DROPDOWN = 'dropdown',
    NUMBER = 'number',
    EMAIL = 'email',
    URL = 'url',
    PHONE = 'phone',
    DATE = 'date',
    TEXTAREA = 'textarea',
    CHECKBOX = 'checkbox',
    RADIO = 'radio',
    FILE = 'file',
}
// Maps each status to the i18n key suffix used under the consuming component's
// `sessions.tabLabels` namespace (studyLibrarySessionsListPage) — kept here as
// plain data (no hardcoded display strings) so the enum stays the single source
// of truth for status ordering while translation lives in the locale JSON.
export const sessionStatusTabLabelKeys: Record<SessionStatus, string> = {
    [SessionStatus.UPCOMING]: 'upcoming',
    [SessionStatus.PAST]: 'past',
    [SessionStatus.DRAFTS]: 'draft',
    [SessionStatus.LIVE]: 'live',
};
export enum SessionType {
    LIVE = 'live',
    PRE_RECORDED = 'pre-recorded',
}
export enum SessionPlatform {
    EMBED_IN_APP = 'embed',
    REDIRECT_TO_OTHER_PLATFORM = 'redirect',
}
export enum StreamingPlatform {
    YOUTUBE = 'youtube',
    MEET = 'google meet',
    ZOOM = 'zoom',
    ZOHO = 'zoho',
    BBB = 'bbb',
    /** One AI teacher teaches prepared lessons to the whole room. No meeting link. */
    AI_CLASS = 'ai_class',
    OTHER = 'other',
}

/**
 * Layout a Vacademy Meet class starts in (Meet's own "Manage layout" choices).
 * `DEFAULT` means no choice: on a class it follows the institute setting, on the
 * institute setting it keeps Meet's standard layout.
 */
export const BBB_LAYOUTS = [
    'DEFAULT',
    'PRESENTATION_FOCUS',
    'SMART_LAYOUT',
    'VIDEO_FOCUS',
    'CUSTOM_LAYOUT',
] as const;
export type BbbLayout = (typeof BBB_LAYOUTS)[number];

/**
 * Choices on the class form. `DEFAULT` comes first and stands for the institute's
 * layout (shown by its name), so that layout is not listed a second time unless the
 * class already has it saved as its own.
 */
export const bbbLayoutChoices = (instituteLayout: BbbLayout, current?: BbbLayout): BbbLayout[] =>
    BBB_LAYOUTS.filter(
        (layout) => layout === 'DEFAULT' || layout !== instituteLayout || layout === current
    );
