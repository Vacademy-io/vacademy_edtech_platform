import { ArrowRight, FileAudio, FileImage, FilePdf, FileText } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { AITaskIndividualListInterface } from '@/types/ai/generate-assessment/generate-complete-assessment';
import {
    FileFamily,
    buildSourceLabel,
    classifyFile,
    relativeTime,
    statusLabel,
    statusTone,
    taskDisplayName,
} from '../-utils/format';
import { StatusPill } from '@/components/design-system/status-chips';

const FamilyIcon = ({ family }: { family: FileFamily }) => {
    if (family === 'pdf') return <FilePdf size={18} />;
    if (family === 'audio') return <FileAudio size={18} />;
    if (family === 'image') return <FileImage size={18} />;
    return <FileText size={18} />;
};

type Props = {
    tasks: AITaskIndividualListInterface[];
    title: string;
    fallbackLabel: string;
    emptyHint: string;
    onOpenAll: () => void;
    /** Override the auto-detected file-family icon with a tool-specific one (e.g. ChatCircleDots for chat) */
    overrideIcon?: React.ReactNode;
};

export const RecentFilesPanel = ({
    tasks,
    title,
    fallbackLabel,
    emptyHint,
    onOpenAll,
    overrideIcon,
}: Props) => {
    const { t: tFormat } = useTranslation('aiCenterFormat');
    const sourceLabel = buildSourceLabel(tFormat);
    return (
        <section className="flex flex-col gap-4">
            <div className="flex items-center justify-between">
                <h2 className="text-title text-neutral-900">{title}</h2>
                {tasks.length > 0 && (
                    <button
                        type="button"
                        onClick={onOpenAll}
                        className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs font-medium text-primary-500 transition-colors hover:bg-primary-50 hover:text-primary-600"
                    >
                        View all
                        <ArrowRight size={12} weight="bold" />
                    </button>
                )}
            </div>
            {tasks.length > 0 ? (
                <div className="grid w-full grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
                    {tasks.map((task) => {
                        const family = classifyFile(task.file_detail?.file_type);
                        return (
                            <button
                                key={task.id}
                                type="button"
                                onClick={onOpenAll}
                                className="group relative flex flex-col gap-3 rounded-xl border border-neutral-200 bg-white p-4 text-start transition-colors hover:border-primary-200"
                            >
                                <div className="flex items-start gap-3">
                                    <div className="mt-0.5 shrink-0 text-neutral-500">
                                        {overrideIcon ?? <FamilyIcon family={family} />}
                                    </div>
                                    <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                                        <span className="line-clamp-2 text-sm font-medium text-gray-900">
                                            {taskDisplayName(task, tFormat, fallbackLabel)}
                                        </span>
                                        <span className="text-xs text-neutral-500">
                                            {sourceLabel[family]} ·{' '}
                                            {relativeTime(task.updated_at, tFormat)}
                                        </span>
                                    </div>
                                    <StatusPill tone={statusTone(task.status)} className="shrink-0">
                                        {statusLabel(task.status, tFormat)}
                                    </StatusPill>
                                </div>
                                <div className="flex items-center justify-end gap-1 text-xs text-primary-500 opacity-0 transition-opacity group-hover:opacity-100">
                                    Open
                                    <ArrowRight size={12} weight="bold" />
                                </div>
                            </button>
                        );
                    })}
                </div>
            ) : (
                <p className="text-body text-neutral-600">{emptyHint}</p>
            )}
        </section>
    );
};
