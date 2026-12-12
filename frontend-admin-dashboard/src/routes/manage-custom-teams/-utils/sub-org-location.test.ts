import { describe, expect, it } from 'vitest';
import {
    locationCreatePayload,
    locationUpdatePayload,
    toSubOrgLocation,
} from './sub-org-location';

describe('sub-org location payloads', () => {
    it('create sends only the fields that were filled in, trimmed', () => {
        expect(locationCreatePayload({ city: '  Pune ', state: '', pincode: '411001' })).toEqual({
            city: 'Pune',
            pin_code: '411001',
        });
        expect(locationCreatePayload({})).toEqual({});
        expect(locationCreatePayload({ city: '   ', state: undefined })).toEqual({});
    });

    it('edit sends nothing when nothing changed', () => {
        const loaded = toSubOrgLocation({ city: 'Pune', state: 'MH', pincode: null });
        expect(locationUpdatePayload({ ...loaded }, loaded)).toEqual({});
        expect(locationUpdatePayload({ ...loaded, city: ' Pune ' }, loaded)).toEqual({});
    });

    it('edit sends only the changed fields, and "" for a field that was emptied', () => {
        const loaded = toSubOrgLocation({ city: 'Pune', state: 'MH', pincode: '411001' });
        expect(
            locationUpdatePayload({ city: 'Mumbai', state: 'MH', pincode: '' }, loaded)
        ).toEqual({ city: 'Mumbai', pin_code: '' });
    });

    it('reads missing or null fields as blank', () => {
        expect(toSubOrgLocation(undefined)).toEqual({ city: '', state: '', pincode: '' });
        expect(toSubOrgLocation({ city: null, state: ' KA ' })).toEqual({
            city: '',
            state: 'KA',
            pincode: '',
        });
    });
});
