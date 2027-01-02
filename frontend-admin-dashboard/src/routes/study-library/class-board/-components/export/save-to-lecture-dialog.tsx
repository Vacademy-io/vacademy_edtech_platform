import { useEffect, useMemo, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { CheckCircle, Lightning, Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import { MyRadioButton } from '@/components/design-system/radio';
import { Checkbox } from '@/components/ui/checkbox';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getBackendErrorBody } from '@/lib/report-api-error';
import { wasContentScopeRefusal } from '@/services/content-scope';
import {
    addPresentationSlide,
    createBoardLecture,
    uploadPresentationFile,
} from '@/services/class-board';
import {
    EXPORT_WARN_BYTES,
    presentationSlidePayload,
} from '@/components/common/class-board/board-export';
import { moduleLabel, offeredLastLecture } from '@/components/common/class-board/board-lectures';
import type { LastLecture } from '@/components/common/class-board/board-lectures';
import { useBoardLectures } from '../use-board-lectures';
import type { BoardBatchRef } from '../use-board-library';
import { useLastLecture } from './use-last-lecture';

/**
 * "Save to lecture": the board (or what is selected on it) becomes a normal
 * whiteboard slide in a lecture of this batch — an existing one, or a new one
 * in a chosen module. The board itself is not changed. The lecture last saved
 * or added to is offered as a one-tap shortcut.
 */
export interface PreparedExport {
    /** The whiteboard file to upload. */
    file: unknown;
    bytes: number;
    /** Lectures that could not be pictured and became a title card. */
    placeholders: number;
}

export type ExportScope = 'board' | 'selection';

export interface SavedLecturePlace {
    subjectId: string;
    moduleId: string;
    chapterId: string;
    slideId: string;
}

interface SaveToLectureDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    batch: BoardBatchRef | null;
    boardName: string;
    /** How many things are selected (0 = only the whole board can be saved). */
    selectionCount: number;
    prepare: (what: ExportScope) => Promise<PreparedExport>;
    onOpenLecture: (place: SavedLecturePlace) => void;
}

type Stage = 'form' | 'working' | 'confirmSize' | 'done';
const NAME_MAX = 200;

function megabytes(bytes: number): string {
    return (bytes / (1024 * 1024)).toFixed(1);
}

