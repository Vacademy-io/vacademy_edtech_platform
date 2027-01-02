import { describe, expect, it } from 'vitest';
import {
    CLASS_POPUP_BLOCKED_EVENT,
    announceClassPopupBlocked,
    detectPopupBrowser,
} from '../../class-popup-blocked';

const UA = {
    edgeWin:
        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36 Edg/159.0.0.0',
    chromeWin:
        'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Safari/537.36',
    safariMac:
        'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15',
    chromeAndroid:
        'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Mobile Safari/537.36',
    safariIphone:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1',
    chromeIphone:
        'Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/159.0.0.0 Mobile/15E148 Safari/604.1',
    firefox: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0',
};

describe('detectPopupBrowser', () => {
    it('tells the browsers apart', () => {
        expect(detectPopupBrowser(UA.edgeWin, 0)).toBe('edge');
        expect(detectPopupBrowser(UA.chromeWin, 0)).toBe('chrome');
        expect(detectPopupBrowser(UA.safariMac, 0)).toBe('safariMac');
        expect(detectPopupBrowser(UA.chromeAndroid, 5)).toBe('chromeAndroid');
        expect(detectPopupBrowser(UA.safariIphone, 5)).toBe('safariIos');
        expect(detectPopupBrowser(UA.chromeIphone, 5)).toBe('chromeIos');
        expect(detectPopupBrowser(UA.firefox, 0)).toBe('firefox');
        expect(detectPopupBrowser('', 0)).toBe('other');
    });

    it('treats an iPad that reports a Mac user agent as iOS', () => {
        expect(detectPopupBrowser(UA.safariMac, 5)).toBe('safariIos');
    });
});

describe('announceClassPopupBlocked', () => {
    it('sends the class link to the layout', () => {
        const seen: string[] = [];
        const onBlocked = (e: Event) => seen.push((e as CustomEvent<{ url: string }>).detail.url);
        window.addEventListener(CLASS_POPUP_BLOCKED_EVENT, onBlocked);
        announceClassPopupBlocked('https://meet.example.com/join?x=1');
        announceClassPopupBlocked('');
        window.removeEventListener(CLASS_POPUP_BLOCKED_EVENT, onBlocked);
        expect(seen).toEqual(['https://meet.example.com/join?x=1']);
    });
});
