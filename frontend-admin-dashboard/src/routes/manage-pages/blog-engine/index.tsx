import { createFileRoute } from '@tanstack/react-router';

/** Website → Blog engine: autopilot that writes blog posts on a schedule. */
export const Route = createFileRoute('/manage-pages/blog-engine/')({
    component: () => <div>Loading...</div>, // Will be overridden by lazy
});
