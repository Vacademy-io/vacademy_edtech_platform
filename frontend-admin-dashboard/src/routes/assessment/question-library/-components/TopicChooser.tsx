import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretRight, MagnifyingGlass } from '@phosphor-icons/react';
import { MyInput } from '@/components/design-system/input';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import {
    useTopicSearch,
    type LibraryNode,
    type LibraryTreeNode,
} from '../-services/question-library-services';

const INDENT = ['pl-1', 'pl-5', 'pl-9', 'pl-14', 'pl-16'];
const indentFor = (depth: number) => INDENT[Math.min(Math.max(depth, 1), INDENT.length) - 1];

/**
 * Choose topics from a library that is too large to list: open courses step by step, or search
 * all of them. Opening a course asks for its topics through onOpenCourse.
 */
export const TopicChooser = ({
    roots,
    picked,
    onToggle,
    onOpenCourse,
    allowed = () => true,
}: {
    roots: LibraryTreeNode[];
    picked: Set<string>;
    onToggle: (node: LibraryNode) => void;
    onOpenCourse: (id: string) => void;
    /** Topics that cannot be chosen stay visible as folders, so what is inside them can be reached. */
    allowed?: (node: LibraryNode) => boolean;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const [search, setSearch] = useState('');
    const [open, setOpen] = useState<Set<string>>(new Set());
    const found = useTopicSearch(search);
    const searching = search.trim().length > 1;

    const flip = (node: LibraryTreeNode) => {
        if (!open.has(node.id)) onOpenCourse(node.id);
        setOpen((prev) => {
            const next = new Set(prev);
            if (next.has(node.id)) next.delete(node.id);
            else next.add(node.id);
            return next;
        });
    };

    const choice = (node: LibraryNode, label: string) => (
        <label
            className={cn(
                'flex min-w-0 flex-1 items-center gap-2 py-2 pr-3 text-body',
                !allowed(node)
                    ? 'text-neutral-400'
                    : picked.has(node.id)
                      ? 'cursor-pointer text-primary-500'
                      : 'cursor-pointer text-neutral-600'
            )}
        >
            <Checkbox
                checked={picked.has(node.id)}
                disabled={!allowed(node)}
                onCheckedChange={() => onToggle(node)}
            />
            <span className="flex-1 truncate" title={label}>
                {label}
            </span>
            <span className="text-caption text-neutral-500">{node.question_count}</span>
        </label>
    );

    const row = (node: LibraryTreeNode) => {
        const more = node.children.length > 0 || !!node.child_count;
        const isOpen = open.has(node.id);
        return (
            <li key={node.id}>
                <div
                    className={cn(
                        'flex items-center gap-1 rounded-md',
                        indentFor(node.depth),
                        picked.has(node.id) ? 'bg-primary-50' : 'hover:bg-neutral-50'
                    )}
                >
                    <button
                        type="button"
                        aria-label={isOpen ? t('tree.collapse') : t('tree.expand')}
                        aria-expanded={isOpen}
                        onClick={() => flip(node)}
                        className={cn(
                            'flex size-6 shrink-0 items-center justify-center rounded-sm text-neutral-400 hover:text-neutral-600',
                            !more && 'invisible'
                        )}
                    >
                        {isOpen ? <CaretDown size={14} /> : <CaretRight size={14} />}
                    </button>
                    {choice(node, node.name)}
                </div>
                {isOpen && more && (
                    <ul>
                        {node.children.length > 0 ? (
                            node.children.map(row)
                        ) : (
                            <li className="py-1 ps-12">
                                <Skeleton className="h-6 w-full" />
                            </li>
                        )}
                    </ul>
                )}
            </li>
        );
    };

    return (
        <div className="flex flex-col gap-3">
            <div className="flex items-center gap-2">
                <MagnifyingGlass size={16} className="text-neutral-400" />
                <MyInput
                    inputType="text"
                    inputPlaceholder={t('picker.search')}
                    input={search}
                    onChangeFunction={(e) => setSearch(e.target.value)}
                    className="w-full"
                />
            </div>
            <ul className="flex max-h-96 flex-col overflow-y-auto">
                {!searching && roots.map(row)}
                {searching &&
                    (found.data ?? []).map((node) => (
                        <li key={node.id} className="flex rounded-md pl-2 hover:bg-neutral-50">
                            {choice(node, node.path ?? node.name)}
                        </li>
                    ))}
                {searching && found.isLoading && (
                    <li>
                        <Skeleton className="h-8 w-full" />
                    </li>
                )}
                {(roots.length === 0 || (searching && found.data?.length === 0)) && (
                    <li className="py-6 text-center text-body text-neutral-500">
                        {roots.length === 0 ? t('picker.noTopics') : t('picker.noMatch')}
                    </li>
                )}
            </ul>
        </div>
    );
};
