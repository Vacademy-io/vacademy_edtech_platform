import {
    ArrowClockwise,
    ArrowCounterClockwise,
    ArrowUpRight,
    Circle,
    Cursor,
    DotsThreeOutline,
    Eraser,
    FrameCorners,
    Hand,
    Highlighter,
    LineSegment,
    Minus,
    PaintBrush,
    PencilSimple,
    Plus,
    Rectangle,
    TextT,
    Trash,
    WaveSine,
} from '@phosphor-icons/react';
import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import {
    INK_COLOURS,
    MAIN_INK_KEYS,
    STROKE_WIDTHS,
    inkHex,
} from '@/components/common/class-board/board-tools';
import type {
    BoardTool,
    InkColourKey,
    StrokeWidthKey,
} from '@/components/common/class-board/board-tools';

/**
 * The board's own toolbar (the editor's small desktop chrome is hidden):
 * finger-sized, one row that scrolls sideways on a narrow screen. The tools
 * used all the time are on the row; line widths and extra colours are under
 * "Ink", everything else under "More".
 */
interface BoardToolbarProps {
    tool: BoardTool;
    ink: InkColourKey;
    strokeWidth: StrokeWidthKey;
    disabled: boolean;
    zoomPercent: number;
    hasSelection: boolean;
    onTool: (tool: BoardTool) => void;
    onInk: (ink: InkColourKey) => void;
    onStrokeWidth: (width: StrokeWidthKey) => void;
    /** The "More" menu (rendered inside its popover). */
    more: ReactNode;
    moreOpen: boolean;
    onMoreOpenChange: (open: boolean) => void;
    onUndo: () => void;
    onRedo: () => void;
    onZoomIn: () => void;
    onZoomOut: () => void;
    onZoomReset: () => void;
    onFit: () => void;
    onDeleteSelection: () => void;
}

const TOOLS: ReadonlyArray<{ tool: BoardTool; icon: typeof Cursor }> = [
    { tool: 'select', icon: Cursor },
    { tool: 'hand', icon: Hand },
    { tool: 'pen', icon: PencilSimple },
    { tool: 'highlighter', icon: Highlighter },
    { tool: 'eraser', icon: Eraser },
    { tool: 'rectangle', icon: Rectangle },
    { tool: 'ellipse', icon: Circle },
    { tool: 'line', icon: LineSegment },
    { tool: 'arrow', icon: ArrowUpRight },
    { tool: 'text', icon: TextT },
    { tool: 'laser', icon: WaveSine },
];

/** How thick each width's sample line is drawn in the "Ink" popover. */
const WIDTH_SAMPLE: Record<StrokeWidthKey, string> = {
    thin: 'h-px',
    medium: 'h-1',
    thick: 'h-2',
};

