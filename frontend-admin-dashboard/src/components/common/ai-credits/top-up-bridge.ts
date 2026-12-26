/**
 * Opens the AI credits top-up window from anywhere (e.g. the assistant panel when credits run out).
 * The credits panel in the top bar listens; `requestTopUp` returns false when nothing on the page handled it.
 */
export const TOP_UP_EVENT = 'vacademy:open-ai-top-up';

export interface TopUpRequestDetail {
    handled: boolean;
}

export function requestTopUp(): boolean {
    const event = new CustomEvent<TopUpRequestDetail>(TOP_UP_EVENT, { detail: { handled: false } });
    window.dispatchEvent(event);
    return event.detail.handled;
}
