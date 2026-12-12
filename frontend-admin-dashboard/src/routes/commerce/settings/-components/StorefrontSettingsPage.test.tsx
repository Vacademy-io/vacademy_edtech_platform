/**
 * Storefront settings: the site languages are shown with a link to Manage Pages (no editor
 * here), Save sends only the changed section + version and keeps the PUT answer (no refetch), a
 * 409 (stale version or a tag photos still carry) shows the server's sentence with Reload, and a
 * person who cannot write gets no Save.
 */
import type { ReactNode } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { AxiosError } from 'axios';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { COMMERCE_ROLE, resolveCommerceAccess } from '@/lib/commerce/commerce-access';
import type { CommerceAccessState } from '@/lib/commerce/use-commerce-access';

const state = vi.hoisted(() => ({ access: null as unknown }));
const api = vi.hoisted(() => ({ fetchStorefrontSettings: vi.fn(), updateStorefrontSettings: vi.fn() }));

vi.mock('@/lib/commerce/use-commerce-access', () => ({ useCommerceAccess: () => state.access }));
vi.mock('@/services/capabilities', () => ({
    readCurrentInstituteIdSafely: () => 'inst-1',
    syncCapabilitiesOnce: () => Promise.resolve(),
}));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/lib/save-blob', () => ({ saveBlob: vi.fn() }));
vi.mock('@/components/common/layout-container/route-access-guard', () => ({
    NotInPlanPage: () => <div data-testid="locked-page" />,
}));
vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));
vi.mock('@tanstack/react-router', () => ({
    Link: ({ children, className, to }: { children: ReactNode; className?: string; to?: string }) => (
        <a className={className} href={to}>
            {children}
        </a>
    ),
    useNavigate: () => vi.fn(),
}));
vi.mock('./storefront-settings-api', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    fetchStorefrontSettings: api.fetchStorefrontSettings,
    updateStorefrontSettings: api.updateStorefrontSettings,
}));
vi.mock('./RedirectsPanel', () => ({ RedirectsPanel: () => <div data-testid="redirects-panel" /> }));

import { normalizeStorefrontSettings, storefrontSettingsKeys } from './storefront-settings-api';
import { StorefrontSettingsPage } from './StorefrontSettingsPage';

const answer = (version: string, over: Record<string, unknown> = {}) =>
    normalizeStorefrontSettings({
        site: { id: 'cat-1', tag: 'shop', base_locale: 'hi', locales: ['hi', 'en'], editor_path: '/manage-pages/editor/shop' },
        media_tags: ['REAL', 'RENDER'],
        media_tags_configured: true,
        default_media_tags: ['HERO', 'SWATCH', 'SIZE_CHART'],
        lead_tag: 'REAL',
        content_blocks: [{ code: 'care', title: { hi: 'देखभाल', en: 'Care' } }],
        version,
        ...over,
    });

const setAccess = (roles: string[], featureOn = true) => {
    state.access = {
        ...resolveCommerceAccess({ roles, isFeatureOn: () => featureOn }),
        isResolved: true,
    } satisfies CommerceAccessState;
};

const conflict = (ex: string) =>
    new AxiosError('conflict', 'ERR', undefined, undefined, {
        status: 409,
        data: { ex },
        headers: {},
        statusText: '',
        config: {} as never,
    } as never);

let client: QueryClient;
const renderPage = () => {
    client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(
        <QueryClientProvider client={client}>
            <StorefrontSettingsPage />
        </QueryClientProvider>
    );
};
const wait = () => new Promise((resolve) => setTimeout(resolve, 20));
const saveButton = () => screen.getByText('common.save').closest('button') as HTMLButtonElement;

