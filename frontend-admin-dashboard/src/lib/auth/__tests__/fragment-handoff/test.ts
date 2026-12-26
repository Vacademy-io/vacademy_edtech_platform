import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { runInNewContext } from 'node:vm';
import { describe, expect, it } from 'vitest';

// The inline script at the top of index.html, run as written.
function inlineScript() {
    const html = readFileSync(resolve(process.cwd(), 'index.html'), 'utf8');
    const match = html.match(/<script>\s*\/\/ Sign-in hand-off[\s\S]*?<\/script>/);
    if (!match) throw new Error('no hand-off script in index.html');
    return { html, script: match[0].replace(/<\/?script>/g, '') };
}

function runInline(address: string, overrides: Record<string, unknown> = {}) {
    const url = new URL(address, 'https://dash.example');
    const writes: unknown[][] = [];
    runInNewContext(inlineScript().script, {
        location: { search: url.search, pathname: url.pathname, hash: url.hash },
        history: { state: { idx: 2 }, replaceState: (...args: unknown[]) => writes.push(args) },
        URLSearchParams,
        ...overrides,
    });
    return writes;
}

describe('the sign-in hand-off script in index.html', () => {
    it('moves fragment tokens into the query, where the app reads them', () => {
        const writes = runInline('/login/oauth/redirect?state=abc#accessToken=A1&refreshToken=R1');
        expect(writes).toHaveLength(1);
        expect(writes[0]![0]).toEqual({ idx: 2 });
        expect(writes[0]![2]).toBe('/login/oauth/redirect?state=abc&accessToken=A1&refreshToken=R1');
        const query = new URLSearchParams(String(writes[0]![2]).split('?')[1]);
        expect(query.get('accessToken')).toBe('A1');
        expect(query.get('refreshToken')).toBe('R1');
    });

    it('keeps the rest of the fragment', () => {
        expect(runInline('/signup#accessToken=A1&refreshToken=R1&x=1')[0]![2]).toBe(
            '/signup?accessToken=A1&refreshToken=R1#x=1'
        );
    });

    it('leaves query tokens (the current server behaviour) alone', () => {
        expect(runInline('/login/oauth/redirect?accessToken=A1&refreshToken=R1')).toHaveLength(0);
        expect(runInline('/login?accessToken=Q1#accessToken=F1')).toHaveLength(0);
    });

    it('writes nothing on an address without tokens', () => {
        expect(runInline('/dashboard?x=1#section')).toHaveLength(0);
        expect(runInline('/dashboard#accessTokenish=1')).toHaveLength(0);
        expect(runInline('/dashboard')).toHaveLength(0);
    });

    it('never throws', () => {
        const history = {
            state: null,
            replaceState: () => {
                throw new Error('SecurityError');
            },
        };
        expect(() => runInline('/login#accessToken=A1', { history })).not.toThrow();
        expect(() => runInline('/login#accessToken=A1', { URLSearchParams: undefined })).not.toThrow();
    });

    it('is plain ES5 and runs before every other script', () => {
        const { html, script } = inlineScript();
        expect(script.replace(/\/\/.*$/gm, '')).not.toMatch(/=>|`|\b(let|const|class)\b|\.\.\./);
        expect(html.indexOf('<script')).toBe(html.indexOf(script) - '<script>'.length);
    });
});
