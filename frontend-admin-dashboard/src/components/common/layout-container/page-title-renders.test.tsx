// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest';
import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { PageTitle } from '@/components/design-system/page-header';
import { usePageTitleStore } from '@/stores/layout-container/usePageTitleStore';

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }));

describe('PageTitle', () => {
    it('settles even on a page that reads the whole store', async () => {
        let renders = 0;
        const Page = () => {
            // No selector, so any change renders the page. Pages here do this.
            usePageTitleStore();
            renders += 1;
            return <PageTitle>Recent leads</PageTitle>;
        };
        render(<Page />);
        await new Promise((resolve) => setTimeout(resolve, 50));
        expect(screen.getByRole('heading')).toHaveTextContent('Recent leads');
        expect(usePageTitleStore.getState().pageTitle).toBe('Recent leads');
        expect(renders).toBeLessThan(6);
    });

    it('does not tell anyone about a value the store already has', () => {
        const heard = vi.fn();
        usePageTitleStore.getState().setPageTitle('Leads');
        const stop = usePageTitleStore.subscribe(heard);
        usePageTitleStore.getState().setPageTitle('Leads');
        usePageTitleStore
            .getState()
            .setPageTitleInView(usePageTitleStore.getState().pageTitleInView);
        expect(heard).not.toHaveBeenCalled();
        stop();
    });
});
