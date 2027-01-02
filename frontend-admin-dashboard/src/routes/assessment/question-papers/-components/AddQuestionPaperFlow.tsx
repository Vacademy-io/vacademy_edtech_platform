import { Dispatch, ReactNode, SetStateAction, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretRight, Info, PencilSimpleLine, Scan, UploadSimple } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { MyDialog } from '@/components/design-system/dialog';
import { GenerateWithAiDialog } from './GenerateWithAiDialog';
import { UploadQuestionPaperDialog } from './UploadQuestionPaperDialog';
import { CreateQuestionPaperDialog } from './CreateQuestionPaperDialog';
import { VsmartExtractDialog } from './VsmartExtractDialog';
import { AddPaperWay, useAddPaperFlowStore } from '../-global-states/add-paper-flow-store';

interface WayOptionProps {
    icon: ReactNode;
    title: string;
    badge?: string;
    description: string;
    tags: string[];
    onClick: () => void;
}

/** One of the ways to add a paper: what it does, and what it takes. */
export const WayOption = ({ icon, title, badge, description, tags, onClick }: WayOptionProps) => (
    <button
        type="button"
        onClick={onClick}
        className="group flex w-full items-start gap-3 rounded-lg border border-neutral-200 bg-card p-4 text-start transition-colors hover:border-neutral-300 hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
    >
        <span className="shrink-0 text-neutral-600">{icon}</span>
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
            <span className="flex flex-wrap items-center gap-x-2 text-body font-semibold text-neutral-900">
                {title}
                {badge && (
                    <span className="text-caption font-medium text-neutral-600">{badge}</span>
                )}
            </span>
            <span className="text-body text-neutral-600">{description}</span>
            <span className="text-caption text-neutral-500">{tags.join(' · ')}</span>
        </span>
        <CaretRight
            size={18}
            className="shrink-0 self-center text-neutral-400 group-hover:text-neutral-700 rtl:rotate-180"
        />
    </button>
);

/** The options, in the order and wording used by the chooser and the empty state. */
export const useAddPaperWays = () => {
    const { t } = useTranslation('assessmentQuestionPapersPage');
    return (onPick: (way: AddPaperWay) => void) => [
        <WayOption
            key="ai"
            icon={<AiMark size={20} />}
            title={t('chooser.ai.title')}
            badge={t('chooser.ai.badge')}
            description={t('chooser.ai.description')}
            tags={[t('chooser.ai.tag1'), t('chooser.ai.tag2'), t('chooser.ai.tag3')]}
            onClick={() => onPick('ai')}
        />,
        <WayOption
            key="upload"
            icon={<UploadSimple size={20} />}
            title={t('chooser.upload.title')}
            description={t('chooser.upload.description')}
            tags={[
                t('chooser.upload.tag1'),
                t('chooser.upload.tag2'),
                t('chooser.upload.tag4'),
                t('chooser.upload.tag3'),
            ]}
            onClick={() => onPick('upload')}
        />,
        <WayOption
            key="vsmart"
            icon={<Scan size={20} />}
            title={t('chooser.vsmart.title')}
            description={t('chooser.vsmart.description')}
            tags={[t('chooser.vsmart.tag1'), t('chooser.vsmart.tag2'), t('chooser.vsmart.tag3')]}
            onClick={() => onPick('vsmart')}
        />,
        <WayOption
            key="manual"
            icon={<PencilSimpleLine size={20} />}
            title={t('chooser.manual.title')}
            description={t('chooser.manual.description')}
            tags={[t('chooser.manual.tag1'), t('chooser.manual.tag2')]}
            onClick={() => onPick('manual')}
        />,
    ];
};

interface AddQuestionPaperFlowProps {
    currentQuestionIndex: number;
    setCurrentQuestionIndex: Dispatch<SetStateAction<number>>;
}

/**
 * "Add question paper": a chooser with the four ways, each opening its own flow.
 * Generate with AI reuses the existing dialog and wizard unchanged.
 */
export const AddQuestionPaperFlow = ({
    currentQuestionIndex,
    setCurrentQuestionIndex,
}: AddQuestionPaperFlowProps) => {
    const { t } = useTranslation('assessmentQuestionPapersPage');
    const ways = useAddPaperWays();
    const {
        chooserOpen,
        way,
        vsmartFile,
        setChooserOpen,
        pickWay,
        handOffToVsmart,
        closeWay,
        backToChooser,
    } = useAddPaperFlowStore();
    // The store outlives the page: close everything when leaving it, so nothing
    // re-opens on the next visit.
    useEffect(
        () => () => {
            setChooserOpen(false);
            closeWay();
        },
        [setChooserOpen, closeWay]
    );
    const onWayOpenChange = (open: boolean) => {
        if (!open) closeWay();
    };

    return (
        <>
            <MyDialog
                heading={t('chooser.heading')}
                open={chooserOpen}
                onOpenChange={setChooserOpen}
                dialogWidth="max-w-2xl"
            >
                <div className="flex flex-col gap-3">
                    <p className="text-body text-neutral-600">{t('chooser.subtitle')}</p>
                    {ways(pickWay)}
                    <p className="flex items-center gap-2 text-caption text-neutral-500">
                        <Info size={16} className="shrink-0" />
                        {t('chooser.footnote')}
                    </p>
                </div>
            </MyDialog>
            <GenerateWithAiDialog open={way === 'ai'} onOpenChange={onWayOpenChange} />
            <UploadQuestionPaperDialog
                open={way === 'upload'}
                onOpenChange={onWayOpenChange}
                onBack={backToChooser}
                onPdfPicked={handOffToVsmart}
                currentQuestionIndex={currentQuestionIndex}
                setCurrentQuestionIndex={setCurrentQuestionIndex}
            />
            <VsmartExtractDialog
                open={way === 'vsmart'}
                onOpenChange={onWayOpenChange}
                onBack={backToChooser}
                initialFile={vsmartFile}
            />
            <CreateQuestionPaperDialog
                open={way === 'manual'}
                onOpenChange={onWayOpenChange}
                onBack={backToChooser}
                currentQuestionIndex={currentQuestionIndex}
                setCurrentQuestionIndex={setCurrentQuestionIndex}
            />
        </>
    );
};
