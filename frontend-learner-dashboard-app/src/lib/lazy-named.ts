import { lazy, type ComponentType, type LazyExoticComponent } from "react";

/**
 * React.lazy for a NAMED export: `lazyNamed(() => import("./Page"), "Page")`.
 *
 * Use this instead of `lazy(() => import("./Page").then((m) => ({ default: m.Page })))`.
 * That form crashes when one of the chunk's files fails to download: our
 * stale-tab handler (chunk-reload.ts) cancels Vite's `vite:preloadError` and
 * reloads the page, and Vite then RESOLVES the import with `undefined`
 * instead of rejecting. `m.Page` throws a TypeError ("undefined is not an
 * object (evaluating 'e.Page')" on Safari) that the chunk-error filters do
 * not recognise, so it hits the error boundary and Sentry while the reload
 * is already on its way.
 *
 * An undefined module only happens when that reload was triggered (if the
 * reload budget is spent the error is not cancelled and the import rejects
 * as usual), so this keeps the Suspense fallback up until the page reloads.
 */
export function lazyNamed<K extends string, C extends ComponentType<any>>(
  load: () => Promise<Record<K, C>>,
  name: K,
): LazyExoticComponent<C> {
  return lazy(() =>
    load().then((mod) =>
      mod ? { default: mod[name] } : new Promise<{ default: C }>(() => {}),
    ),
  );
}
