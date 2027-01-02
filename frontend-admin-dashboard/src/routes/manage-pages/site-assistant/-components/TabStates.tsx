import type { ReactNode } from 'react';
import {
    EmptyState as HouseEmptyState,
    ErrorState as HouseErrorState,
} from '@/components/design-system/empty-state';

/** What every tab shows when its data does not load. */
export const ErrorState = ({ message, onRetry }: { message: string; onRetry?: () => void }) => (
    <HouseErrorState title={message} onRetry={onRetry} />
);

/** Nothing here yet, and what will be. */
export const EmptyState = ({ title, children }: { title: string; children?: ReactNode }) => (
    <HouseEmptyState title={title} description={children} />
);