describe('StorefrontSettingsPage', () => {
    beforeEach(() => {
        api.fetchStorefrontSettings.mockReset();
        api.updateStorefrontSettings.mockReset();
        api.fetchStorefrontSettings.mockResolvedValue(answer('v-one'));
    });

    it('catalogue off: the locked page and no request', async () => {
        setAccess(['ADMIN'], false);
        renderPage();
        expect(screen.getByTestId('locked-page')).toBeTruthy();
        await wait();
        expect(api.fetchStorefrontSettings).not.toHaveBeenCalled();
    });

    it('shows the site languages read-only with the Manage Pages link, the tags and the presets', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderPage();
        const site = await screen.findByTestId('storefront-site');
        expect(site.textContent).toContain('hi, en');
        expect(screen.getByText('site.edit').getAttribute('href')).toBe('/manage-pages/editor/shop');
        expect(site.querySelector('input')).toBeNull();
        expect(document.getElementById('lead-REAL')?.getAttribute('data-state')).toBe('checked');
        expect((document.getElementById('preset-en-0') as HTMLInputElement).value).toBe('Care');
        expect(screen.getByTestId('redirects-panel')).toBeTruthy();
        expect(saveButton().disabled).toBe(true);
    });

    it('no site: the empty state', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.fetchStorefrontSettings.mockResolvedValue(answer('v-one', { site: null }));
        renderPage();
        expect(await screen.findByTestId('storefront-no-site')).toBeTruthy();
    });

    it('Save sends only the changed section and the version, and keeps the answer without a refetch', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        const fresh = answer('v-two', { lead_tag: 'RENDER' });
        api.updateStorefrontSettings.mockResolvedValue(fresh);
        renderPage();
        await screen.findByTestId('storefront-site');
        fireEvent.click(document.getElementById('lead-RENDER')!);
        fireEvent.click(saveButton());
        await waitFor(() => expect(api.updateStorefrontSettings).toHaveBeenCalledTimes(1));
        expect(api.updateStorefrontSettings).toHaveBeenCalledWith({
            media_tags: ['REAL', 'RENDER'],
            lead_tag: 'RENDER',
            version: 'v-one',
        });
        await waitFor(() => expect(client.getQueryData(storefrontSettingsKeys.all())).toEqual(fresh));
        expect(api.fetchStorefrontSettings).toHaveBeenCalledTimes(1);
    });

    it('a tag photos still carry: the server sentence with Reload', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        api.updateStorefrontSettings.mockRejectedValue(conflict('TAG_IN_USE: RENDER on 2 photos'));
        renderPage();
        await screen.findByTestId('storefront-site');
        fireEvent.click(screen.getAllByLabelText('tags.remove')[1]!);
        expect(screen.queryByTestId('tag-row-RENDER')).toBeNull();
        fireEvent.click(saveButton());
        expect(await screen.findByText(/RENDER on 2 photos/)).toBeTruthy();
        api.fetchStorefrontSettings.mockResolvedValue(answer('v-three'));
        fireEvent.click(screen.getByText('reload').closest('button')!);
        await waitFor(() => expect(screen.queryByText(/RENDER on 2 photos/)).toBeNull());
        expect(screen.getByTestId('tag-row-RENDER')).toBeTruthy();
    });

    it('a bad preset code blocks Save', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        renderPage();
        await screen.findByTestId('storefront-site');
        fireEvent.click(screen.getByText('blocks.add').closest('button')!);
        fireEvent.click(saveButton());
        expect(await screen.findByText('errors.codeInvalid')).toBeTruthy();
        expect(api.updateStorefrontSettings).not.toHaveBeenCalled();
    });

    it('someone who cannot write sees the values without Save', async () => {
        setAccess([COMMERCE_ROLE.STORE_MANAGER]);
        state.access = { ...(state.access as CommerceAccessState), isManager: false };
        renderPage();
        await screen.findByTestId('storefront-site');
        expect(screen.queryByText('common.save')).toBeNull();
        expect(screen.getByText('readOnly')).toBeTruthy();
        expect((document.getElementById('preset-code-0') as HTMLInputElement).disabled).toBe(true);
    });
});
