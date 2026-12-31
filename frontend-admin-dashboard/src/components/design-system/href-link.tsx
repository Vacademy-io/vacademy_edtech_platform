import type { ReactNode } from 'react';
import { Link } from '@tanstack/react-router';

/**
 * Link from a "path?query" address. The router does not read a query out of `to`, so the
 * query is split into `search`: the page it opens gets the same filter its own URL would carry.
 */
export function HrefLink({
    href,
    className,
    title,
    children,
}: {
    href: string;
    className?: string;
    title?: string;
    children: ReactNode;
}) {
    const [path, query] = href.split('?');
    const search = Object.fromEntries(new URLSearchParams(query ?? ''));
    return (
        <Link to={path as never} search={search as never} className={className} title={title}>
            {children}
        </Link>
    );
}
