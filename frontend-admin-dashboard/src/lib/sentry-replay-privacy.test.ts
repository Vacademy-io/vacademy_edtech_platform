import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { REPLAY_PRIVACY } from './sentry-replay-privacy';

describe('what an error recording may hold', () => {
    it('leaves out text, typed values and media', () => {
        expect(REPLAY_PRIVACY).toEqual({
            maskAllText: true,
            maskAllInputs: true,
            blockAllMedia: true,
        });
    });

    it('is what the app starts its recordings with, and nothing else', () => {
        const entry = readFileSync(resolve(process.cwd(), 'src/index.tsx'), 'utf8');
        expect(entry).toContain('Sentry.replayIntegration(REPLAY_PRIVACY)');
        expect(entry.match(/replayIntegration\(/g)).toHaveLength(1);
        expect(entry).not.toMatch(/maskAllText|maskAllInputs|blockAllMedia/);
    });
});
