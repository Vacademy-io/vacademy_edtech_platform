import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { CursorClick, FilePdf, VideoCamera, WarningCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { Skeleton } from '@/components/ui/skeleton';
import {
    libraryErrorMessage,
    nodePath,
    type LibraryNode,
} from '../../-services/question-library-services';
import { createCourseFromPack, useLibraryPack } from '../../-services/content-library-services';

interface Props {
    node: LibraryNode | null;
    nodes: LibraryNode[];
    instituteId: string;
    languages: string[];
    onClose: () => void;
}

/** One-click course: the chapters of a subject with a few good items each, saved as a draft. */
export const PackDialog = ({ node, nodes, instituteId, languages, onClose }: Props) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const navigate = useNavigate();
    const queryClient = useQueryClient();
    const pack = useLibraryPack(instituteId, node?.id ?? null, languages);
    const [name, setName] = useState('');
    const [skipped, setSkipped] = useState<Set<string>>(new Set());
    const [busy, setBusy] = useState(false);

    useEffect(() => {
        if (!node) return;
        setName(nodePath(node.id, nodes).replace(/ › /g, ' '));
        setSkipped(new Set());
    }, [node, nodes]);

    const chapters = useMemo(
        () => (pack.data?.chapters ?? []).filter((chapter) => !skipped.has(chapter.node_id)),
        [pack.data, skipped]
    );
    const items = chapters.reduce((sum, chapter) => sum + chapter.materials.length, 0);

    const create = async () => {
        setBusy(true);
        try {
            const result = await createCourseFromPack(instituteId, name.trim(), chapters);
            toast.success(
                t('materials.pack.created', { chapters: result.chapters, count: result.slides })
            );
            void queryClient.invalidateQueries({ queryKey: ['GET_INIT_STUDY_LIBRARY'] });
            onClose();
            if (result.course_id) {
                void navigate({
                    to: '/study-library/courses/course-details',
                    search: { courseId: result.course_id },
                });
            }
        } catch (error) {
            toast.error(libraryErrorMessage(error, t('materials.pack.failed')));
        } finally {
            setBusy(false);
        }
    };

    return (
        <MyDialog
            heading={t('materials.pack.title')}
            open={!!node}
            onOpenChange={(value) => !value && !busy && onClose()}
            dialogWidth="max-w-2xl"
            footer={
                <div className="flex gap-2">
                    <MyButton buttonType="secondary" onClick={onClose} disable={busy}>
                        {t('common.cancel')}
                    </MyButton>
                    <MyButton
                        onClick={() => void create()}
                        disable={busy || !name.trim() || items === 0}
                    >
                        {busy ? t('materials.pack.creating') : t('materials.pack.create')}
                    </MyButton>
                </div>
            }
        >
            <div className="flex flex-col gap-4">
                <p className="text-body text-neutral-600">{t('materials.pack.help')}</p>
                <label className="flex flex-col gap-1 text-body text-neutral-700">
                    {t('materials.pack.name')}
                    <Input
                        value={name}
                        maxLength={200}
                        onChange={(event) => setName(event.target.value)}
                    />
                </label>
                {pack.isLoading && <Skeleton className="h-40 w-full" />}
                {pack.isError && (
                    <div className="flex items-center gap-2 text-body text-neutral-700">
                        <WarningCircle size={18} className="text-danger-600" />
                        <span className="flex-1">{t('materials.loadFailed')}</span>
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => void pack.refetch()}
                        >
                            {t('common.retry')}
                        </MyButton>
                    </div>
                )}
                {pack.data && (
                    <>
                        <span className="text-caption text-neutral-500">
                            {t('materials.pack.summary', {
                                chapters: chapters.length,
                                count: items,
                            })}
                        </span>
                        <ul className="flex max-h-80 flex-col divide-y divide-neutral-100 overflow-y-auto rounded-md border border-neutral-200">
                            {pack.data.chapters.map((chapter) => {
                                const kinds = [
                                    { kind: 'VIDEO', Icon: VideoCamera },
                                    { kind: 'PDF', Icon: FilePdf },
                                    { kind: 'INTERACTIVE', Icon: CursorClick },
                                ].map(({ kind, Icon }) => ({
                                    kind,
                                    Icon,
                                    count: chapter.materials.filter((m) => m.kind === kind).length,
                                }));
                                return (
                                    <li key={chapter.node_id}>
                                        <label className="flex cursor-pointer items-center gap-3 px-3 py-2 text-body text-neutral-700">
                                            <Checkbox
                                                checked={!skipped.has(chapter.node_id)}
                                                onCheckedChange={() =>
                                                    setSkipped((prev) => {
                                                        const next = new Set(prev);
                                                        if (next.has(chapter.node_id))
                                                            next.delete(chapter.node_id);
                                                        else next.add(chapter.node_id);
                                                        return next;
                                                    })
                                                }
                                            />
                                            <span className="min-w-0 flex-1 truncate">
                                                {chapter.name}
                                            </span>
                                            {kinds
                                                .filter(({ count }) => count > 0)
                                                .map(({ kind, Icon, count }) => (
                                                    <span
                                                        key={kind}
                                                        className="flex items-center gap-1 text-caption text-neutral-500"
                                                    >
                                                        <Icon size={14} /> {count}
                                                    </span>
                                                ))}
                                        </label>
                                    </li>
                                );
                            })}
                        </ul>
                    </>
                )}
            </div>
        </MyDialog>
    );
};
