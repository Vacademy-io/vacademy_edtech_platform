import {
    ArrowClockwise,
    ArrowCounterClockwise,
    ArrowUpRight,
    Circle,
    Cursor,
    Eraser,
    FrameCorners,
    Hand,
    Highlighter,
    LineSegment,
    Minus,
    PencilSimple,
    Plus,
    Rectangle,
    TextT,
    Trash,
} from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { INK_COLOURS, inkHex } from '@/components/common/class-board/board-tools';
import type { BoardTool, InkColourKey } from '@/components/common/class-board/board-tools';

/**
 * The board's own toolbar (the editor's small desktop chrome is hidden):
 * finger-sized, one row that scrolls sideways on a narrow screen.
 */
interface BoardToolbarProps {
    tool: BoardTool;
    ink: InkColourKey;
    disabled: boolean;
    zoomPercent: number;
    hasSelection: boolean;
    onTool: (tool: BoardTool) => void;
    onInk: (ink: InkColourKey) => void;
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
];

export function BoardToolbar({
    tool,
    ink,
    disabled,
    zoomPercent,
    hasSelection,
    onTool,
    onInk,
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

            {INK_COLOURS.map((colour) => (
                <ToolButton
                    key={colour.key}
                    label={t(`colours.${colour.key}`)}
                    disabled={disabled}
                    onClick={() => onInk(colour.key)}
                    testId={`ink-${colour.key}`}
                >
                    <span
                        className={cn(
                            'block size-6 rounded-full border border-neutral-300',
                            ink === colour.key &&
                                'ring-2 ring-primary-500 ring-offset-2 ring-offset-white'
                        )}
                        // The swatch shows the ink colour itself — a data value, not a theme colour.
                        style={{ backgroundColor: inkHex(colour.key, swatchTool) }}
                    />
                </ToolButton>
            ))}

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
        </div>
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
