import { describe, expect, it } from 'vitest';
import { AxiosError, AxiosHeaders } from 'axios';
import { contentScopeRefusalMessage } from './content-scope';
import { CONTENT_SCOPE_OFF } from '@/lib/content-scope';
import type { ContentScope } from '@/lib/content-scope';

const restricted: ContentScope = {
    enabled: true,
    restricted: true,
    batchIds: ['b1'],
    sharedContent: false,
};
const SERVER_SENTENCE =
    'This lecture is shared by other batches. You can add your own lecture instead.';

const failure = (status: number, method: string, data: unknown, url = BASE) =>
    new AxiosError(
        'Request failed',
        'ERR_BAD_REQUEST',
        { url, method, headers: new AxiosHeaders() },
        null,
        {
            status,
            statusText: '',
            data,
            headers: {},
            config: { url, method, headers: new AxiosHeaders() },
        }
    );
const BASE = 'https://api.example.test/admin-core-service/slide/v1/add-update-document-slide';

describe('contentScopeRefusalMessage', () => {
    it("returns the server's sentence for a refused change by a restricted user", () => {
        expect(
            contentScopeRefusalMessage(failure(403, 'post', { ex: SERVER_SENTENCE }), restricted)
        ).toBe(SERVER_SENTENCE);
        expect(
            contentScopeRefusalMessage(
                failure(403, 'put', { message: SERVER_SENTENCE }),
                restricted
            )
        ).toBe(SERVER_SENTENCE);
    });

    it('stays silent for everyone else and for anything that is not a refused change', () => {
        const refused = failure(403, 'post', { ex: SERVER_SENTENCE });
        expect(contentScopeRefusalMessage(refused, CONTENT_SCOPE_OFF)).toBeUndefined();
        expect(
            contentScopeRefusalMessage(refused, {
                enabled: true,
                restricted: false,
                batchIds: [],
                sharedContent: false,
            })
        ).toBeUndefined();
        expect(
            contentScopeRefusalMessage(failure(403, 'get', { ex: SERVER_SENTENCE }), restricted)
        ).toBeUndefined();
        expect(
            contentScopeRefusalMessage(failure(500, 'post', { ex: 'boom' }), restricted)
        ).toBeUndefined();
        expect(
            contentScopeRefusalMessage(
                failure(
                    403,
                    'post',
                    { ex: SERVER_SENTENCE },
                    'https://api.example.test/auth-service/x'
                ),
                restricted
            )
        ).toBeUndefined();
        expect(contentScopeRefusalMessage(failure(403, 'post', {}), restricted)).toBeUndefined();
        expect(contentScopeRefusalMessage(new Error('nope'), restricted)).toBeUndefined();
    });
});
