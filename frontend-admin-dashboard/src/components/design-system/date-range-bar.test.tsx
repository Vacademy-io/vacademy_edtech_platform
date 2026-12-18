import { fireEvent, render, screen, within } from '@testing-library/react';
import i18next from 'i18next';
import { initReactI18next } from 'react-i18next';
import { beforeAll, describe, expect, it, vi } from 'vitest';
import en from '../../../public/locales/en/dateRangeBar.json';
import { resolveDateRange } from '@/lib/date-range-presets';
import { DateRangeBar, DaysRangeBar } from './date-range-bar';

const choices = () =>
    within(screen.getByRole('group', { name: 'Date range' })).getAllByRole('button');
const names = () => choices().map((b) => b.getAttribute('aria-label'));
const selected = () =>
    choices().find((b) => b.getAttribute('aria-pressed') === 'true')?.getAttribute('aria-label');

describe('DateRangeBar', () => {
    beforeAll(async () => {
        await i18next.use(initReactI18next).init({
            lng: 'en',
            resources: { en: { dateRangeBar: en } },
            interpolation: { escapeValue: false },
        });
    });

    it('shows the same choices everywhere, with page extras before Custom', () => {
        render(
            <DateRangeBar
                value={resolveDateRange('last7')}
                onChange={vi.fn()}
                extraPresets={['next7']}
            />
        );
        expect(names()).toEqual([
            'Today',
            'Last 7 days',
            'Last 15 days',
            'Last 30 days',
            'Next 7 days',
            'Custom',
        ]);
        expect(selected()).toBe('Last 7 days');
    });

    it('applies a quick choice in one click', () => {
        const onChange = vi.fn();
        render(<DateRangeBar value={resolveDateRange('last7')} onChange={onChange} />);
        fireEvent.click(screen.getByRole('button', { name: 'Last 30 days' }));
        expect(onChange).toHaveBeenCalledTimes(1);
        expect(onChange).toHaveBeenCalledWith({ ...resolveDateRange('last30'), preset: 'last30' });
    });

    it('opens the calendar on Custom and changes nothing until Apply', () => {
        const onChange = vi.fn();
        const value = { start: '2026-11-02', end: '2026-11-05' };
        render(<DateRangeBar value={value} onChange={onChange} />);
        expect(selected()).toMatch(/^Custom: /);
        const custom = screen.getByRole('button', { name: /^Custom/ });
        fireEvent.click(custom);
        expect(onChange).not.toHaveBeenCalled();
        fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
        expect(onChange).toHaveBeenCalledWith({ ...value, preset: 'custom' });
    });

    it('blocks a custom range longer than the page allows', () => {
        render(
            <DateRangeBar
                value={{ start: '2026-11-02', end: '2026-11-12' }}
                onChange={vi.fn()}
                maxDays={5}
            />
        );
        fireEvent.click(screen.getByRole('button', { name: /^Custom/ }));
        expect(screen.getByText('Pick at most 5 days')).toBeTruthy();
    });

    it('selects nothing when no date is set and the page has no All time', () => {
        render(
            <DateRangeBar value={{ start: '', end: '' }} onChange={vi.fn()} allowCustom={false} />
        );
        expect(selected()).toBeUndefined();
        expect(names()).not.toContain('Custom');
    });

    it('puts a long list of extras in More, named after the one that is on', () => {
        render(
            <DateRangeBar
                value={resolveDateRange('thisFy')}
                onChange={vi.fn()}
                extraPresets={['last90', 'thisMonth', 'thisFy', 'all']}
            />
        );
        expect(names()).toHaveLength(6);
        expect(names()).toContain('This FY');
        expect(names()).not.toContain('This month');
        expect(selected()).toBe('This FY');
    });

    it('takes typed dates, in either order', () => {
        const onChange = vi.fn();
        render(<DateRangeBar value={{ start: '', end: '' }} onChange={onChange} />);
        fireEvent.click(screen.getByRole('button', { name: /^Custom/ }));
        const [start, end] = screen.getAllByPlaceholderText('DD/MM/YYYY');
        fireEvent.change(start!, { target: { value: '09/03/2026' } });
        fireEvent.change(end!, { target: { value: '01/03/2026' } });
        fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
        expect(onChange).toHaveBeenCalledWith({
            start: '2026-03-01',
            end: '2026-03-09',
            preset: 'custom',
        });
    });

    it('does not add page tabs', () => {
        render(<DateRangeBar value={resolveDateRange('last7')} onChange={vi.fn()} />);
        expect(screen.queryAllByRole('tab')).toHaveLength(0);
    });

    it('offers 24 hours in place of Today where the page can use an exact time', () => {
        const onChange = vi.fn();
        render(<DateRangeBar value={resolveDateRange('last7')} onChange={onChange} exactHours />);
        expect(names()).toEqual([
            'Last 24 hours',
            'Last 7 days',
            'Last 15 days',
            'Last 30 days',
            'Custom',
        ]);
        fireEvent.click(screen.getByRole('button', { name: 'Last 24 hours' }));
        expect(onChange.mock.calls[0]![0].preset).toBe('hour24');
    });

    it('counts 24 hours as 1 day for APIs that take a number of days', () => {
        const onDaysChange = vi.fn();
        render(<DaysRangeBar days={1} onDaysChange={onDaysChange} exactHours />);
        expect(selected()).toBe('Last 24 hours');
        fireEvent.click(screen.getByRole('button', { name: 'Last 15 days' }));
        expect(onDaysChange).toHaveBeenCalledWith(15);
    });

    it.each([
        [false, { start: '2026-03-09', end: '2026-03-09', preset: 'custom' }],
        [true, { start: '2026-03-09', end: '', preset: 'custom' }],
    ])('a start date alone, openEnded=%s', (openEnded, expected) => {
        const onChange = vi.fn();
        render(
            <DateRangeBar
                value={{ start: '', end: '' }}
                onChange={onChange}
                openEnded={openEnded}
            />
        );
        fireEvent.click(screen.getByRole('button', { name: /^Custom/ }));
        const [start] = screen.getAllByPlaceholderText('DD/MM/YYYY');
        fireEvent.change(start!, { target: { value: '09/03/2026' } });
        fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
        expect(onChange).toHaveBeenCalledWith(expected);
    });

    it('has one calendar: no browser date box, and no Apply on a half-typed date', () => {
        render(<DateRangeBar value={{ start: '', end: '' }} onChange={vi.fn()} openEnded />);
        fireEvent.click(screen.getByRole('button', { name: /^Custom/ }));
        expect(document.querySelector('input[type="date"]')).toBeNull();
        const [start, end] = screen.getAllByPlaceholderText('DD/MM/YYYY');
        const apply = () => screen.getByRole('button', { name: 'Apply' }) as HTMLButtonElement;
        fireEvent.change(start!, { target: { value: '09032026' } });
        expect((start as HTMLInputElement).value).toBe('09/03/2026');
        expect(apply().disabled).toBe(false);
        fireEvent.change(end!, { target: { value: '31/02/2026' } });
        expect(apply().disabled).toBe(true);
    });

    it('is compact: short labels, with the dates on Custom once picked', () => {
        render(
            <DateRangeBar value={{ start: '2026-11-02', end: '2026-11-05' }} onChange={vi.fn()} exactHours />
        );
        expect(choices().map((b) => b.textContent)).toEqual([
            '24h',
            '7d',
            '15d',
            '30d',
            '02 Nov – 05 Nov 2026',
        ]);
    });

    it('starts a new range on the first calendar click', () => {
        const onChange = vi.fn();
        render(
            <DateRangeBar value={{ start: '2026-11-02', end: '2026-11-20' }} onChange={onChange} />
        );
        fireEvent.click(screen.getByRole('button', { name: /^Custom/ }));
        fireEvent.click(screen.getByRole('gridcell', { name: '9' }));
        fireEvent.click(screen.getByRole('gridcell', { name: '12' }));
        fireEvent.click(screen.getByRole('button', { name: 'Apply' }));
        expect(onChange).toHaveBeenCalledWith({
            start: '2026-11-09',
            end: '2026-11-12',
            preset: 'custom',
        });
    });
});
