import type { ReactNode } from 'react';
import {
    ArrowLineDown,
    ArrowLineUp,
    ArrowSquareRight,
    Camera,
    Copy,
    DiceFive,
    DotsNine,
    DownloadSimple,
    FrameCorners,
    GridFour,
    Image as ImageIcon,
    LockSimple,
    LockSimpleOpen,
    Moon,
    Note,
    Rows,
    Selection,
    Square,
    Timer,
} from '@phosphor-icons/react';
import type { Icon } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { Switch } from '@/components/ui/switch';
import { cn } from '@/lib/utils';
import { NOTE_COLOURS } from '@/components/common/class-board/board-classroom';
import type { NoteColourKey } from '@/components/common/class-board/board-classroom';
import { BOARD_PATTERNS } from '@/components/common/class-board/board-scene';
import type { BoardPattern, BoardTheme } from '@/components/common/class-board/board-scene';

/**
 * Everything behind the toolbar's "More": the tools a class needs now and
 * then, grouped so the main row stays short. Each button is finger-sized and
 * says what it does.
 */
export interface BoardSectionLink {
    id: string;
    name: string;
}

export type MoreAction =
    | 'picture'
    | 'camera'
    | 'section'
    | 'blank'
    | 'timer'
    | 'picker'
    | 'curtain'
    | 'duplicate'
    | 'lock'
    | 'unlockAll'
    | 'front'
    | 'back'
    | 'saveSelection'
    | 'exportView'
    | 'exportBoard';

interface BoardMoreMenuProps {
    hasSelection: boolean;
    hasLocked: boolean;
    theme: BoardTheme;
    pattern: BoardPattern;
    sections: readonly BoardSectionLink[];
    /** Widgets that are showing (their buttons read as "on"). */
    active: { timer: boolean; picker: boolean; curtain: boolean };
    /** Actions this board does not offer (left out of the menu). */
    hidden?: readonly MoreAction[];
    onAction: (action: MoreAction) => void;
    onNote: (colour: NoteColourKey) => void;
    onTheme: (theme: BoardTheme) => void;
    onPattern: (pattern: BoardPattern) => void;
    onSection: (id: string) => void;
}

const PATTERN_ICON: Record<BoardPattern, Icon> = {
    plain: Square,
    grid: GridFour,
    lines: Rows,
    dots: DotsNine,
};

