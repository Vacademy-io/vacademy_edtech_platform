import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';

const api = vi.hoisted(() => ({
    completeWhatsAppConnect: vi.fn(),
    completeWhatsAppConnectWithPin: vi.fn(),
    disconnectWhatsApp: vi.fn(),
    getWhatsAppConnectHealth: vi.fn(),
}));
const signup = vi.hoisted(() => ({ loadFacebookSdk: vi.fn(), openEmbeddedSignup: vi.fn() }));

vi.mock('@/services/whatsapp-connect-service', () => ({
    ...api,
    whatsAppConnectStatusKey: () => ['status'],
}));
vi.mock('./embedded-signup', () => signup);
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));

import { ConnectWhatsAppCard } from './ConnectWhatsAppCard';

const onChanged = vi.fn();
const show = (status: Parameters<typeof ConnectWhatsAppCard>[0]['status']) =>
    render(
        <QueryClientProvider client={new QueryClient()}>
            <ConnectWhatsAppCard status={status} onChanged={onChanged} />
        </QueryClientProvider>
    );
const offered = () => ({
    available: true,
    app_id: '1',
    config_id: '2',
    origins: [window.location.origin],
});

beforeEach(() => {
    vi.clearAllMocks();
    signup.loadFacebookSdk.mockResolvedValue({});
    signup.openEmbeddedSignup.mockResolvedValue({
        kind: 'granted',
        code: 'c',
        accountId: '11',
        phoneNumberId: '22',
        onPhoneApp: false,
    });
});
afterEach(cleanup);

const clickConnect = async (name = 'connect.newNumber.button') => {
    const button = await screen.findByRole('button', { name });
    await waitFor(() => expect(button).toHaveProperty('disabled', false));
    fireEvent.click(button);
};

describe('ConnectWhatsAppCard', () => {
    it('shows nothing, and loads nothing from Facebook, where it is not offered', () => {
        const { container } = show({ available: false });
        expect(container.innerHTML).toBe('');
        expect(signup.loadFacebookSdk).not.toHaveBeenCalled();
    });

    it('names the right address elsewhere instead of loading Facebook', () => {
        show({ ...offered(), origins: ['https://dash.example.com'] });
        expect(screen.getByText('connect.otherAddress')).toBeTruthy();
        expect(signup.loadFacebookSdk).not.toHaveBeenCalled();
    });

    it('sends the code and ids, then refreshes the page', async () => {
        api.completeWhatsAppConnect.mockResolvedValue({ state: 'CONNECTED' });
        show(offered());
        await clickConnect();
        await waitFor(() => expect(onChanged).toHaveBeenCalled());
        expect(api.completeWhatsAppConnect).toHaveBeenCalledWith({
            code: 'c',
            account_id: '11',
            phone_number_id: '22',
            on_phone_app: false,
            wants_phone_app: false,
        });
        expect(signup.openEmbeddedSignup).toHaveBeenCalledWith({}, '2', false);
    });

    it("connects the phone app's number as such", async () => {
        signup.openEmbeddedSignup.mockResolvedValue({
            kind: 'granted',
            code: 'c',
            onPhoneApp: true,
        });
        api.completeWhatsAppConnect.mockResolvedValue({ state: 'CONNECTED' });
        show(offered());
        await clickConnect('connect.phoneApp.button');
        await waitFor(() => expect(onChanged).toHaveBeenCalled());
        expect(signup.openEmbeddedSignup).toHaveBeenCalledWith({}, '2', true);
        expect(api.completeWhatsAppConnect.mock.calls[0]?.[0]).toMatchObject({
            on_phone_app: true,
            wants_phone_app: true,
        });
    });

    it('can be tried again when the browser blocked the window', async () => {
        signup.openEmbeddedSignup.mockReturnValueOnce(new Promise(() => {}));
        api.completeWhatsAppConnect.mockResolvedValue({ state: 'CONNECTED' });
        show(offered());
        await clickConnect();
        expect(await screen.findByText('connect.windowHint')).toBeTruthy();
        fireEvent.click(screen.getByRole('button', { name: 'connect.retry' }));
        expect(screen.queryByText('connect.windowHint')).toBeNull();
        await clickConnect();
        await waitFor(() => expect(onChanged).toHaveBeenCalled());
    });

    it("shows the server's reason", async () => {
        api.completeWhatsAppConnect.mockRejectedValue({ response: { data: { ex: 'In use' } } });
        show(offered());
        await clickConnect();
        expect(await screen.findByText('In use')).toBeTruthy();
        expect(onChanged).not.toHaveBeenCalled();
    });

    it('asks for an existing PIN', async () => {
        api.completeWhatsAppConnect.mockResolvedValue({ state: 'PIN_NEEDED', session_id: 's' });
        api.completeWhatsAppConnectWithPin.mockResolvedValue({ state: 'CONNECTED' });
        show(offered());
        await clickConnect();
        fireEvent.change(await screen.findByPlaceholderText('connect.pin.placeholder'), {
            target: { value: '12 34 56' },
        });
        fireEvent.click(screen.getByRole('button', { name: 'connect.pin.submit' }));
        await waitFor(() =>
            expect(api.completeWhatsAppConnectWithPin).toHaveBeenCalledWith({
                session_id: 's',
                pin: '123456',
            })
        );
    });

    it('disconnects only after a confirmation', async () => {
        api.getWhatsAppConnectHealth.mockResolvedValue({ working: true });
        api.disconnectWhatsApp.mockResolvedValue(undefined);
        show({ available: false, connection: { display_number: '+91 1', verified_name: 'Demo' } });
        expect(await screen.findByText('connect.working')).toBeTruthy();
        fireEvent.click(screen.getByRole('button', { name: 'connect.disconnect' }));
        expect(api.disconnectWhatsApp).not.toHaveBeenCalled();
        const buttons = await screen.findAllByRole('button', { name: 'connect.disconnect' });
        fireEvent.click(buttons[buttons.length - 1]!);
        await waitFor(() => expect(onChanged).toHaveBeenCalled());
    });
});
