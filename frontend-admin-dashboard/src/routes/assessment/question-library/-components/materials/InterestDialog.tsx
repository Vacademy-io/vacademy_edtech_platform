import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { CaretDown, CaretRight } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Checkbox } from '@/components/ui/checkbox';
import {
    buildTree,
    libraryErrorMessage,
    type LibraryNode,
} from '../../-services/question-library-services';
import {
    INTEREST_KEY,
    saveLibraryInterest,
    totalOf,
    type LibraryInterest,
    type MaterialCounts,
} from '../../-services/content-library-services';

interface Props {
    open: boolean;
    onClose: () => void;
    instituteId: string;
    nodes: LibraryNode[];
    counts?: MaterialCounts;
    interest?: LibraryInterest;
}

const toggled = (set: Set<string>, value: string) => {
    const next = new Set(set);
    if (next.has(value)) next.delete(value);
    else next.add(value);
    return next;
};

/**
 * "What do you teach?" The institute ticks boards and classes (or exams) and languages once,
 * and the library opens on those. Nothing is locked: everything else is one switch away.
 */
export const InterestDialog = ({ open, onClose, instituteId, nodes, counts, interest }: Props) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const queryClient = useQueryClient();
    const [picked, setPicked] = useState<Set<string>>(new Set());
    const [languages, setLanguages] = useState<Set<string>>(new Set());
    const [saving, setSaving] = useState(false);
    const [opened, setOpened] = useState<Set<string>>(new Set());

    useEffect(() => {
        if (!open) return;
        setPicked(new Set(interest?.node_ids ?? []));
        // Every board with its classes is a long list, so only those with a class ticked start open.
        setOpened(new Set());
        setLanguages(new Set(interest?.languages ?? []));
    }, [open, interest]);

    // Only what has something in it: an empty choice would lead to an empty page.
    const groups = useMemo(
        () =>
            buildTree(nodes)
                .map((root) => ({
                    root,
                    children: root.children.filter(
                        (child) => totalOf(counts?.by_node[child.id]) + child.question_count > 0
                    ),
                }))
                .filter(({ root }) => totalOf(counts?.by_node[root.id]) + root.question_count > 0),
        [nodes, counts]
    );

    const isOpen = (id: string, children: LibraryNode[]) =>
        opened.has(id) || children.some((child) => picked.has(child.id));

    const save = async () => {
        setSaving(true);
        try {
            const saved = await saveLibraryInterest(instituteId, {
                node_ids: Array.from(picked),
                languages: Array.from(languages),
            });
            queryClient.setQueryData([INTEREST_KEY, instituteId], saved);
            onClose();
        } catch (error) {
            toast.error(libraryErrorMessage(error, t('toasts.failed')));
        } finally {
            setSaving(false);
        }
    };

    return (
        <MyDialog
            heading={t('materials.interest.title')}
            open={open}
            onOpenChange={(value) => !value && onClose()}
            dialogWidth="max-w-2xl"
            footer={
                <div className="flex gap-2">
                    <MyButton buttonType="secondary" onClick={onClose} disable={saving}>
                        {t('common.cancel')}
                    </MyButton>
                    <MyButton onClick={() => void save()} disable={saving}>
                        {t('materials.interest.save')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-5">
                <p className="text-body text-neutral-600">{t('materials.interest.help')}</p>
                {groups.map(({ root, children }) => (
                    <fieldset key={root.id} className="flex flex-col gap-2">
                        <div className="flex items-center gap-3">
                            <label className="flex min-w-0 items-center gap-2 text-subtitle font-semibold text-neutral-700">
                                <Checkbox
                                    checked={picked.has(root.id)}
                                    onCheckedChange={() =>
                                        setPicked((prev) => toggled(prev, root.id))
                                    }
                                />
                                <span className="truncate">{root.name}</span>
                            </label>
                            {children.length > 0 && !picked.has(root.id) && (
                                <button
                                    type="button"
                                    aria-expanded={isOpen(root.id, children)}
                                    onClick={() => setOpened((prev) => toggled(prev, root.id))}
                                    className="flex shrink-0 items-center gap-1 text-body text-primary-500 hover:underline"
                                >
                                    {isOpen(root.id, children) ? (
                                        <CaretDown size={14} />
                                    ) : (
                                        <CaretRight size={14} />
                                    )}
                                    {t('materials.interest.onlySome')}
                                </button>
                            )}
                        </div>
                        {children.length > 0 &&
                            !picked.has(root.id) &&
                            isOpen(root.id, children) && (
                                <div className="flex flex-wrap gap-x-5 gap-y-2 ps-6">
                                    {children.map((child) => (
                                        <label
                                            key={child.id}
                                            className="flex items-center gap-2 text-body text-neutral-600"
                                        >
                                            <Checkbox
                                                checked={picked.has(child.id)}
                                                onCheckedChange={() =>
                                                    setPicked((prev) => toggled(prev, child.id))
                                                }
                                            />
                                            {child.name}
                                        </label>
                                    ))}
                                </div>
                            )}
                    </fieldset>
                ))}
                {(counts?.languages.length ?? 0) > 1 && (
                    <fieldset className="flex flex-col gap-2 border-t border-neutral-200 pt-4">
                        <legend className="sr-only">{t('materials.interest.languages')}</legend>
                        <span className="text-subtitle font-semibold text-neutral-700">
                            {t('materials.interest.languages')}
                        </span>
                        <div className="flex flex-wrap gap-x-5 gap-y-2">
                            {counts?.languages.map((language) => (
                                <label
                                    key={language}
                                    className="flex items-center gap-2 text-body text-neutral-600"
                                >
                                    <Checkbox
                                        checked={languages.has(language)}
                                        onCheckedChange={() =>
                                            setLanguages((prev) => toggled(prev, language))
                                        }
                                    />
                                    {language}
                                </label>
                            ))}
                        </div>
                    </fieldset>
                )}
            </div>
        </MyDialog>
    );
};
