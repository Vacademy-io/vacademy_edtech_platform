import { describe, it, expect, vi, beforeAll } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { InvitePickerDropdown } from './InvitePickerDropdown';

const { post } = vi.hoisted(() => ({ post: vi.fn() }));

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { post } }));

const invite = (id: string, name: string, tag: string) => ({
    id,
    name,
    tag,
    status: 'ACTIVE',
    invite_code: `code-${id}`,
});

// Newest first, as the API sorts: the DEFAULT invite is the oldest of 69.
const partners = Array.from({ length: 68 }, (_, i) =>
    invite(`p${i}`, `Partner ${i} · ONE_TIME`, 'SUBORG_LEARNER')
);
const invites = [...partners, invite('def', 'Course Default Invite', 'DEFAULT')];

beforeAll(() => {
    // cmdk needs these in jsdom.
    globalThis.ResizeObserver = class {
        observe() {}
        unobserve() {}
        disconnect() {}
    };
    Element.prototype.scrollIntoView = () => {};
});

const setup = (value: string | null) => {
    post.mockImplementation((url: string) => {
        const size = Number(new URL(url, 'http://x').searchParams.get('pageSize'));
        return Promise.resolve({ data: { content: invites.slice(0, size) } });
    });
    const onValueChange = vi.fn();
    render(
        <QueryClientProvider client={new QueryClient()}>
            <InvitePickerDropdown
                instituteId="i"
                packageSessionId="ps"
                value={value}
                onValueChange={onValueChange}
            />
        </QueryClientProvider>
    );
    return onValueChange;
};

const search = (text: string) =>
    fireEvent.change(screen.getByPlaceholderText('searchPlaceholder'), {
        target: { value: text },
    });

describe('InvitePickerDropdown', () => {
    it('shows the DEFAULT invite as selected in Auto mode, however old it is', async () => {
        const onValueChange = setup(null);
        const trigger = await screen.findByRole('combobox');
        expect(trigger.textContent).toContain('Course Default Invite');
        fireEvent.click(trigger);
        expect(screen.getAllByRole('option')).toHaveLength(69);
        // Picking it again changes nothing.
        fireEvent.click(screen.getAllByRole('option')[0]!);
        expect(onValueChange).not.toHaveBeenCalled();
    });

    it('searches by words in any order and by invite code', async () => {
        const onValueChange = setup(null);
        fireEvent.click(await screen.findByRole('combobox'));
        search('one_time 41');
        expect(screen.getAllByRole('option')).toHaveLength(1);
        search('code-p57');
        const [row] = screen.getAllByRole('option');
        expect(row!.textContent).toContain('Partner 57');
        fireEvent.click(row!);
        expect(onValueChange).toHaveBeenCalledWith('p57', 'Partner 57 · ONE_TIME');
    });

    it('returns to Auto when the DEFAULT invite is picked again', async () => {
        const onValueChange = setup('p3');
        fireEvent.click(await screen.findByRole('combobox'));
        search('default invite');
        fireEvent.click(screen.getAllByRole('option')[0]!);
        expect(onValueChange).toHaveBeenCalledWith(null, undefined);
    });
});