export function BoardToolbar({
    tool,
    ink,
    strokeWidth,
    disabled,
    zoomPercent,
    hasSelection,
    onTool,
    onInk,
    onStrokeWidth,
    more,
    moreOpen,
    onMoreOpenChange,
    onUndo,
    onRedo,
    onZoomIn,
    onZoomOut,
    onZoomReset,
    onFit,
    onDeleteSelection,
}: BoardToolbarProps) {
    const { t } = useTranslation('classBoard');
    const swatchTool: BoardTool = tool === 'highlighter' ? 'highlighter' : 'pen';

    return (
        <div
            role="toolbar"
            aria-label={t('tools.label')}
            data-board-toolbar
            className="pointer-events-auto flex max-w-full touch-manipulation items-center gap-1 overflow-x-auto rounded-lg border border-neutral-200 bg-white p-1 shadow-lg"
            onContextMenu={(event) => event.preventDefault()}
        >
            {TOOLS.map(({ tool: item, icon: Icon }) => (
                <ToolButton
                    key={item}
                    label={t(`tools.${item}`)}
                    active={tool === item}
                    disabled={disabled}
                    onClick={() => onTool(item)}
                    testId={`tool-${item}`}
                >
                    <Icon size={24} />
                </ToolButton>
            ))}

            <Divider />

            {INK_COLOURS.filter((colour) => MAIN_INK_KEYS.indexOf(colour.key) >= 0).map(
                (colour) => (
                    <ToolButton
                        key={colour.key}
                        label={t(`colours.${colour.key}`)}
                        disabled={disabled}
                        onClick={() => onInk(colour.key)}
                        testId={`ink-${colour.key}`}
                    >
                        <Swatch colour={inkHex(colour.key, swatchTool)} on={ink === colour.key} />
                    </ToolButton>
                )
            )}

            <Popover>
                <PopoverTrigger asChild>
                    <MyButton
                        type="button"
                        layoutVariant="icon"
                        scale="large"
                        buttonType="text"
                        aria-label={t('tools.inkStyle')}
                        title={t('tools.inkStyle')}
                        disable={disabled}
                        data-testid="board-ink-style"
                        className={cn(
                            'h-12 w-12 shrink-0 touch-manipulation rounded-lg text-neutral-600 hover:bg-neutral-100 disabled:text-neutral-300',
                            (MAIN_INK_KEYS.indexOf(ink) < 0 || strokeWidth !== 'medium') &&
                                'bg-primary-100 text-primary-500 hover:bg-primary-100'
                        )}
                    >
                        <PaintBrush size={24} />
                    </MyButton>
                </PopoverTrigger>
                <PopoverContent side="top" align="center" className="w-64 p-3">
                    <div className="flex flex-col gap-3">
                        <span className="text-caption font-semibold text-neutral-500">
                            {t('tools.width')}
                        </span>
                        <div className="flex gap-2" role="group" aria-label={t('tools.width')}>
                            {STROKE_WIDTHS.map((width) => (
                                <MyButton
                                    key={width}
                                    type="button"
                                    buttonType={strokeWidth === width ? 'primary' : 'secondary'}
                                    scale="medium"
                                    aria-pressed={strokeWidth === width}
                                    aria-label={t(`tools.widths.${width}`)}
                                    title={t(`tools.widths.${width}`)}
                                    className="h-12 min-w-0 flex-1 touch-manipulation px-3 sm:min-w-0"
                                    onClick={() => onStrokeWidth(width)}
                                    data-testid={`board-width-${width}`}
                                >
                                    <span
                                        className={cn(
                                            'block w-full rounded-full bg-current',
                                            WIDTH_SAMPLE[width]
                                        )}
                                    />
                                </MyButton>
                            ))}
                        </div>
                        <span className="text-caption font-semibold text-neutral-500">
                            {t('tools.moreColours')}
                        </span>
                        <div className="flex gap-1">
                            {INK_COLOURS.filter(
                                (colour) => MAIN_INK_KEYS.indexOf(colour.key) < 0
                            ).map((colour) => (
                                <ToolButton
                                    key={colour.key}
                                    label={t(`colours.${colour.key}`)}
                                    onClick={() => onInk(colour.key)}
                                    testId={`ink-${colour.key}`}
                                >
                                    <Swatch
                                        colour={inkHex(colour.key, swatchTool)}
                                        on={ink === colour.key}
                                    />
                                </ToolButton>
                            ))}
                        </div>
                    </div>
                </PopoverContent>
            </Popover>

            <Divider />

            <ToolButton label={t('tools.undo')} disabled={disabled} onClick={onUndo} testId="undo">
                <ArrowCounterClockwise size={24} />
            </ToolButton>
            <ToolButton label={t('tools.redo')} disabled={disabled} onClick={onRedo} testId="redo">
                <ArrowClockwise size={24} />
            </ToolButton>
            <ToolButton
                label={t('tools.deleteSelection')}
                disabled={disabled || !hasSelection}
                onClick={onDeleteSelection}
                testId="delete-selection"
            >
                <Trash size={24} />
            </ToolButton>

            <Divider />

            <ToolButton
                label={t('tools.zoomOut')}
                disabled={disabled}
                onClick={onZoomOut}
                testId="zoom-out"
            >
                <Minus size={22} />
            </ToolButton>
            <MyButton
                type="button"
                buttonType="text"
                scale="large"
                disable={disabled}
                onClick={onZoomReset}
                title={t('tools.zoomReset')}
                aria-label={t('tools.zoomReset')}
                data-testid="board-zoom-reset"
                className="h-12 w-14 shrink-0 rounded-lg px-0 text-caption font-semibold tabular-nums text-neutral-600 hover:bg-neutral-100 disabled:text-neutral-300 sm:min-w-0"
            >
                {t('tools.zoomValue', { percent: zoomPercent })}
            </MyButton>
            <ToolButton
                label={t('tools.zoomIn')}
                disabled={disabled}
                onClick={onZoomIn}
                testId="zoom-in"
            >
                <Plus size={22} />
            </ToolButton>
            <ToolButton label={t('tools.fit')} disabled={disabled} onClick={onFit} testId="fit">
                <FrameCorners size={24} />
            </ToolButton>

            <Divider />

            <Popover open={moreOpen} onOpenChange={onMoreOpenChange}>
                <PopoverTrigger asChild>
                    <MyButton
                        type="button"
                        scale="large"
                        buttonType="text"
                        aria-label={t('tools.more')}
                        title={t('tools.more')}
                        disable={disabled}
                        data-testid="board-more-button"
                        className={cn(
                            'h-12 shrink-0 touch-manipulation gap-2 rounded-lg px-3 text-caption font-semibold text-neutral-600 hover:bg-neutral-100 disabled:text-neutral-300 sm:min-w-0',
                            moreOpen && 'bg-primary-100 text-primary-500 hover:bg-primary-100'
                        )}
                    >
                        <DotsThreeOutline size={24} weight="fill" />
                        <span className="hidden md:inline">{t('tools.more')}</span>
                    </MyButton>
                </PopoverTrigger>
                <PopoverContent
                    side="top"
                    align="end"
                    collisionPadding={8}
                    className="max-h-[--radix-popover-content-available-height] w-80 max-w-full overflow-y-auto p-3" // design-lint-ignore: Radix runtime CSS var
                >
                    {more}
                </PopoverContent>
            </Popover>
        </div>
    );
}

/** A round sample of an ink colour (the colour is a data value, not a theme colour). */
function Swatch({ colour, on }: { colour: string; on: boolean }) {
    return (
        <span
            className={cn(
                'block size-6 rounded-full border border-neutral-300',
                on && 'ring-2 ring-primary-500 ring-offset-2 ring-offset-white'
            )}
            style={{ backgroundColor: colour }}
        />
    );
}

function Divider() {
    return <span className="mx-1 h-8 w-px shrink-0 bg-neutral-200" aria-hidden />;
}

function ToolButton({
    label,
    active,
    disabled,
    onClick,
    testId,
    children,
}: {
    label: string;
    active?: boolean;
    disabled?: boolean;
    onClick: () => void;
    testId: string;
    children: React.ReactNode;
}) {
    return (
        <MyButton
            type="button"
            layoutVariant="icon"
            scale="large"
            buttonType="text"
            aria-label={label}
            aria-pressed={active}
            title={label}
            disable={disabled}
            onClick={onClick}
            data-testid={`board-${testId}`}
            className={cn(
                'h-12 w-12 shrink-0 touch-manipulation rounded-lg text-neutral-600 hover:bg-neutral-100 disabled:text-neutral-300',
                active && 'bg-primary-100 text-primary-500 hover:bg-primary-100'
            )}
        >
            {children}
        </MyButton>
    );
}
