/**
 * openInAppMeeting must return false (so the caller keeps opening the class in the browser)
 * everywhere except a native build that actually ships the VacademyMeet plugin and opened it.
 */
import { describe, expect, it, vi, beforeEach } from 'vitest';

const open = vi.fn();
const isNativePlatform = vi.fn();
const isPluginAvailable = vi.fn();

vi.mock('@capacitor/core', () => ({
    Capacitor: {
        isNativePlatform: () => isNativePlatform(),
        isPluginAvailable: (name: string) => isPluginAvailable(name),
        getPlatform: () => 'android',
    },
    registerPlugin: () => ({ open: (options: { url: string }) => open(options) }),
}));

import { isInAppMeetingAvailable, openInAppMeeting } from '../vacademyMeet';

const JOIN = 'https://meet.vacademy.io/bigbluebutton/api/join?meetingID=x&checksum=y';

beforeEach(() => {
    vi.clearAllMocks();
    isNativePlatform.mockReturnValue(true);
    isPluginAvailable.mockReturnValue(true);
    vi.spyOn(console, 'warn').mockImplementation(() => {});
});

describe('openInAppMeeting', () => {
    it('is false on the web dashboard and never calls the plugin', async () => {
        isNativePlatform.mockReturnValue(false);
        expect(isInAppMeetingAvailable()).toBe(false);
        expect(await openInAppMeeting(JOIN)).toBe(false);
        expect(open).not.toHaveBeenCalled();
    });

    it('is false in app builds without the plugin (older binaries, Evalezy, Classroom)', async () => {
        isPluginAvailable.mockReturnValue(false);
        expect(await openInAppMeeting(JOIN)).toBe(false);
        expect(open).not.toHaveBeenCalled();
    });

    it('is false for a missing or non-https URL', async () => {
        expect(await openInAppMeeting(undefined)).toBe(false);
        expect(await openInAppMeeting(null)).toBe(false);
        expect(await openInAppMeeting('http://meet.vacademy.io/join')).toBe(false);
        expect(await openInAppMeeting('javascript:alert(1)')).toBe(false);
        expect(open).not.toHaveBeenCalled();
    });

    it('is true when the native screen opened, with the trimmed URL', async () => {
        open.mockResolvedValue({ opened: true });
        expect(await openInAppMeeting(`  ${JOIN}  `)).toBe(true);
        expect(open).toHaveBeenCalledWith({ url: JOIN });
    });

    it('is false when the native side declines (e.g. a host it does not allow)', async () => {
        open.mockResolvedValue({ opened: false, reason: 'host-not-allowed' });
        expect(await openInAppMeeting(JOIN)).toBe(false);
    });

    it('is false when the plugin call throws', async () => {
        open.mockRejectedValue(new Error('not implemented'));
        expect(await openInAppMeeting(JOIN)).toBe(false);
    });
});
