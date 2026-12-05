import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';

const root = path.resolve(__dirname, '../../../..');
const source = fs.readFileSync(path.join(__dirname, 'BatchAndSubjectSelection.tsx'), 'utf8');
const used = [...source.matchAll(/\bt\('([^']+)'/g)].map((m) => m[1]!);

const lookup = (catalog: unknown, key: string): unknown =>
    key
        .split('.')
        .reduce<unknown>((node, part) => (node as Record<string, unknown>)?.[part], catalog);

describe('assign-teacher batch and subject picker', () => {
    it.each(fs.readdirSync(path.join(root, 'public/locales')))(
        'every text key exists in the %s catalog',
        (locale) => {
            const file = path.join(
                root,
                'public/locales',
                locale,
                'dashboardBatchAndSubjectSelection.json'
            );
            const catalog = JSON.parse(fs.readFileSync(file, 'utf8'));
            expect(used.length).toBeGreaterThan(0);
            expect(used.filter((key) => typeof lookup(catalog, key) !== 'string')).toEqual([]);
        }
    );
});
