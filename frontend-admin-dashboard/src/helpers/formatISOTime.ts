import { formatDateTime } from '@/lib/formatters';

/** "31 Dec 2026, 5:30 PM", or a dash when there is no such moment. */
export function formatISODateTimeReadable(isoString: string): string {
    return (isoString && formatDateTime(isoString)) || '-';
}
