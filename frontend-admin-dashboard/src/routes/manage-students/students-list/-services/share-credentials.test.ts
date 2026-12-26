import { AxiosError } from 'axios';
import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: { post: vi.fn() } }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));

import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { buildShareCredentials } from './share-credentials';

const post = vi.mocked(authenticatedAxiosInstance.post);
const share = buildShareCredentials(((key: string) => key) as never);

const refused = (status: number, data: unknown) =>
    new AxiosError('Request failed', 'ERR_BAD_REQUEST', undefined, undefined, {
        status,
        data,
    } as never);

afterEach(() => {
    post.mockReset();
});

describe('sharing login details with a template', () => {
    it('gives the sentence of the server when it refuses the send', async () => {
        post.mockRejectedValue(
            refused(403, {
                ex: 'This person does not belong to this institute',
                responseCode: '403',
            })
        );

        expect(await share({ userIds: ['u1'], mode: 'TEMPLATE' })).toEqual({
            sent: 0,
            failed: 1,
            message: 'This person does not belong to this institute',
        });
    });

    it('gives no sentence when the server gave none', async () => {
        post.mockRejectedValueOnce(new AxiosError('Network Error', 'ERR_NETWORK'))
            .mockRejectedValueOnce(refused(502, '<html></html>'))
            .mockRejectedValueOnce(new Error('unexpected'));

        const summary = await share({ userIds: ['u1', 'u2', 'u3'], mode: 'TEMPLATE' });
        expect(summary).toEqual({ sent: 0, failed: 3, message: undefined });
    });

    it('keeps the first sentence of a batch and counts the sends that went out', async () => {
        post.mockResolvedValueOnce({ data: { sent_channels: ['EMAIL'], message: 'Sent' } })
            .mockResolvedValueOnce({ data: { sent_channels: [], message: 'Nothing was sent.' } })
            .mockRejectedValueOnce(refused(403, { ex: 'Refused' }));

        const summary = await share({ userIds: ['u1', 'u2', 'u3'], mode: 'TEMPLATE' });
        expect(summary).toEqual({ sent: 1, failed: 2, message: 'Nothing was sent.' });
    });
});
