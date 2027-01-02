/**
 * A "save the latest value, a moment after the last change" queue.
 *
 * - `push(value)` (re)starts the debounce timer; only the newest value is kept.
 * - `flush()` saves right now (used before leaving a slide, on exit and when
 *   the tab is hidden) and resolves true when nothing is left unsaved.
 * - A failed save keeps the value and retries on its own with a growing delay,
 *   so a dropped connection never loses work; a newer push always wins.
 *
 * Pure (timers are injectable) and free of app imports.
 */

export type SaverState = 'idle' | 'pending' | 'saving' | 'retrying';

export interface DebouncedSaverOptions<T> {
    delayMs: number;
    save: (value: T) => Promise<unknown>;
    /** First retry delay after a failed save. Doubles up to `maxRetryMs`. */
    retryMs?: number;
    maxRetryMs?: number;
    onStateChange?: (state: SaverState) => void;
}

export interface DebouncedSaver<T> {
    push(value: T): void;
    /** Try to save now. Resolves true when everything pushed so far is saved. */
    flush(): Promise<boolean>;
    hasUnsaved(): boolean;
    getState(): SaverState;
    /** Stop all timers. Unsaved values are dropped — flush first if they matter. */
    dispose(): void;
}

export function createDebouncedSaver<T>(options: DebouncedSaverOptions<T>): DebouncedSaver<T> {
    const retryMs = options.retryMs || 3000;
    const maxRetryMs = options.maxRetryMs || 30000;

    let latest: T | undefined;
    let dirty = false;
    let failures = 0;
    let disposed = false;
    let timer: ReturnType<typeof setTimeout> | null = null;
    let inFlight: Promise<boolean> | null = null;
    let state: SaverState = 'idle';

    function setState(next: SaverState) {
        if (state === next) return;
        state = next;
        if (options.onStateChange) options.onStateChange(next);
    }

    function clearTimer() {
        if (timer !== null) {
            clearTimeout(timer);
            timer = null;
        }
    }

    function schedule(ms: number) {
        clearTimer();
        if (disposed) return;
        timer = setTimeout(function () {
            timer = null;
            run();
        }, ms);
    }

    function run(): Promise<boolean> {
        if (inFlight) {
            // Let the running save finish, then send whatever arrived meanwhile.
            return inFlight.then(function (): boolean | Promise<boolean> {
                return dirty && !disposed ? run() : !dirty;
            });
        }
        if (!dirty) return Promise.resolve(true);
        clearTimer();
        const sending = latest as T;
        dirty = false;
        setState('saving');
        let attempt: Promise<unknown>;
        try {
            attempt = Promise.resolve(options.save(sending));
        } catch (e) {
            attempt = Promise.reject(e);
        }
        const flight: Promise<boolean> = attempt
            .then(
                function () {
                    failures = 0;
                    return true;
                },
                function () {
                    failures += 1;
                    // Keep the value for the retry unless a newer one came in.
                    if (!dirty) {
                        latest = sending;
                        dirty = true;
                    }
                    return false;
                }
            )
            .then(function (ok) {
                inFlight = null;
                if (!dirty) {
                    setState('idle');
                } else if (ok) {
                    // A newer value was pushed while saving.
                    setState('pending');
                    if (timer === null) schedule(options.delayMs);
                } else {
                    setState('retrying');
                    if (timer === null) {
                        schedule(Math.min(maxRetryMs, retryMs * Math.pow(2, failures - 1)));
                    }
                }
                return ok;
            });
        inFlight = flight;
        return flight;
    }

    return {
        push: function (value: T) {
            if (disposed) return;
            latest = value;
            dirty = true;
            if (!inFlight) setState(failures > 0 ? 'retrying' : 'pending');
            schedule(options.delayMs);
        },
        flush: function () {
            return run();
        },
        hasUnsaved: function () {
            return dirty || inFlight !== null;
        },
        getState: function () {
            return state;
        },
        dispose: function () {
            disposed = true;
            clearTimer();
        },
    };
}
