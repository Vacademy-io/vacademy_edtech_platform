import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));

import {
    agentVariables,
    parseZohoReturn,
    toZohoForm,
    toZohoPayload,
    type ZohoAgent,
} from './zoho-crm';

const agent: ZohoAgent = {
    id: 'a1',
    name: 'Asha',
    enabled: true,
    dispositions: ['Interested'],
    variables: ['course'],
};

describe('zoho-crm', () => {
    it('reads the sign-in result only when both parts are there', () => {
        expect(parseZohoReturn('#zoho_session=s1&zoho_proof=p-_1')).toEqual({
            kind: 'approved',
            session: 's1',
            proof: 'p-_1',
        });
        expect(parseZohoReturn('#zoho_error=denied')).toEqual({ kind: 'error', reason: 'denied' });
        expect(parseZohoReturn('#zoho_session=s1')).toBeNull();
        expect(parseZohoReturn('')).toBeNull();
    });

    it('lists the variables to map, without the ones the platform fills', () => {
        expect(
            agentVariables('Hi {{name}}, about {{ Course }}', 'On {{today}} for {{course}}', null)
        ).toEqual(['course']);
    });

    it('starts a new connection in test mode and not calling', () => {
        const form = toZohoForm({ available: true, status: 'CONNECTED' });
        expect(form.test_mode).toBe(true);
        expect(form.auto_call).toBe(false);
    });

    it('drops unset mappings and those of a previous agent', () => {
        const form = {
            ...toZohoForm({ available: true }),
            agent_id: 'a1',
            variable_map: { course: 'Product', city: 'City' },
            status_map: { Interested: 'Contacted', Old_Result: 'Lost Lead' },
        };
        const sent = toZohoPayload(form, agent);
        expect(sent.variable_map).toEqual({ course: 'Product' });
        expect(sent.status_map).toEqual({ Interested: 'Contacted' });
        expect(toZohoPayload({ ...form, module: 'Contacts' }, agent).status_map).toEqual({});
        expect(
            toZohoPayload({ ...form, variable_map: { course: '' } }, agent).variable_map
        ).toEqual({});
    });
});
