import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/constants/urls', () => ({ BASE_URL: 'https://api.test' }));
vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));
vi.mock('sonner', () => ({ toast: { error: vi.fn() } }));

import { handleOAuthLogin } from '@/hooks/login/oauth-login';

describe('admin social sign-in state', () => {
    const realLocation = window.location;
    afterEach(() => {
        Object.defineProperty(window, 'location', { value: realLocation, configurable: true });
    });

    it('says this page can show the second sign-in step', () => {
        const location = { origin: 'https://admin.test', href: '' };
        Object.defineProperty(window, 'location', { value: location, configurable: true });
        handleOAuthLogin('github');
        const url = new URL(location.href);
        expect(url.pathname).toBe('/auth-service/oauth2/authorization/github');
        const state = JSON.parse(atob(url.searchParams.get('state') as string));
        expect(state).toMatchObject({
            sign_in_step: 1,
            user_type: 'admin',
            account_type: 'login',
            from: 'https://admin.test/login/oauth/redirect?assess=false&lms=false',
        });
    });
});
