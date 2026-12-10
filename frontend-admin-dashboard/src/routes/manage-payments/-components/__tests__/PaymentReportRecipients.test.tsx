import { describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach } from 'vitest';
import { PaymentReportRecipients, type TeamMember } from '../PaymentReportRecipients';

afterEach(cleanup);

const team: TeamMember[] = [
    { id: 'a', name: 'Asha Rao', email: 'asha@x.com', mobile: '9000000001', roles: ['ADMIN'] },
    { id: 'b', name: 'Bala Iyer', email: 'bala@x.com', mobile: null, roles: ['TEACHER'] },
    { id: 'c', name: 'Chitra Nair', email: null, mobile: '9000000003', roles: ['COUNSELLOR'] },
    { id: 'd', name: 'Deepak Rao', email: 'deepak@x.com', mobile: '9000000004', roles: ['TEACHER'] },
];

const setup = (over: Partial<React.ComponentProps<typeof PaymentReportRecipients>> = {}) => {
    const onToggle = vi.fn();
    const onToggleMany = vi.fn();
    render(
        <PaymentReportRecipients
            team={team}
            loading={false}
            emailIds={new Set(['a'])}
            whatsappIds={new Set()}
            whatsappAvailable
            onToggle={onToggle}
            onToggleMany={onToggleMany}
            {...over}
        />,
    );
    return { onToggle, onToggleMany };
};

describe('PaymentReportRecipients', () => {
    it('searches by name, email and phone', () => {
        setup();
        const box = screen.getByLabelText('Search team members');
        fireEvent.change(box, { target: { value: 'rao' } });
        expect(screen.getByText(/Asha Rao/)).toBeTruthy();
        expect(screen.getByText(/Deepak Rao/)).toBeTruthy();
        expect(screen.queryByText(/Bala Iyer/)).toBeNull();
        expect(screen.getByText('2 of 4 shown')).toBeTruthy();
        fireEvent.change(box, { target: { value: '9000000003' } });
        expect(screen.getByText(/Chitra Nair/)).toBeTruthy();
        expect(screen.queryByText(/Asha Rao/)).toBeNull();
    });

    it('filters by role', () => {
        setup();
        fireEvent.change(screen.getByLabelText('Filter by role'), { target: { value: 'TEACHER' } });
        expect(screen.getByText(/Bala Iyer/)).toBeTruthy();
        expect(screen.getByText(/Deepak Rao/)).toBeTruthy();
        expect(screen.queryByText(/Asha Rao/)).toBeNull();
    });

    it('"everyone shown" acts only on the people currently shown and who can be reached', () => {
        const { onToggleMany } = setup({ emailIds: new Set() });
        fireEvent.change(screen.getByLabelText('Filter by role'), { target: { value: 'TEACHER' } });
        fireEvent.click(screen.getByLabelText('Email everyone shown'));
        expect(onToggleMany).toHaveBeenCalledWith('email', true, ['b', 'd']);
        // WhatsApp: Bala has no mobile number, so only Deepak is eligible.
        fireEvent.click(screen.getByLabelText('WhatsApp everyone shown'));
        expect(onToggleMany).toHaveBeenLastCalledWith('whatsapp', true, ['d']);
    });

    it('cannot tick Email without an email or WhatsApp without a mobile number', () => {
        const { onToggle } = setup();
        const chitraEmail = screen.getByLabelText('Chitra Nair email') as HTMLButtonElement;
        const balaWhatsApp = screen.getByLabelText('Bala Iyer whatsapp') as HTMLButtonElement;
        expect(chitraEmail.disabled).toBe(true);
        expect(balaWhatsApp.disabled).toBe(true);
        fireEvent.click(screen.getByLabelText('Asha Rao whatsapp'));
        expect(onToggle).toHaveBeenCalledWith('whatsapp', 'a');
    });

    it('switches the WhatsApp column off while WhatsApp is not connected', () => {
        setup({ whatsappAvailable: false });
        expect((screen.getByLabelText('Asha Rao whatsapp') as HTMLButtonElement).disabled).toBe(true);
        expect((screen.getByLabelText('WhatsApp everyone shown') as HTMLButtonElement).disabled).toBe(true);
        expect((screen.getByLabelText('Asha Rao email') as HTMLButtonElement).disabled).toBe(false);
    });

    it('can show only the people already ticked', () => {
        setup({ emailIds: new Set(['d']), whatsappIds: new Set(['a']) });
        fireEvent.click(screen.getByText('Show only the people I have ticked'));
        expect(screen.getByText(/Asha Rao/)).toBeTruthy();
        expect(screen.getByText(/Deepak Rao/)).toBeTruthy();
        expect(screen.queryByText(/Bala Iyer/)).toBeNull();
    });
});
