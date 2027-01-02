import { Link } from '@tanstack/react-router';
import { formatDate } from '@/lib/formatters';
import { QuestionEntityData, QuestionPaperEntityData } from '@/types/community/filters/types';

interface DataCardProps {
    data: QuestionEntityData | QuestionPaperEntityData;
    title?: string;
}

export function DataCard({ title, data }: DataCardProps) {
    const added = 'createdOn' in data ? data.createdOn : data.createdAt;
    return (
        <Link
            to="/community/question-paper"
            search={{ id: data.id }}
            className="flex min-h-28 flex-col justify-between gap-4 rounded-xl border border-neutral-200 bg-card p-4 transition-colors hover:border-neutral-300 hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        >
            <span className="line-clamp-3 text-body font-semibold text-neutral-900">{title}</span>
            {added && <span className="text-caption text-neutral-500">{formatDate(added)}</span>}
        </Link>
    );
}
