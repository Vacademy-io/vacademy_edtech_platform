import { useEffect } from 'react';
import {
    isChunkLoadError,
    isLazyResolverError,
    reloadForChunkError,
    rememberFailedAssetsFrom,
} from '@/lib/chunk-reload';
import { classifyError } from '@/lib/error-classifier';
import { Strokes } from '../design-system/empty-state';
import { GenericErrorPage } from './GenericErrorPage';
import { RuntimeErrorPage } from './RuntimeErrorPage';
import { NetworkErrorPage } from './NetworkErrorPage';
import { OfflineErrorPage } from './OfflineErrorPage';

interface Props {
    error?: unknown;
}

export function SmartErrorPage({ error }: Props) {
    const chunkError = isChunkLoadError(error) || isLazyResolverError(error);

    useEffect(() => {
        if (chunkError) {
            // The chunk URL is only in the message here — hand it over so the
            // recovery can purge its (possibly HTML-poisoned) cache entry.
            rememberFailedAssetsFrom(error);
            reloadForChunkError();
        }
    }, [chunkError, error]);

    if (chunkError) {
        return (
            <div className="flex h-screen w-full select-none flex-col items-center justify-center gap-4 bg-card px-4">
                <Strokes tone="neutral" />
                <p className="text-title text-neutral-900">Getting the latest version…</p>
            </div>
        );
    }

    const category = classifyError(error);

    switch (category) {
        case 'offline':
            return <OfflineErrorPage />;
        case 'network':
            return <NetworkErrorPage />;
        case 'runtime':
            return <RuntimeErrorPage error={error} />;
        default:
            return <GenericErrorPage error={error} />;
    }
}
