import type { ReactNode } from 'react';
import { EmptyState as HouseEmptyState } from '@/components/design-system/empty-state';

/** "Nothing here" for the syllabus screens: what it means, and an optional next step. */
export function EmptyState({
    title,
    body,
    action,
}: {
    title: string;
    body: string;
    action?: ReactNode;
}) {
    return <HouseEmptyState title={title} description={body} action={action} />;
}
