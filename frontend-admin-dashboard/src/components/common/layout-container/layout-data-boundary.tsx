import { Component, Suspense, useCallback, useSyncExternalStore, type ReactNode } from 'react';
import { QueryErrorResetBoundary, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { isAxiosError } from 'axios';
import { useTranslation } from 'react-i18next';
import { WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { classifyError } from '@/lib/error-classifier';
import { handleGetAdminDetails } from '@/services/student-list-section/getAdminDetails';

/** First automatic retry after a failed load; each later one waits twice as long, up to the cap. */
const AUTO_RETRY_MS = 20_000;
const AUTO_RETRY_MAX_MS = 5 * 60_000;

/** Gateway / unavailable / timeout: the server or the path to it, not the request itself. */
const TRANSIENT_STATUSES = new Set([502, 503, 504]);

/**
 * A request that got no answer (offline, timeout, blocked) or a transient gateway error — worth
 * retrying. Anything else (401/403/404, a 500, a bug in our own code) still reaches the page's
 * error screen exactly as before, after the axios interceptor's own auth handling.
 */
export const isLoadFailure = (error: unknown): boolean => {
    if (isAxiosError(error)) {
        const status = error.response?.status;
        return status === undefined || TRANSIENT_STATUSES.has(status);
    }
    const category = classifyError(error);
    return category === 'network' || category === 'offline';
};

interface LoadBoundaryProps {
    children: ReactNode;
    /** Stands in for the children while their data cannot be loaded, and while it is retried. */
    fallback: (state: { retrying: boolean }) => ReactNode;
    /** Changing this retries a failed load, so one Retry button can serve several boundaries. */
    retryKey: number;
    resetQueries: () => void;
}

interface LoadBoundaryState {
    error: unknown;
    /** Once a load has failed, a retry suspends here instead of blanking the whole page. */
    failedOnce: boolean;
}

class LoadBoundary extends Component<LoadBoundaryProps, LoadBoundaryState> {
    state: LoadBoundaryState = { error: null, failedOnce: false };

    private retryTimer: ReturnType<typeof setTimeout> | undefined;

    private autoRetries = 0;

    static getDerivedStateFromError(error: unknown): Partial<LoadBoundaryState> {
        return { error, failedOnce: true };
    }

    componentDidMount() {
        window.addEventListener('online', this.retryIfFailed);
        // A failure on the very first load commits as a mount, not an update.
        if (this.state.error) this.scheduleAutoRetry();
    }

    componentDidUpdate(prevProps: LoadBoundaryProps, prevState: LoadBoundaryState) {
        if (prevProps.retryKey !== this.props.retryKey) this.retryIfFailed();
        if (this.state.error && !prevState.error) this.scheduleAutoRetry();
    }

    componentWillUnmount() {
        window.removeEventListener('online', this.retryIfFailed);
        clearTimeout(this.retryTimer);
    }

    scheduleAutoRetry() {
        clearTimeout(this.retryTimer);
        const delay = Math.min(AUTO_RETRY_MS * 2 ** this.autoRetries, AUTO_RETRY_MAX_MS);
        this.autoRetries += 1;
        this.retryTimer = setTimeout(this.retryIfFailed, delay);
    }

    retryIfFailed = () => {
        if (!this.state.error) return;
        clearTimeout(this.retryTimer);
        this.props.resetQueries();
        this.setState({ error: null });
    };

    render() {
        const { error, failedOnce } = this.state;
        if (error) {
            // Not a connection problem: let it reach the page's error screen, as before.
            if (!isLoadFailure(error)) throw error;
            return this.props.fallback({ retrying: false });
        }
        // Before any failure, loading behaves exactly as before (the page's own loader).
        if (!failedOnce) return this.props.children;
        return (
            <Suspense fallback={this.props.fallback({ retrying: true })}>
                {this.props.children}
            </Suspense>
        );
    }
}

/**
 * For the navbar and sidebar, which load the institute and admin details: when that load gets
 * no answer, only they are replaced (see LayoutLoadBanner) instead of the whole screen, and they
 * retry by themselves — after 20 s, backing off to every 5 min — when the connection comes back,
 * and when `retryKey` changes. Keep the page itself behind useShellDataMissing().
 */
export const LayoutDataBoundary = (props: Omit<LoadBoundaryProps, 'resetQueries'>) => (
    <QueryErrorResetBoundary>
        {({ reset }) => <LoadBoundary {...props} resetQueries={reset} />}
    </QueryErrorResetBoundary>
);

/** Prefix of useInstituteQuery's key (versioned suffix), as invalidateInstituteDetails matches it. */
const INSTITUTE_QUERY_PREFIX = ['GET_BOTH_INSTITUTE_APIS'];

/** Not in the cache yet counts as missing: the navbar creates its queries one after the other. */
const hasNoData = (client: QueryClient, queryKey: readonly unknown[], exact: boolean) =>
    client.getQueryCache().find({ queryKey, exact })?.state.data === undefined;

/**
 * True while the shell's institute or admin details are missing. The navbar's suspense queries
 * (same keys as here) normally hold the whole route until both arrive; once a LayoutDataBoundary
 * has caught a failed load that no longer happens, so the page must wait on this instead: the
 * institute store and the route guard's view of the sidebar (locked pages) come from this data.
 * Read from the query cache during render, so the page never mounts — not even for one commit —
 * without it. Before any failure this changes nothing: while it is true the navbar is suspended,
 * so nothing below the route's own loader is shown.
 */
export const useShellDataMissing = (): boolean => {
    const client = useQueryClient();
    const adminDetailsKey = handleGetAdminDetails().queryKey;
    const adminDetailsHash = JSON.stringify(adminDetailsKey);
    const subscribe = useCallback(
        (onChange: () => void) => client.getQueryCache().subscribe(onChange),
        [client]
    );
    const getSnapshot = useCallback(
        () =>
            hasNoData(client, INSTITUTE_QUERY_PREFIX, false) ||
            hasNoData(client, JSON.parse(adminDetailsHash) as unknown[], true),
        [client, adminDetailsHash]
    );
    return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
};

/** Thin strip in place of the navbar while the shell's data cannot be loaded. */
export const LayoutLoadBanner = ({
    retrying,
    onRetry,
}: {
    retrying: boolean;
    onRetry: () => void;
}) => {
    const { t } = useTranslation('navbar');
    return (
        <div
            role="status"
            className="border-b border-warning-200 bg-warning-50 py-2 text-caption text-warning-700"
        >
            <div className="flex w-full items-center justify-between gap-3 px-4">
                <span className="flex min-w-0 items-center gap-1">
                    <WarningCircle size={14} weight="fill" className="shrink-0" />
                    {t('loadFailed.message', {
                        defaultValue:
                            "Couldn't load your account details. Check your internet connection.",
                    })}
                </span>
                <MyButton buttonType="secondary" scale="small" disable={retrying} onClick={onRetry}>
                    {retrying
                        ? t('loadFailed.retrying', { defaultValue: 'Retrying…' })
                        : t('loadFailed.retry', { defaultValue: 'Retry' })}
                </MyButton>
            </div>
        </div>
    );
};

/** Stands in for the page while the shell's data is missing (the page must not open without it). */
export const LayoutLoadWaiting = () => {
    const { t } = useTranslation('navbar');
    return (
        <p role="status" className="px-4 py-16 text-center text-body text-neutral-500">
            {t('loadFailed.pageWaiting', {
                defaultValue: 'This page will open as soon as your account details load.',
            })}
        </p>
    );
};
