import { Component, Suspense, useEffect, useState, type ReactNode } from 'react';
import { act, fireEvent, render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider, useSuspenseQuery } from '@tanstack/react-query';
import { AxiosError, AxiosHeaders, type AxiosResponse } from 'axios';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
    LayoutDataBoundary,
    LayoutLoadBanner,
    LayoutLoadWaiting,
    isLoadFailure,
    useShellDataMissing,
} from './layout-data-boundary';

vi.mock('react-i18next', () => ({
    useTranslation: () => ({
        t: (key: string, options?: { defaultValue?: string }) => options?.defaultValue ?? key,
    }),
}));

vi.mock('@/services/student-list-section/getAdminDetails', () => ({
    handleGetAdminDetails: () => ({ queryKey: ['GET_ADMIN_DETAILS', 'user-1'] }),
}));

const networkError = () => new AxiosError('Network Error', 'ERR_NETWORK');

const httpError = (status: number) =>
    new AxiosError(`Request failed with status code ${status}`, 'ERR_BAD_RESPONSE', undefined, {}, {
        status,
        statusText: '',
        headers: {},
        config: { headers: new AxiosHeaders() },
        data: {},
    } as AxiosResponse);

class PageErrorScreen extends Component<{ children: ReactNode }, { error: Error | null }> {
    state = { error: null as Error | null };
    static getDerivedStateFromError(error: Error) {
        return { error };
    }
    render() {
        return this.state.error ? (
            <p>page error: {this.state.error.message}</p>
        ) : (
            this.props.children
        );
    }
}

/** Stands in for the navbar: the same two shell queries, by the same keys. */
const Navbar = ({ fetchInstitute }: { fetchInstitute: () => Promise<string> }) => {
    const { data: institute } = useSuspenseQuery({
        queryKey: ['GET_BOTH_INSTITUTE_APIS', 'v4'],
        queryFn: fetchInstitute,
    });
    const { data: admin } = useSuspenseQuery({
        queryKey: ['GET_ADMIN_DETAILS', 'user-1'],
        queryFn: () => Promise.resolve('Admin User'),
    });
    return (
        <p>
            navbar: {institute} / {admin}
        </p>
    );
};

const PageContent = ({ onMount }: { onMount: () => void }) => {
    useEffect(onMount, [onMount]);
    return <p>page content</p>;
};

/** Mirrors LayoutContainer: navbar in the boundary, page behind useShellDataMissing. */
const Layout = ({
    fetchInstitute,
    onPageMount,
}: {
    fetchInstitute: () => Promise<string>;
    onPageMount: () => void;
}) => {
    const [retryKey, setRetryKey] = useState(0);
    const shellDataMissing = useShellDataMissing();
    return (
        <>
            <LayoutDataBoundary
                retryKey={retryKey}
                fallback={({ retrying }) => (
                    <LayoutLoadBanner
                        retrying={retrying}
                        onRetry={() => setRetryKey((key) => key + 1)}
                    />
                )}
            >
                <Navbar fetchInstitute={fetchInstitute} />
            </LayoutDataBoundary>
            {shellDataMissing ? <LayoutLoadWaiting /> : <PageContent onMount={onPageMount} />}
        </>
    );
};

const renderLayout = (fetchInstitute: () => Promise<string>) => {
    const onPageMount = vi.fn();
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
        <QueryClientProvider client={client}>
            <PageErrorScreen>
                <Suspense fallback={<p>route loading</p>}>
                    <Layout fetchInstitute={fetchInstitute} onPageMount={onPageMount} />
                </Suspense>
            </PageErrorScreen>
        </QueryClientProvider>
    );
    return { onPageMount };
};

const BANNER = /Couldn't load your account details/;

describe('isLoadFailure', () => {
    it.each([
        ['no answer', networkError(), true],
        ['502', httpError(502), true],
        ['503', httpError(503), true],
        ['504', httpError(504), true],
        ['500', httpError(500), false],
        ['401', httpError(401), false],
        ['403', httpError(403), false],
        ['404', httpError(404), false],
        ['browser fetch failure', new TypeError('Failed to fetch'), true],
        [
            'our own crash',
            new TypeError("Cannot read properties of undefined (reading 'refetch')"),
            false,
        ],
    ])('%s → %s', (_, error, expected) => {
        expect(isLoadFailure(error)).toBe(expected);
    });
});

describe('LayoutDataBoundary + useShellDataMissing', () => {
    afterEach(() => {
        vi.useRealTimers();
        vi.restoreAllMocks();
    });

    it('shows a banner, keeps the page unmounted, and opens it after Retry', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const fetchInstitute = vi
            .fn(() => Promise.resolve('Demo Institute'))
            .mockRejectedValueOnce(networkError());
        const { onPageMount } = renderLayout(fetchInstitute);

        expect(await screen.findByText(BANNER)).toBeTruthy();
        expect(screen.getByText(/This page will open as soon as/)).toBeTruthy();
        expect(screen.queryByText(/page error/)).toBeNull();
        // Not even for one commit: its effects (requests, redirects) must not run without the data.
        expect(onPageMount).not.toHaveBeenCalled();

        await act(async () => {
            fireEvent.click(screen.getByText('Retry'));
        });
        expect(await screen.findByText('navbar: Demo Institute / Admin User')).toBeTruthy();
        expect(await screen.findByText('page content')).toBeTruthy();
        expect(onPageMount).toHaveBeenCalledTimes(1);
        expect(fetchInstitute).toHaveBeenCalledTimes(2);
    });

    it('retries by itself after a failure on the very first load', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        vi.useFakeTimers({ shouldAdvanceTime: true });
        const fetchInstitute = vi
            .fn(() => Promise.resolve('Demo Institute'))
            .mockRejectedValueOnce(networkError());
        renderLayout(fetchInstitute);

        expect(await screen.findByText(BANNER)).toBeTruthy();
        await act(async () => {
            await vi.advanceTimersByTimeAsync(20_000);
        });
        expect(await screen.findByText('page content')).toBeTruthy();
        expect(fetchInstitute).toHaveBeenCalledTimes(2);
    });

    it('retries when the connection comes back', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const fetchInstitute = vi
            .fn(() => Promise.resolve('Demo Institute'))
            .mockRejectedValueOnce(networkError());
        renderLayout(fetchInstitute);

        expect(await screen.findByText(BANNER)).toBeTruthy();
        await act(async () => {
            window.dispatchEvent(new Event('online'));
        });
        expect(await screen.findByText('page content')).toBeTruthy();
    });

    it.each([
        ['a 403', httpError(403)],
        ['a 500', httpError(500)],
        [
            'a crash in our own code',
            new TypeError("Cannot read properties of undefined (reading 'refetch')"),
        ],
    ])('sends %s to the page error screen, as before', async (_, error) => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const { onPageMount } = renderLayout(() => Promise.reject(error));

        expect(await screen.findByText(/page error:/)).toBeTruthy();
        expect(screen.queryByText(BANNER)).toBeNull();
        expect(onPageMount).not.toHaveBeenCalled();
    });
});
