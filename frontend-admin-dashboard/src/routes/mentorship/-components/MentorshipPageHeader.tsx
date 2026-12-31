import { PageHeader } from '@/components/design-system/page-header';

/**
 * The title block every mentorship screen opens with.
 *
 * Navigation lives in the sidebar group (Overview / Mentors / Sessions / Requests /
 * My Mentorship), so each screen only has to say what it is and offer its own
 * actions — no second navigation strip repeating what the sidebar already shows.
 */
export function MentorshipPageHeader({
    title,
    subtitle,
    children,
}: {
    title: string;
    subtitle: string;
    children?: React.ReactNode;
}) {
    return <PageHeader title={title} description={subtitle} actions={children} />;
}