export function BoardMoreMenu({
    hasSelection,
    hasLocked,
    theme,
    pattern,
    sections,
    active,
    hidden,
    onAction,
    onNote,
    onTheme,
    onPattern,
    onSection,
}: BoardMoreMenuProps) {
    const { t } = useTranslation('classBoard');
    const shows = (action: MoreAction) => !hidden || hidden.indexOf(action) < 0;
    const item = (
        action: MoreAction,
        IconComponent: Icon,
        options?: { disabled?: boolean; on?: boolean }
    ) =>
        shows(action) ? (
            <MenuButton
                key={action}
                label={t(`more.${action}`)}
                disabled={options?.disabled}
                on={options?.on}
                onClick={() => onAction(action)}
                testId={`board-more-${action}`}
            >
                <IconComponent size={22} />
            </MenuButton>
        ) : null;

    return (
        <div className="flex flex-col gap-4" data-testid="board-more">
            <Group title={t('more.groupAdd')}>
                {item('picture', ImageIcon)}
                {item('camera', Camera)}
                {item('section', FrameCorners)}
                {item('blank', ArrowSquareRight)}
                <div className="col-span-2 flex items-center gap-2">
                    <Note size={22} className="shrink-0 text-neutral-600" aria-hidden />
                    <span className="min-w-0 flex-1 text-body text-neutral-700">
                        {t('more.note')}
                    </span>
                    {NOTE_COLOURS.map((colour) => (
                        <MyButton
                            key={colour.key}
                            type="button"
                            buttonType="text"
                            layoutVariant="icon"
                            scale="large"
                            className="size-11 shrink-0 touch-manipulation rounded-lg hover:bg-neutral-100"
                            aria-label={t('more.noteColour', {
                                colour: t(`more.noteColours.${colour.key}`),
                            })}
                            title={t(`more.noteColours.${colour.key}`)}
                            onClick={() => onNote(colour.key)}
                            data-testid={`board-note-${colour.key}`}
                        >
                            <span
                                className="block size-7 rounded-sm border border-neutral-300"
                                // The swatch shows the note's own paper colour — a data value.
                                style={{ backgroundColor: colour.fill }}
                            />
                        </MyButton>
                    ))}
                </div>
            </Group>

            <Group title={t('more.groupClass')}>
                {item('timer', Timer, { on: active.timer })}
                {item('picker', DiceFive, { on: active.picker })}
                {item('curtain', Selection, { on: active.curtain })}
            </Group>

            <Group title={t('more.groupBoard')}>
                <div
                    className="col-span-2 flex gap-2"
                    role="group"
                    aria-label={t('more.background')}
                >
                    {BOARD_PATTERNS.map((value) => {
                        const IconComponent = PATTERN_ICON[value];
                        return (
                            <MyButton
                                key={value}
                                type="button"
                                buttonType={pattern === value ? 'primary' : 'secondary'}
                                scale="medium"
                                aria-pressed={pattern === value}
                                className="h-12 min-w-0 flex-1 touch-manipulation flex-col gap-0 px-1 text-caption sm:min-w-0"
                                onClick={() => onPattern(value)}
                                data-testid={`board-pattern-${value}`}
                            >
                                <IconComponent size={18} />
                                {t(`more.patterns.${value}`)}
                            </MyButton>
                        );
                    })}
                </div>
                <label className="col-span-2 flex min-h-11 cursor-pointer items-center gap-3 text-body text-neutral-700">
                    <Moon size={22} className="shrink-0 text-neutral-600" aria-hidden />
                    <span className="min-w-0 flex-1">{t('more.dark')}</span>
                    <Switch
                        checked={theme === 'dark'}
                        onCheckedChange={(on) => onTheme(on ? 'dark' : 'light')}
                        aria-label={t('more.dark')}
                        data-testid="board-dark"
                    />
                </label>
                {sections.length > 0 && (
                    <div className="col-span-2 flex flex-col gap-1">
                        <span className="text-caption font-semibold text-neutral-500">
                            {t('more.sections')}
                        </span>
                        <div className="flex max-h-40 flex-col gap-1 overflow-y-auto">
                            {sections.map((section, i) => (
                                <MyButton
                                    key={section.id}
                                    type="button"
                                    buttonType="text"
                                    scale="medium"
                                    className="h-11 w-full touch-manipulation justify-start gap-2 px-2 text-neutral-700 hover:bg-neutral-100 sm:min-w-0"
                                    onClick={() => onSection(section.id)}
                                >
                                    <FrameCorners size={18} className="shrink-0" aria-hidden />
                                    <span className="truncate">
                                        {section.name || t('more.sectionNumber', { number: i + 1 })}
                                    </span>
                                </MyButton>
                            ))}
                        </div>
                    </div>
                )}
            </Group>

            <Group title={t('more.groupSelected')}>
                {item('duplicate', Copy, { disabled: !hasSelection })}
                {item('lock', LockSimple, { disabled: !hasSelection })}
                {item('front', ArrowLineUp, { disabled: !hasSelection })}
                {item('back', ArrowLineDown, { disabled: !hasSelection })}
                {item('saveSelection', DownloadSimple, { disabled: !hasSelection })}
                {item('unlockAll', LockSimpleOpen, { disabled: !hasLocked })}
            </Group>

            <Group title={t('more.groupExport')}>
                {item('exportView', DownloadSimple)}
                {item('exportBoard', DownloadSimple)}
            </Group>
        </div>
    );
}

function Group({ title, children }: { title: string; children: ReactNode }) {
    return (
        <section className="flex flex-col gap-2">
            <h3 className="text-caption font-semibold uppercase text-neutral-500">{title}</h3>
            <div className="grid grid-cols-2 gap-2">{children}</div>
        </section>
    );
}

function MenuButton({
    label,
    disabled,
    on,
    onClick,
    testId,
    children,
}: {
    label: string;
    disabled?: boolean;
    on?: boolean;
    onClick: () => void;
    testId: string;
    children: ReactNode;
}) {
    return (
        <MyButton
            type="button"
            buttonType="secondary"
            scale="large"
            disable={disabled}
            aria-pressed={on}
            onClick={onClick}
            data-testid={testId}
            className={cn(
                'h-auto min-h-12 w-full touch-manipulation justify-start gap-2 whitespace-normal px-3 py-2 text-start text-caption font-semibold sm:min-w-0',
                on && 'border-primary-500 bg-primary-100 text-primary-500'
            )}
        >
            <span className="shrink-0">{children}</span>
            <span className="min-w-0 flex-1 break-words">{label}</span>
        </MyButton>
    );
}