export function SaveToLectureDialog({
    open,
    onOpenChange,
    batch,
    boardName,
    selectionCount,
    prepare,
    onOpenLecture,
}: SaveToLectureDialogProps) {
    const { t } = useTranslation('classBoard');
    const queryClient = useQueryClient();
    const lectures = useBoardLectures(batch, open);
    const [stage, setStage] = useState<Stage>('form');
    const [step, setStep] = useState<'preparing' | 'uploading'>('preparing');
    const [mode, setMode] = useState<'existing' | 'new'>('existing');
    const [moduleId, setModuleId] = useState('');
    const [chapterId, setChapterId] = useState('');
    const [lectureName, setLectureName] = useState('');
    const [title, setTitle] = useState(boardName);
    const [publish, setPublish] = useState(false);
    // With something selected the teacher chooses; the selection is the default.
    const [what, setWhat] = useState<ExportScope>('board');
    const [saved, setSaved] = useState<(SavedLecturePlace & { lecture: string }) | null>(null);
    const prepared = useRef<PreparedExport | null>(null);
    // A lecture created by a save that then failed is reused on the next try.
    const created = useRef<{ key: string; chapterId: string } | null>(null);
    // The lecture last used for this batch, and the one-tap save into it.
    const { last, remember } = useLastLecture(batch?.packageSessionId ?? '', open);
    const quickTarget = useRef<LastLecture | null>(null);

    useEffect(() => {
        if (!open) return;
        setStage('form');
        setTitle(boardName);
        setSaved(null);
        prepared.current = null;
        setWhat(selectionCount > 0 ? 'selection' : 'board');
        // A fresh form each time: nothing carried over from the last save.
        setMode('existing');
        setLectureName('');
        setPublish(false);
        // Only when the dialog opens: a selection change behind it must not flip the choice.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open, boardName]);

    const withLectures = useMemo(
        () => lectures.modules.filter((item) => item.lectures.length > 0),
        [lectures.modules]
    );
    const hasExisting = withLectures.length > 0;
    const effectiveMode = mode === 'existing' && !hasExisting && lectures.canCreate ? 'new' : mode;
    const moduleChoices = effectiveMode === 'existing' ? withLectures : lectures.modules;
    const module = moduleChoices.find((item) => item.moduleId === moduleId) ?? moduleChoices[0];
    const lecture =
        effectiveMode === 'existing'
            ? module?.lectures.find((item) => item.chapterId === chapterId) ?? module?.lectures[0]
            : undefined;

    // Only while it is still a lecture this user may write into.
    const quick = useMemo(() => offeredLastLecture(last, withLectures), [last, withLectures]);

    const ready =
        !!batch &&
        !!module &&
        !!title.trim() &&
        (effectiveMode === 'existing' ? !!lecture : !!lectureName.trim() && lectures.canCreate);

    const fail = (error: unknown) => {
        setStage('form');
        // A refusal for a restricted teacher was already shown with the server's own words.
        if (wasContentScopeRefusal(error)) return;
        const body = getBackendErrorBody(error);
        const message = body?.message || body?.ex;
        toast.error(typeof message === 'string' && message.trim() ? message : t('save2.failed'));
    };

    const send = async () => {
        const data = prepared.current;
        const shortcut = quickTarget.current;
        const place = shortcut
            ? { moduleId: shortcut.moduleId, subjectId: shortcut.subjectId }
            : module
              ? { moduleId: module.moduleId, subjectId: module.subjectId }
              : null;
        if (!batch || !place || !data) return;
        setStage('working');
        setStep('uploading');
        try {
            let targetChapter = shortcut ? shortcut.chapterId : lecture?.chapterId ?? '';
            let targetName = shortcut ? shortcut.name : lecture?.name ?? '';
            if (!shortcut && module && effectiveMode === 'new') {
                const name = lectureName.trim().slice(0, NAME_MAX);
                const key = `${module.moduleId}:${name}`;
                if (created.current?.key === key) {
                    targetChapter = created.current.chapterId;
                } else {
                    targetChapter = await createBoardLecture({
                        subjectId: module.subjectId,
                        moduleId: module.moduleId,
                        packageSessionIds: lectures.newLectureBatchIds,
                        name,
                    });
                    created.current = { key, chapterId: targetChapter };
                    void queryClient.invalidateQueries({ queryKey: ['CLASS_BOARD_LIBRARY'] });
                    void queryClient.invalidateQueries({ queryKey: ['GET_MODULES_WITH_CHAPTERS'] });
                }
                targetName = name;
            }
            const instituteId = getCurrentInstituteId() || '';
            const slideId = crypto.randomUUID();
            const slideTitle = title.trim().slice(0, NAME_MAX);
            const fileId = await uploadPresentationFile(slideId, data.file, instituteId);
            await addPresentationSlide(
                {
                    chapterId: targetChapter,
                    moduleId: place.moduleId,
                    subjectId: place.subjectId,
                    packageSessionId: batch.packageSessionId,
                    instituteId,
                },
                presentationSlidePayload({
                    slideId,
                    documentId: crypto.randomUUID(),
                    title: slideTitle,
                    fileId,
                    publish,
                })
            );
            void queryClient.invalidateQueries({ queryKey: ['slides'] });
            void queryClient.invalidateQueries({ queryKey: ['CLASS_BOARD_LIBRARY', 'slides'] });
            created.current = null;
            remember({
                chapterId: targetChapter,
                moduleId: place.moduleId,
                subjectId: place.subjectId,
                name: targetName,
            });
            setSaved({
                subjectId: place.subjectId,
                moduleId: place.moduleId,
                chapterId: targetChapter,
                slideId,
                lecture: targetName,
            });
            setStage('done');
        } catch (error) {
            fail(error);
        }
    };

    /** `shortcut`: save straight into the lecture last used, with the name and publish choice shown. */
    const start = async (shortcut: LastLecture | null = null) => {
        if (shortcut ? !batch || !title.trim() : !ready) return;
        quickTarget.current = shortcut;
        setStage('working');
        setStep('preparing');
        try {
            prepared.current = await prepare(selectionCount > 0 ? what : 'board');
        } catch (error) {
            setStage('form');
            toast.error(t('save2.prepareFailed'));
            return;
        }
        if (prepared.current.bytes > EXPORT_WARN_BYTES) {
            setStage('confirmSize');
            return;
        }
        await send();
    };

    const selectClass = 'h-11 w-full';
    let body: JSX.Element;
    let footer: JSX.Element | undefined;

    if (stage === 'done' && saved) {
        body = (
            <div
                className="flex flex-col items-center gap-3 py-4 text-center"
                data-testid="save2-done"
            >
                <CheckCircle size={36} className="text-success-600" />
                <p className="text-body text-neutral-700">
                    {t(publish ? 'save2.donePublished' : 'save2.doneDraft', {
                        title: title.trim(),
                        lecture: saved.lecture,
                    })}
                </p>
                {(prepared.current?.placeholders ?? 0) > 0 && (
                    <p className="text-caption text-neutral-500">
                        {t('save2.placeholders', { count: prepared.current?.placeholders ?? 0 })}
                    </p>
                )}
            </div>
        );
        footer = (
            <div className="flex w-full flex-wrap justify-end gap-2">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    className="h-11 sm:min-w-0"
                    onClick={() => onOpenLecture(saved)}
                    data-testid="save2-open-lecture"
                >
                    {t('save2.openLecture')}
                </MyButton>
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="large"
                    className="h-11 sm:min-w-0"
                    onClick={() => onOpenChange(false)}
                >
                    {t('save2.close')}
                </MyButton>
            </div>
        );
    } else if (stage === 'working') {
        body = (
            <div
                className="flex items-center justify-center gap-2 py-10 text-body text-neutral-600"
                role="status"
            >
                <Spinner size={22} className="animate-spin" />
                {t(step === 'preparing' ? 'save2.preparing' : 'save2.uploading')}
            </div>
        );
    } else if (stage === 'confirmSize') {
        body = (
            <div
                className="flex flex-col items-center gap-3 py-4 text-center"
                data-testid="save2-size"
            >
                <WarningCircle size={32} className="text-warning-600" />
                <p className="text-body text-neutral-700">
                    {t('save2.bigBody', { size: megabytes(prepared.current?.bytes ?? 0) })}
                </p>
            </div>
        );
        footer = (
            <div className="flex w-full flex-wrap justify-end gap-2">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    className="h-11 sm:min-w-0"
                    onClick={() => setStage('form')}
                >
                    {t('save2.back')}
                </MyButton>
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="large"
                    className="h-11 sm:min-w-0"
                    onClick={() => void send()}
                    data-testid="save2-size-continue"
                >
                    {t('save2.uploadAnyway')}
                </MyButton>
            </div>
        );
    } else {
        const modeOptions = [
            ...(hasExisting ? [{ value: 'existing', label: t('save2.existing') }] : []),
            ...(lectures.canCreate ? [{ value: 'new', label: t('save2.new') }] : []),
        ];
        body = (
            <div className="flex flex-col gap-4" data-testid="save2-form">
                {selectionCount > 0 && (
                    <MyRadioButton
                        name="board-save-what"
                        className="flex flex-wrap gap-4 text-body text-neutral-700"
                        value={what}
                        onChange={(value) => setWhat(value === 'board' ? 'board' : 'selection')}
                        options={[
                            {
                                value: 'selection',
                                label: t('save2.whatSelection', { count: selectionCount }),
                            },
                            { value: 'board', label: t('save2.whatBoard') },
                        ]}
                    />
                )}
                <p className="text-caption text-neutral-500" data-testid="save2-scope">
                    {selectionCount > 0 && what === 'selection'
                        ? t('save2.scopeSelection', { count: selectionCount })
                        : t('save2.scopeBoard')}
                </p>

                {lectures.loading && (
                    <div
                        className="flex items-center gap-2 text-caption text-neutral-500"
                        role="status"
                    >
                        <Spinner size={18} className="animate-spin" />
                        {t('drawer.loading')}
                    </div>
                )}
                {lectures.failed && (
                    <div className="flex items-center gap-2 text-caption text-danger-600">
                        {t('drawer.error')}
                        <MyButton
                            type="button"
                            buttonType="text"
                            scale="small"
                            onClick={lectures.refetch}
                        >
                            {t('drawer.retry')}
                        </MyButton>
                    </div>
                )}
                {!lectures.loading && !lectures.failed && modeOptions.length === 0 && (
                    <p className="text-body text-neutral-600" data-testid="save2-nowhere">
                        {t(lectures.restricted ? 'save2.nowhereRestricted' : 'save2.nowhere')}
                    </p>
                )}

                {quick && modeOptions.length > 0 && (
                    <div className="flex flex-col gap-2">
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="large"
                            className="h-12 w-full gap-2 whitespace-normal sm:min-w-0"
                            disable={!title.trim()}
                            onClick={() => void start(quick)}
                            data-testid="save2-quick"
                        >
                            <Lightning size={20} className="shrink-0" />
                            <span className="min-w-0 truncate">
                                {t('save2.quick', {
                                    lecture: quick.name || t('save2.unnamedLecture'),
                                })}
                            </span>
                        </MyButton>
                        <p className="text-caption font-semibold text-neutral-500">
                            {t('add.orChoose')}
                        </p>
                    </div>
                )}

                {modeOptions.length > 0 && (
                    <>
                        {lectures.restricted && (
                            <p
                                className="text-caption text-neutral-500"
                                data-testid="save2-restricted"
                            >
                                {t('save2.restrictedHelp')}
                            </p>
                        )}
                        <MyRadioButton
                            name="board-save-mode"
                            className="flex flex-wrap gap-4 text-body text-neutral-700"
                            value={effectiveMode}
                            onChange={(value) => setMode(value === 'new' ? 'new' : 'existing')}
                            options={modeOptions}
                        />

                        <div className="flex flex-col gap-1">
                            <span className="text-caption font-semibold text-neutral-600">
                                {t('save2.module')}
                            </span>
                            <Select
                                value={module?.moduleId ?? ''}
                                onValueChange={(value) => {
                                    setModuleId(value);
                                    setChapterId('');
                                }}
                            >
                                <SelectTrigger
                                    aria-label={t('save2.module')}
                                    className={selectClass}
                                    data-testid="save2-module"
                                >
                                    <SelectValue placeholder={t('save2.module')} />
                                </SelectTrigger>
                                <SelectContent>
                                    {moduleChoices.map((item) => (
                                        <SelectItem key={item.moduleId} value={item.moduleId}>
                                            {moduleLabel(item, t('drawer.unnamedModule'))}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>

                        {effectiveMode === 'existing' ? (
                            <div className="flex flex-col gap-1">
                                <span className="text-caption font-semibold text-neutral-600">
                                    {t('save2.lecture')}
                                </span>
                                <Select
                                    value={lecture?.chapterId ?? ''}
                                    onValueChange={setChapterId}
                                >
                                    <SelectTrigger
                                        aria-label={t('save2.lecture')}
                                        className={selectClass}
                                        data-testid="save2-lecture"
                                    >
                                        <SelectValue placeholder={t('save2.lecture')} />
                                    </SelectTrigger>
                                    <SelectContent>
                                        {(module?.lectures ?? []).map((item) => (
                                            <SelectItem key={item.chapterId} value={item.chapterId}>
                                                {item.name || t('save2.unnamedLecture')}
                                            </SelectItem>
                                        ))}
                                    </SelectContent>
                                </Select>
                            </div>
                        ) : (
                            <MyInput
                                inputType="text"
                                label={t('save2.newLectureName')}
                                inputPlaceholder={t('save2.newLectureName')}
                                input={lectureName}
                                onChangeFunction={(event) => setLectureName(event.target.value)}
                                size="large"
                                className="h-11 w-full sm:w-full"
                                maxLength={NAME_MAX}
                                data-testid="save2-new-lecture"
                            />
                        )}

                        <MyInput
                            inputType="text"
                            label={t('save2.slideName')}
                            inputPlaceholder={t('save2.slideName')}
                            input={title}
                            onChangeFunction={(event) => setTitle(event.target.value)}
                            size="large"
                            className="h-11 w-full sm:w-full"
                            maxLength={NAME_MAX}
                            data-testid="save2-title"
                        />

                        <label className="flex cursor-pointer items-start gap-2 text-body text-neutral-700">
                            <Checkbox
                                checked={publish}
                                onCheckedChange={(value) => setPublish(value === true)}
                                className="mt-1"
                                data-testid="save2-publish"
                            />
                            <span className="flex flex-col">
                                <span>{t('save2.publishNow')}</span>
                                <span className="text-caption text-neutral-500">
                                    {t('save2.publishHelp')}
                                </span>
                            </span>
                        </label>
                    </>
                )}
            </div>
        );
        footer = (
            <div className="flex w-full flex-wrap justify-end gap-2">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    className="h-11 sm:min-w-0"
                    onClick={() => onOpenChange(false)}
                >
                    {t('boards.cancel')}
                </MyButton>
                <MyButton
                    type="button"
                    scale="large"
                    className="h-11 sm:min-w-0"
                    buttonType={quick ? 'secondary' : 'primary'}
                    disable={!ready}
                    onClick={() => void start()}
                    data-testid="save2-save"
                >
                    {t('save2.save')}
                </MyButton>
            </div>
        );
    }

    return (
        <MyDialog
            heading={t('save2.heading')}
            open={open}
            onOpenChange={(next) => {
                if (stage !== 'working') onOpenChange(next);
            }}
            dialogWidth="max-w-lg"
            footer={footer}
        >
            {body}
        </MyDialog>
    );
}
