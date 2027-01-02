import { useState } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { beforeAll, describe, expect, it, vi } from 'vitest';

// The real English words, read from the catalog.
vi.mock('react-i18next', async () => {
    const words = (await import('../../../../../../public/locales/en/designSystem.json')).default;
    const read = (key: string) =>
        key
            .split('.')
            .reduce<unknown>((node, part) => (node as Record<string, unknown>)[part], words);
    return { useTranslation: () => ({ t: read }) };
});
vi.mock('@/hooks/use-compact-mode', () => ({ useCompactMode: () => ({ isCompact: false }) }));

import { MultiSelectFilter, type MultiSelectOption } from '../../multi-select-filter';

const STATUSES: MultiSelectOption[] = [
    { value: 'LEAD', label: 'New' },
    { value: 'NOT_AVAILABLE', label: 'Not Available' },
    { value: 'NOT_AVAILABLE_SWITCHED_OFF', label: 'Switched Off', parent: 'NOT_AVAILABLE' },
    { value: 'NOT_AVAILABLE_BUSY', label: 'Busy', parent: 'NOT_AVAILABLE' },
    { value: 'CONVERTED', label: 'Sales Won' },
    { value: 'CONVERTED_FULL', label: 'Full payment', parent: 'CONVERTED' },
];

const onChange = vi.fn();
function Harness({ options }: { options: MultiSelectOption[] }) {
    const [selected, setSelected] = useState<string[]>([]);
    return (
        <MultiSelectFilter
            label="Lead status"
            options={options}
            selected={selected}
            onChange={(v) => {
                onChange(v);
                setSelected(v);
            }}
        />
    );
}

const open = (options = STATUSES) => {
    onChange.mockClear();
    render(<Harness options={options} />);
    fireEvent.click(screen.getByLabelText('Filter by lead status'));
    return screen.getByPlaceholderText('Search…');
};
const type = (input: HTMLElement, value: string) => fireEvent.change(input, { target: { value } });
const shown = () => screen.queryAllByRole('option').map((o) => o.textContent);

describe('MultiSelectFilter with sub-statuses', () => {
    beforeAll(() => {
        // jsdom has neither; cmdk and radix need both.
        global.ResizeObserver = class {
            observe() {}
            unobserve() {}
            disconnect() {}
        };
        Element.prototype.scrollIntoView = vi.fn();
    });

    it('does not show a sub-status of another stage under the matching one', () => {
        type(open(), 'sale');
        expect(shown()).toEqual(['Sales Won', 'Full payment']);
    });

    it('shows the stage a matching sub-status belongs to', () => {
        type(open(), 'switched');
        expect(shown()).toEqual(['Not Available', 'Switched Off']);
    });

    it('picks the matching sub-status on Enter, not its stage', () => {
        const input = open();
        type(input, 'switched');
        fireEvent.keyDown(input, { key: 'Enter' });
        expect(onChange).toHaveBeenCalledWith(['NOT_AVAILABLE_SWITCHED_OFF']);
    });

    it('is back in the original order once the search is cleared', () => {
        const input = open();
        type(input, 'sale');
        type(input, '');
        expect(shown()).toEqual(STATUSES.map((o) => o.label));
    });

    it('says so when nothing matches', () => {
        type(open(), 'zzz');
        expect(shown()).toEqual([]);
        expect(screen.getByText('No matches')).toBeTruthy();
    });

    it('still searches a flat list', () => {
        type(open(STATUSES.filter((o) => !o.parent)), 'sales');
        expect(shown()).toEqual(['Sales Won']);
    });
});
