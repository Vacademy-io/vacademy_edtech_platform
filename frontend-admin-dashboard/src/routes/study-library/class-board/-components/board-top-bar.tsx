import {
    ArrowLeft,
    CaretDown,
    CheckCircle,
    CloudSlash,
    CornersIn,
    CornersOut,
    FloppyDisk,
    FolderOpen,
    Spinner,
    WarningCircle,
} from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Switch } from '@/components/ui/switch';
import { cn } from '@/lib/utils';
import type { BoardSaveStatus } from '@/components/common/class-board/board-save';

interface BoardTopBarProps {
    batchName: string;
    boardName: string;
    saveStatus: BoardSaveStatus;
    shared: boolean;
    shareBusy: boolean;
    isFullscreen: boolean;
    onBack: () => void;
    onOpenBoards: () => void;
    onOpenContent: () => void;
    onSaveToLecture: () => void;
    onShareChange: (shared: boolean) => void;
    onToggleFullscreen: () => void;
}

const BAR_BUTTON = 'h-11 shrink-0 touch-manipulation sm:min-w-0';
const BAR_ICON_BUTTON = 'h-11 w-11 shrink-0 touch-manipulation';

export function BoardTopBar({
    batchName,
    boardName,
    saveStatus,
    shared,
    shareBusy,
    isFullscreen,
    onBack,
    onOpenBoards,
    onOpenContent,
    onSaveToLecture,
    onShareChange,
    onToggleFullscreen,
}: BoardTopBarProps) {
    const { t } = useTranslation('classBoard');
    return (
        <header className="flex shrink-0 items-center gap-2 border-b border-neutral-200 bg-white p-2 sm:px-3">
            <MyButton
                type="button"
                buttonType="secondary"
                layoutVariant="icon"
                scale="large"
                className={BAR_ICON_BUTTON}
                aria-label={t('bar.back')}
                title={t('bar.back')}
                onClick={onBack}
                data-testid="board-back"
            >
                <ArrowLeft size={22} />
            </MyButton>

            <div className="flex min-w-0 flex-1 items-center gap-2">
                {batchName && (
                    <span
                        className="hidden min-w-0 max-w-64 truncate text-body text-neutral-500 lg:block"
                        title={batchName}
                    >
                        {batchName}
                    </span>
                )}
                <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    className={cn(BAR_BUTTON, 'min-w-0 max-w-full px-3')}
                    title={t('bar.boards')}
                    onClick={onOpenBoards}
                    data-testid="board-switcher"
                >
                    <span className="truncate font-semibold text-neutral-700">{boardName}</span>
                    <CaretDown size={16} className="shrink-0" aria-hidden />
                </MyButton>
                <SaveIndicator status={saveStatus} />
            </div>

            <label
                className="flex shrink-0 cursor-pointer items-center gap-2 text-caption text-neutral-600"
                title={t('bar.shareHelp')}
            >
                <Switch
                    checked={shared}
                    disabled={shareBusy}
                    onCheckedChange={onShareChange}
                    aria-label={t('bar.share')}
                    aria-describedby="board-share-help"
                    data-testid="board-share"
                />
                <span className="hidden flex-col md:flex">
                    <span className="font-semibold text-neutral-700">{t('bar.share')}</span>
                    <span id="board-share-help" className="hidden text-neutral-500 xl:block">
                        {t('bar.shareHelp')}
                    </span>
                </span>
            </label>

            <MyButton
                type="button"
                buttonType="secondary"
                scale="large"
                className={cn(BAR_BUTTON, 'px-3')}
                onClick={onSaveToLecture}
                title={t('bar.saveToLecture')}
                aria-label={t('bar.saveToLecture')}
                data-testid="board-save-to-lecture"
            >
                <FloppyDisk size={20} />
                <span className="hidden lg:inline">{t('bar.saveToLecture')}</span>
            </MyButton>

            <MyButton
                type="button"
                buttonType="primary"
                scale="large"
                className={cn(BAR_BUTTON, 'px-3')}
                onClick={onOpenContent}
                title={t('bar.content')}
                data-testid="board-content"
            >
                <FolderOpen size={20} />
                <span className="hidden sm:inline">{t('bar.content')}</span>
            </MyButton>

            <MyButton
                type="button"
                buttonType="secondary"
                layoutVariant="icon"
                scale="large"
                className={cn(BAR_ICON_BUTTON, 'hidden sm:inline-flex')}
                aria-label={isFullscreen ? t('bar.exitFullscreen') : t('bar.fullscreen')}
                title={isFullscreen ? t('bar.exitFullscreen') : t('bar.fullscreen')}
                onClick={onToggleFullscreen}
                data-testid="board-fullscreen"
            >
                {isFullscreen ? <CornersIn size={22} /> : <CornersOut size={22} />}
            </MyButton>
        </header>
    );
}

function SaveIndicator({ status }: { status: BoardSaveStatus }) {
    const { t } = useTranslation('classBoard');
    const tone =
        status === 'conflict' || status === 'too_big'
            ? 'text-danger-600'
            : status === 'retrying'
              ? 'text-warning-600'
              : 'text-neutral-500';
    return (
        <span
            className={cn('flex shrink-0 items-center gap-1 text-caption', tone)}
            role="status"
            aria-live="polite"
            data-testid="board-save-status"
            data-status={status}
            title={t(`save.${status}`)}
        >
            {status === 'saved' && <CheckCircle size={18} className="text-success-600" />}
            {(status === 'saving' || status === 'unsaved') && (
                <Spinner size={18} className="animate-spin" />
            )}
            {status === 'retrying' && <CloudSlash size={18} />}
            {(status === 'conflict' || status === 'too_big') && <WarningCircle size={18} />}
            <span className="hidden sm:inline">{t(`save.${status}`)}</span>
        </span>
    );
}
