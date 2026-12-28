import { createFileRoute } from '@tanstack/react-router';

// Route definition only — component is lazy loaded from index.lazy.tsx
export const Route = createFileRoute('/year-review/')({
    // Component is defined in index.lazy.tsx
});
