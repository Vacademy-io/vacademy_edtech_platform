export type ErrorCategory = 'network' | 'offline' | 'runtime' | 'chunk' | 'unknown';

export function classifyError(error: unknown): ErrorCategory {
    if (!error) return 'unknown';

    if (typeof navigator !== 'undefined' && !navigator.onLine) {
        return 'offline';
    }

    const err = error as { name?: string; message?: string };
    const name = err.name ?? '';
    const message = (err.message ?? (typeof error === 'string' ? error : '')).toLowerCase();

    if (
        name === 'ChunkLoadError' ||
        message.includes('failed to fetch dynamically imported module') ||
        message.includes('importing a module script failed') ||
        message.includes('unable to preload css')
    ) {
        return 'chunk';
    }

    // Browsers emit TypeError: "Failed to fetch" for both CORS blocks and network failures.
    // There is no way to distinguish CORS from a downed server from client JS — both show
    // the same opaque error. We surface both as the "couldn't reach the server" page.
    //
    // Match the exact browser/axios wording only. A bare "fetch" also matched our own crashes
    // ("Cannot read properties of undefined (reading 'refetch')"), which then showed as a
    // network page and hid the real bug.
    if (
        message.includes('failed to fetch') || // Chrome, Edge
        message.includes('networkerror') || // Firefox: "NetworkError when attempting to fetch resource."
        message === 'load failed' || // Safari
        message.includes('network error') || // axios
        message.includes('network request failed') ||
        message.includes('cors') ||
        message.includes('err_network') ||
        message.includes('err_internet_disconnected') ||
        message.includes('err_connection_refused') ||
        (message.startsWith('timeout of ') && message.endsWith(' exceeded')) // axios timeout
    ) {
        return 'network';
    }

    if (
        name === 'TypeError' ||
        name === 'ReferenceError' ||
        name === 'RangeError' ||
        name === 'SyntaxError' ||
        name === 'URIError' ||
        name === 'EvalError'
    ) {
        return 'runtime';
    }

    return 'unknown';
}
