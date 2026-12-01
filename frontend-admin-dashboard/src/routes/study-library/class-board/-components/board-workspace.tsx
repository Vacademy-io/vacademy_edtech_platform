import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    CaptureUpdateAction,
    Excalidraw,
    exportToBlob,
    getSceneVersion,
    newElementWith,
} from '@excalidraw/excalidraw';
import { convertToExcalidrawElements } from '@excalidraw/excalidraw/data/transform';
import { newFrameElement, newImageElement } from '@excalidraw/excalidraw/element/newElement';
import { getStateForZoom } from '@excalidraw/excalidraw/scene/zoom';
import { getNormalizedZoom } from '@excalidraw/excalidraw/scene/normalize';
import type {
    ExcalidrawElement,
    FileId,
    NonDeleted,
    ExcalidrawEmbeddableElement,
} from '@excalidraw/excalidraw/element/types';
import type {
    AppState,
    BinaryFileData,
    BinaryFiles,
    ExcalidrawImperativeAPI,
    ExcalidrawInitialDataState,
    ExcalidrawProps,
} from '@excalidraw/excalidraw/types';
import { MyButton } from '@/components/design-system/button';
import {
    AlertDialog,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { createBoardRuntime } from '@/components/common/class-board/board-runtime';
import { createBoardSaver } from '@/components/common/class-board/board-save';
import type { BoardSaveStatus } from '@/components/common/class-board/board-save';
import {
    BOARD_BACKGROUND,
    customDataWithEmbed,
    isBoardEmbedLink,
    parseScene,
    readEmbedData,
    readEmbedTitle,
    sameEmbedState,
    serializeScene,
    utf8Bytes,
} from '@/components/common/class-board/board-scene';
import {
    exportEmbedIds,
    presentationFile,
    selectExportElements,
    toStockScene,
} from '@/components/common/class-board/board-export';
import type { ExportImage } from '@/components/common/class-board/board-export';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';
import { placeEmbed } from '@/components/common/class-board/board-placement';
import {
    createEmbedElement,
    insertEmbedElement,
    occupiedRects,
} from '@/components/common/class-board/embed-element';
import {
    DEFAULT_INK,
    DEFAULT_STROKE_WIDTH,
    boardToolFromEditor,
    editorToolFor,
    strokeStyleFor,
} from '@/components/common/class-board/board-tools';
import type {
    BoardTool,
    InkColourKey,
    StrokeWidthKey,
} from '@/components/common/class-board/board-tools';
import { sheetColour, sheetStyle } from '@/components/common/class-board/board-background';
import {
    HIGHLIGHTER_OPACITY,
    highlighterFor,
    noteEdgeFor,
    noteFillFor,
    noteTextFor,
    recolourForTheme,
    themeColourPatches,
} from '@/components/common/class-board/board-dark';
import {
    NOTE_COLOURS,
    NOTE_FONT_SIZE,
    NOTE_TEXT_COLOUR,
    blankSpaceScroll,
    keepEmbedsLow,
    noteRect,
    pictureRect,
    restack,
} from '@/components/common/class-board/board-classroom';
import type { NoteColourKey } from '@/components/common/class-board/board-classroom';
import type {
    BoardPattern,
    BoardTheme,
    BoardView,
} from '@/components/common/class-board/board-scene';
import { itemTypeOf } from '@/components/common/class-board/board-library';
import type { BoardLibraryItem } from '@/components/common/class-board/board-library';
import {
    DUPLICATE_OFFSET,
    duplicateElements,
    importDrawing,
    readDrawingFile,
} from '@/components/common/class-board/board-import';
import { embedCanTeach, embedControlGroup } from '@/components/common/class-board/board-kinds';
import { getPublicUrl } from '@/services/upload_file';
import type { EmbedBox } from '@/components/common/class-board/strip-layout';
import { saveClassBoardScene } from '@/services/class-board';
import type { ClassBoardDetail, ClassBoardItem } from '@/services/class-board';
import { BoardRuntimeContext } from './board-context';
import { BoardToolbar } from './board-toolbar';
import { BoardTopBar } from './board-top-bar';
import { BoardsDialog } from './boards-dialog';
import { ContentDrawer } from './content-drawer';
import { captureEmbed, placeholderImage } from './export/capture-embeds';
import { AddToLectureDialog } from './export/add-to-lecture-dialog';
import type { AddToLectureSource } from './export/add-to-lecture-dialog';
import { SaveToLectureDialog } from './export/save-to-lecture-dialog';
import type {
    ExportScope,
    PreparedExport,
    SavedLecturePlace,
} from './export/save-to-lecture-dialog';
import { EmbedStrips } from './embed-strips';
import type { EmbedStripsHandle, StripEmbed, StripGeometry } from './embed-strips';
import { BoardEmbed, UnknownEmbed } from './embeds/board-embed';
import { BoardMoreMenu } from './tools/board-more-menu';
import type { BoardSectionLink, MoreAction } from './tools/board-more-menu';
import { Curtain } from './tools/curtain';
import { PickerWidget } from './tools/picker-widget';
import { readPicture } from './tools/read-picture';
import { TimerWidget } from './tools/timer-widget';
import { embedAspect } from '@/components/common/class-board/embed-aspect';
import type { BoardBatchRef } from './use-board-library';
import './class-board.css';

/**
 * One open board: the canvas, the placed lectures under the ink, their
 * control strips above it, the toolbars and autosave.
 *
 * Layers, bottom to top (all inside the surface div):
 *   board colour → lecture players (the editor's embeddable containers, z 0)
 *   → static canvas (ink, shapes) → interactive canvas (selection, pointer)
 *   → control strips → toolbar.
 * The players and the strips talk through `runtime`, never through React
 * state of this component, so a stroke re-renders neither.
 */

const AUTOSAVE_DELAY_MS = 2000;
/** A position is written into the element a moment after the last step. */
const PERSIST_DELAY_MS = 500;
/** Room kept free above the bottom edge for the toolbar (strips stay clear of it). */
const TOOLBAR_INSET = 84;
const ZOOM_STEP = 1.25;
/** Long side of a downloaded picture of the board, in pixels. */
const PICTURE_EXPORT_MAX_SIDE = 4096;
/** Where "new blank space" leaves the content's edge, in screen pixels from the left. */
const BLANK_SPACE_INSET = 24;

// Module constant so the editor's memo comparison sees the same object every render.
const UI_OPTIONS: ExcalidrawProps['UIOptions'] = {
    canvasActions: {
        loadScene: false,
        export: false,
        saveToActiveFile: false,
        saveAsImage: false,
        toggleTheme: false,
        changeViewBackgroundColor: false,
        clearCanvas: false,
    },
    tools: { image: false },
};

/** Only our own lectures are embeds on a board (a pasted link stays a link). */
const validateEmbeddable = (link: string) => isBoardEmbedLink(link);

function isWritable(target: EventTarget | null): boolean {
    const el = target as HTMLElement | null;
    if (!el || !el.tagName) return false;
    const tag = el.tagName;
    return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || el.isContentEditable;
}

export interface BoardWorkspaceProps {
    board: ClassBoardDetail;
    batch: BoardBatchRef | null;
    batchName: string;
    boards: readonly ClassBoardItem[];
    boardsBusy: boolean;
    shared: boolean;
    shareBusy: boolean;
    onBack: () => void;
    onOpenBoard: (id: string) => void;
    onCreateBoard: () => void;
    onRenameBoard: (id: string, name: string) => Promise<void>;
    /** Resolves true once the board is gone on the server. */
    onDeleteBoard: (id: string) => Promise<boolean>;
    onShareChange: (shared: boolean) => void;
    /** Load the board again from the server (drops the local scene). */
    onReload: () => void;
    /** Save `sceneJson` as a new board and open it. Rejects when that fails. */
    onKeepCopy: (sceneJson: string) => Promise<void>;
    /** Open Teach mode on a placed lecture (called once the board is saved). */
    onTeachLecture: (data: BoardEmbedData) => void;
    /** Open the lecture a board was just saved into. */
    onOpenLecture: (place: SavedLecturePlace) => void;
    /** Open the slide behind a card in its own viewer, in a new tab. */
    onOpenSlideInTab: (data: BoardEmbedData) => void;
    /** The course + batch a batch id stands for (the board's own when none is given). Null when this user cannot open it. */
    sourceBatchOf: (packageSessionId: string | undefined) => BoardBatchRef | null;
    /** Whether this user can read the batch a placed item was taken from. */
    canReachSource: (packageSessionId: string | undefined) => boolean;
}

export function BoardWorkspace({
    board,
    batch,
    batchName,
    boards,
    boardsBusy,
    shared,
    shareBusy,
    onBack,
    onOpenBoard,
    onCreateBoard,
    onRenameBoard,
    onDeleteBoard,
    onShareChange,
    onReload,
    onKeepCopy,
    onTeachLecture,
    onOpenLecture,
    onOpenSlideInTab,
    sourceBatchOf,
    canReachSource,
}: BoardWorkspaceProps) {
    const { t } = useTranslation('classBoard');
    const boardId = board.id;

    const [parsed] = useState(() => parseScene(board.scene_json));
    const [runtime] = useState(createBoardRuntime);
    const [api, setApi] = useState<ExcalidrawImperativeAPI | null>(null);
    const [tool, setTool] = useState<BoardTool>('pen');
    const [ink, setInk] = useState<InkColourKey>(DEFAULT_INK);
    const [strokeWidth, setStrokeWidth] = useState<StrokeWidthKey>(DEFAULT_STROKE_WIDTH);
    // How the board itself looks (saved with the scene).
    const [theme, setTheme] = useState<BoardTheme>(parsed.theme);
    const [pattern, setPattern] = useState<BoardPattern>(parsed.pattern);
    const themeRef = useRef(theme);
    themeRef.current = theme;
    const patternRef = useRef(pattern);
    patternRef.current = pattern;
    // Classroom widgets: on this screen only, never part of the scene.
    const [moreOpen, setMoreOpen] = useState(false);
    const [timerOpen, setTimerOpen] = useState(false);
    const [pickerOpen, setPickerOpen] = useState(false);
    const [curtainOn, setCurtainOn] = useState(false);
    const [sections, setSections] = useState<BoardSectionLink[]>([]);
    const [hasLocked, setHasLocked] = useState(false);
    const pictureInput = useRef<HTMLInputElement>(null);
    const cameraInput = useRef<HTMLInputElement>(null);
    const [saveStatus, setSaveStatus] = useState<BoardSaveStatus>('saved');
    const [embeds, setEmbeds] = useState<StripEmbed[]>([]);
    const [focusedId, setFocusedId] = useState<string | null>(null);
    const [selectionCount, setSelectionCount] = useState(0);
    const [zoomPercent, setZoomPercent] = useState(() =>
        Math.round((parsed.view?.zoom ?? 1) * 100)
    );
    const [isEmpty, setIsEmpty] = useState(parsed.elements.length === 0);
    const [drawerOpen, setDrawerOpen] = useState(false);
    const [boardsOpen, setBoardsOpen] = useState(false);
    const [saveToOpen, setSaveToOpen] = useState(false);
    // The slide being copied into a lecture ("Add to a lecture…"), if any.
    const [addSource, setAddSource] = useState<AddToLectureSource | null>(null);
    const [isFullscreen, setIsFullscreen] = useState(false);
    const [copyBusy, setCopyBusy] = useState(false);
    const [pendingLeave, setPendingLeave] = useState<(() => void) | null>(null);

    const apiRef = useRef<ExcalidrawImperativeAPI | null>(null);
    const toolRef = useRef<BoardTool>('pen');
    const stripsRef = useRef<EmbedStripsHandle>(null);
    const surfaceRef = useRef<HTMLDivElement>(null);
    const lastVersionRef = useRef<number | null>(null);
    const embedKeyRef = useRef('');
    const selectionKeyRef = useRef('');
    const focusedRef = useRef<string | null>(null);
    focusedRef.current = focusedId;
    const pointerDownRef = useRef(false);
    const persistTimers = useRef<Record<string, number>>({});
    const sizeWarnedRef = useRef<'ok' | 'near' | 'over'>('ok');
    const tRef = useRef(t);
    tRef.current = t;

    const buildScene = useCallback((): string => {
        const instance = apiRef.current;
        if (!instance) return board.scene_json || serializeEmpty();
        const state = instance.getAppState();
        return serializeScene({
            // Notes and highlighter are stored in their light colours whatever
            // the board looks like (see board-dark.ts).
            elements: recolourForTheme(instance.getSceneElements(), 'light'),
            files: instance.getFiles() as unknown as Record<string, unknown>,
            view: { scrollX: state.scrollX, scrollY: state.scrollY, zoom: state.zoom.value },
            background: parsed.background,
            theme: themeRef.current,
            pattern: patternRef.current,
            liveEmbeds: (id) => runtime.getLive(id),
        });
        // board.scene_json is only the fallback before the editor exists.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [runtime, parsed.background]);

    const [saver] = useState(() =>
        createBoardSaver({
            delayMs: AUTOSAVE_DELAY_MS,
            initialVersion: board.version,
            buildScene,
            send: (sceneJson, baseVersion) => saveClassBoardScene(boardId, sceneJson, baseVersion),
            onStatus: setSaveStatus,
            onSize: (_bytes, level) => {
                if (level === sizeWarnedRef.current) return;
                sizeWarnedRef.current = level;
                if (level === 'near') toast.warning(tRef.current('size.near'));
                if (level === 'over') toast.error(tRef.current('size.over'));
            },
        })
    );

    const [initialData] = useState<ExcalidrawInitialDataState>(() => ({
        // On a dark board, notes and highlighter are drawn in the colours that
        // read well through the dark filter (see board-dark.ts).
        elements: recolourForTheme(
            parsed.elements,
            parsed.theme
        ) as unknown as ExcalidrawInitialDataState['elements'],
        files: parsed.files as unknown as BinaryFiles,
        appState: {
            // See-through canvas: the board colour is on the surface behind it,
            // so the lecture players can sit between the two.
            viewBackgroundColor: 'transparent',
            ...(parsed.view
                ? {
                      scrollX: parsed.view.scrollX,
                      scrollY: parsed.view.scrollY,
                      zoom: { value: getNormalizedZoom(parsed.view.zoom) },
                  }
                : {}),
            ...strokeStyleFor('pen', DEFAULT_INK),
            currentItemRoughness: 0,
            currentItemBackgroundColor: 'transparent',
            activeTool: { type: 'freedraw', customType: null, locked: false, lastActiveTool: null },
            penMode: false,
            gridModeEnabled: false,
        },
        scrollToContent: !parsed.view && parsed.elements.length > 0,
    }));

    useEffect(() => {
        if (parsed.unreadable) toast.error(tRef.current('load.unreadable'));
    }, [parsed.unreadable]);

    const handleApi = useCallback((instance: ExcalidrawImperativeAPI) => {
        apiRef.current = instance;
        // The editor calls this from its constructor (mid-render): defer the state update.
        window.setTimeout(() => setApi(instance), 0);
    }, []);

    // ------------------------------------------------------------ canvas ---

    // Placed content stays at the bottom of the stack, whichever way something
    // was restacked (the editor's own menu and shortcuts included): a shape
    // sent "behind" a placed item ends up just above it. Not an undo step.
    const stackFix = useRef({ pending: false, tried: '' });
    const fixStack = useCallback(() => {
        const fix = stackFix.current;
        if (fix.pending) return;
        fix.pending = true;
        window.setTimeout(() => {
            fix.pending = false;
            const instance = apiRef.current;
            if (!instance) return;
            const all = instance.getSceneElementsIncludingDeleted();
            const next = keepEmbedsLow(all);
            if (next === all) return;
            // If the editor ever put the old order back, do not fight over it.
            const signature = next.map((element) => element.id).join('|');
            if (signature === fix.tried) return;
            fix.tried = signature;
            instance.updateScene({ elements: next, captureUpdate: CaptureUpdateAction.NEVER });
        }, 0);
    }, []);

    const handleChange = useCallback(
        (elements: readonly ExcalidrawElement[], appState: AppState) => {
            const nextTool = boardToolFromEditor(appState.activeTool.type, toolRef.current);
            if (nextTool && nextTool !== toolRef.current) {
                toolRef.current = nextTool;
                setTool(nextTool);
            }

            const selected = Object.keys(appState.selectedElementIds);
            const selectionKey = selected.join('|');
            if (selectionKey !== selectionKeyRef.current) {
                selectionKeyRef.current = selectionKey;
                setSelectionCount(selected.length);
                if (selected.length > 0) {
                    // Selecting one lecture focuses it for the keyboard; selecting
                    // anything else gives the keys back to the canvas.
                    const only = selected.length === 1 ? selected[0] : undefined;
                    const element = only ? elements.find((item) => item.id === only) : undefined;
                    setFocusedId(element && readEmbedData(element) ? element.id : null);
                }
            }

            const version = getSceneVersion(elements);
            if (version !== lastVersionRef.current) {
                const first = lastVersionRef.current === null;
                lastVersionRef.current = version;
                if (!first) saver.markDirty();
                if (keepEmbedsLow(elements) === elements) stackFix.current.tried = '';
                else fixStack();

                const list: StripEmbed[] = [];
                let live = 0;
                let locked = false;
                for (const element of elements) {
                    if (element.isDeleted) continue;
                    live += 1;
                    if (element.locked) locked = true;
                    if (element.type !== 'embeddable') continue;
                    const data = readEmbedData(element);
                    if (data) {
                        list.push({
                            canAddToLecture: !!data.chapter_id && !!data.slide_id,
                            sourceBatchId: data.package_session_id,
                            id: element.id,
                            kind: data.kind,
                            type: itemTypeOf(data),
                            title: data.title,
                        });
                    }
                }
                setIsEmpty(live === 0);
                setHasLocked(locked);
                const key = list
                    .map(
                        (item) =>
                            `${item.id}:${item.kind}:${item.type}:${item.title}:${item.canAddToLecture}:${item.sourceBatchId ?? ''}`
                    )
                    .join('|');
                if (key !== embedKeyRef.current) {
                    embedKeyRef.current = key;
                    setEmbeds(list);
                    if (focusedRef.current && !list.some((e) => e.id === focusedRef.current)) {
                        setFocusedId(null);
                    }
                }
            }
            stripsRef.current?.layout();
        },
        [saver, fixStack]
    );

    // The sheet's rules (grid / lines / dots) follow pan and zoom. Written
    // straight to the node, so moving the board never re-renders it.
    const applySheet = useCallback(
        (at?: BoardView) => {
            const node = surfaceRef.current;
            if (!node) return;
            const state = apiRef.current?.getAppState();
            const view = at ??
                (state
                    ? { scrollX: state.scrollX, scrollY: state.scrollY, zoom: state.zoom.value }
                    : parsed.view) ?? { scrollX: 0, scrollY: 0, zoom: 1 };
            const style = sheetStyle({
                background: parsed.background || BOARD_BACKGROUND,
                theme: themeRef.current,
                pattern: patternRef.current,
                view,
            });
            node.style.backgroundImage = style.backgroundImage ?? '';
            node.style.backgroundSize = style.backgroundSize ?? '';
            node.style.backgroundPosition = style.backgroundPosition ?? '';
        },
        [parsed.background, parsed.view]
    );
    useEffect(() => {
        applySheet();
    }, [applySheet, theme, pattern, api]);

    const handleScroll = useCallback(
        (x: number, y: number, zoom: AppState['zoom']) => {
            const percent = Math.round(zoom.value * 100);
            setZoomPercent((old) => (old === percent ? old : percent));
            applySheet({ scrollX: x, scrollY: y, zoom: zoom.value });
            stripsRef.current?.layout();
        },
        [applySheet]
    );

    const readGeometry = useCallback((): StripGeometry | null => {
        const instance = apiRef.current;
        if (!instance) return null;
        const state = instance.getAppState();
        const boxes: Record<string, EmbedBox> = {};
        for (const element of instance.getSceneElements()) {
            if (element.type !== 'embeddable') continue;
            boxes[element.id] = {
                x: element.x,
                y: element.y,
                width: element.width,
                height: element.height,
                angle: element.angle,
            };
        }
        return {
            view: { scrollX: state.scrollX, scrollY: state.scrollY, zoom: state.zoom.value },
            viewport: { width: state.width, height: state.height },
            boxes,
        };
    }, []);

    const renderEmbeddable = useCallback(
        (element: NonDeleted<ExcalidrawEmbeddableElement>) => {
            const stored = readEmbedData(element);
            if (!stored) {
                // One of ours that cannot be read here (a newer kind, or damaged):
                // a titled card, never an iframe of its link. The element is kept as it is.
                return <UnknownEmbed title={readEmbedTitle(element)} />;
            }
            // After an undo the player comes back where it was, not where it was saved.
            const live = runtime.getLive(element.id);
            const data: BoardEmbedData = live && live.kind === stored.kind ? live : stored;
            return <BoardEmbed id={element.id} data={data} />;
        },
        [runtime]
    );

    // ------------------------------------------------- embed positions ---

    // A lecture stepped / paused: write where it is into its element, so it is
    // saved with the scene. Not an undo step; waits while a pointer is down.
    useEffect(() => {
        const timers = persistTimers.current;
        const write = (id: string) => {
            delete timers[id];
            const instance = apiRef.current;
            if (!instance) return;
            if (pointerDownRef.current) {
                timers[id] = window.setTimeout(() => write(id), PERSIST_DELAY_MS);
                return;
            }
            const live = runtime.getLive(id);
            if (!live) return;
            let changed = false;
            const next = instance.getSceneElementsIncludingDeleted().map((element) => {
                if (element.id !== id || element.isDeleted) return element;
                const stored = readEmbedData(element);
                if (!stored || stored.kind !== live.kind || sameEmbedState(stored, live)) {
                    return element;
                }
                changed = true;
                return newElementWith(element, {
                    customData: customDataWithEmbed(element.customData, {
                        ...stored,
                        state: live.state,
                    } as BoardEmbedData),
                });
            });
            if (changed) {
                instance.updateScene({
                    elements: next,
                    captureUpdate: CaptureUpdateAction.NEVER,
                });
            }
        };
        const off = runtime.onPersist((id) => {
            if (timers[id]) window.clearTimeout(timers[id]);
            timers[id] = window.setTimeout(() => write(id), PERSIST_DELAY_MS);
        });
        return () => {
            off();
            Object.keys(timers).forEach((id) => window.clearTimeout(timers[id]));
        };
    }, [runtime]);

    useEffect(() => {
        const up = () => {
            pointerDownRef.current = false;
        };
        window.addEventListener('pointerup', up, true);
        window.addEventListener('pointercancel', up, true);
        return () => {
            window.removeEventListener('pointerup', up, true);
            window.removeEventListener('pointercancel', up, true);
        };
    }, []);

    // ------------------------------------------------------------ saving ---

    const flushNow = useCallback(() => {
        // A playing video moved on without a scene change: save where it is.
        if (runtime.hasVolatile()) {
            runtime.clearVolatile();
            saver.markDirty();
        }
        return saver.flush();
    }, [runtime, saver]);

    useEffect(() => {
        const onHidden = () => {
            if (document.visibilityState === 'hidden') void flushNow();
        };
        const onPageHide = () => void flushNow();
        const onBeforeUnload = (event: BeforeUnloadEvent) => {
            if (saver.hasUnsaved()) event.preventDefault();
        };
        document.addEventListener('visibilitychange', onHidden);
        window.addEventListener('pagehide', onPageHide);
        window.addEventListener('beforeunload', onBeforeUnload);
        return () => {
            document.removeEventListener('visibilitychange', onHidden);
            window.removeEventListener('pagehide', onPageHide);
            window.removeEventListener('beforeunload', onBeforeUnload);
            // Leaving the screen: one last save, then stop the timers.
            void flushNow().then(() => saver.dispose());
        };
    }, [flushNow, saver]);

    /** Save first, then leave; ask before leaving with unsaved work. */
    const leave = useCallback(
        (action: () => void) => {
            void flushNow().then((ok) => {
                if (ok || !saver.hasUnsaved()) action();
                else setPendingLeave(() => action);
            });
        },
        [flushNow, saver]
    );

    // Deleting the board that is open: nothing may be saved into it any more —
    // not by the timer, not by the last save on the way out. If the delete does
    // not happen, saving carries on (with whatever changed meanwhile).
    const deleteBoard = async (id: string) => {
        if (id !== boardId) {
            await onDeleteBoard(id);
            return;
        }
        await saver.pause();
        const gone = await onDeleteBoard(id).catch(() => false);
        if (!gone) saver.resume();
    };

    const keepCopy = async () => {
        setCopyBusy(true);
        try {
            await onKeepCopy(buildScene());
        } catch (error) {
            toast.error(t('conflict.copyFailed'));
        } finally {
            setCopyBusy(false);
        }
    };

    // ------------------------------------------------------------- tools ---

    // The style of the next stroke. On a dark board the highlighter is drawn
    // in the colours that read well through the dark filter (see board-dark.ts).
    const strokeStyle = (forTool: BoardTool, colour: InkColourKey, width: StrokeWidthKey) => {
        const style = strokeStyleFor(forTool, colour, width);
        if (forTool !== 'highlighter' || themeRef.current !== 'dark') return style;
        return {
            ...style,
            currentItemStrokeColor: highlighterFor(style.currentItemStrokeColor, 'dark'),
            currentItemOpacity: HIGHLIGHTER_OPACITY.dark,
        };
    };

    const changeTool = (next: BoardTool) => {
        toolRef.current = next;
        setTool(next);
        if (!api) return;
        api.updateScene({ appState: strokeStyle(next, ink, strokeWidth) });
        api.setActiveTool({ type: editorToolFor(next) });
    };

    const changeInk = (next: InkColourKey) => {
        setInk(next);
        if (api) {
            api.updateScene({ appState: strokeStyle(toolRef.current, next, strokeWidth) });
        }
    };

    const changeStrokeWidth = (next: StrokeWidthKey) => {
        setStrokeWidth(next);
        if (api) api.updateScene({ appState: strokeStyle(toolRef.current, ink, next) });
    };

    // The board's look is part of the scene: changing it is a change to save.
    const changeTheme = (next: BoardTheme) => {
        if (next === themeRef.current) return;
        themeRef.current = next;
        setTheme(next);
        saver.markDirty();
        if (!api) return;
        // Notes and highlighter already on the board are redrawn for the new
        // look, and the next stroke follows it. Not an undo step.
        const all = api.getSceneElementsIncludingDeleted();
        const patches = themeColourPatches(all, next);
        api.updateScene({
            ...(Object.keys(patches).length > 0
                ? {
                      elements: all.map((element) => {
                          const patch = patches[element.id];
                          return patch ? newElementWith(element, patch) : element;
                      }),
                  }
                : {}),
            appState: strokeStyle(toolRef.current, ink, strokeWidth),
            captureUpdate: CaptureUpdateAction.NEVER,
        });
    };
    const changePattern = (next: BoardPattern) => {
        if (next === patternRef.current) return;
        patternRef.current = next;
        setPattern(next);
        saver.markDirty();
    };

    const zoomTo = (value: number) => {
        if (!api) return;
        const state = api.getAppState();
        api.updateScene({
            appState: getStateForZoom(
                {
                    viewportX: state.width / 2 + state.offsetLeft,
                    viewportY: state.height / 2 + state.offsetTop,
                    nextZoom: getNormalizedZoom(value),
                },
                state
            ),
        });
    };

    const fitToContent = () => {
        if (!api || api.getSceneElements().length === 0) return;
        api.scrollToContent(undefined, {
            fitToViewport: true,
            viewportZoomFactor: 0.85,
            animate: true,
        });
    };

    const deleteElements = useCallback((ids: readonly string[]) => {
        const instance = apiRef.current;
        if (!instance || ids.length === 0) return;
        const gone: Record<string, true> = {};
        ids.forEach((id) => (gone[id] = true));
        const elements = instance.getSceneElementsIncludingDeleted();
        // Text written inside a deleted shape goes with it.
        elements.forEach((element) => {
            if (element.type === 'text' && element.containerId && gone[element.containerId]) {
                gone[element.id] = true;
            }
        });
        instance.updateScene({
            elements: elements.map((element) =>
                gone[element.id] && !element.isDeleted
                    ? newElementWith(element, { isDeleted: true })
                    : element
            ),
            appState: { selectedElementIds: {} },
            captureUpdate: CaptureUpdateAction.IMMEDIATELY,
        });
    }, []);

    const deleteSelection = () => {
        if (!api) return;
        deleteElements(Object.keys(api.getAppState().selectedElementIds));
    };

    const removeEmbed = useCallback(
        (id: string) => {
            deleteElements([id]);
            setFocusedId((current) => (current === id ? null : current));
            toast(tRef.current('strip.removed'), {
                action: {
                    label: tRef.current('tools.undo'),
                    onClick: () => apiRef.current?.undo(),
                },
            });
        },
        [deleteElements]
    );

    // "Teach this": save the board first, then hand over to Teach mode.
    const teachEmbed = (id: string) => {
        const instance = apiRef.current;
        const element = instance?.getSceneElements().find((item) => item.id === id);
        const data = runtime.getLive(id) ?? (element ? readEmbedData(element) : null);
        if (data && embedCanTeach(data.kind)) leave(() => onTeachLecture(data));
    };

    // A card's "Open": the slide's own viewer, in a new tab (the board stays open).
    const openEmbed = (id: string) => {
        const element = apiRef.current?.getSceneElements().find((item) => item.id === id);
        const data = element ? readEmbedData(element) : null;
        if (data) onOpenSlideInTab(data);
    };

    // "Add to a lecture…": the slide behind a placed item (or a drawer item) is
    // copied into a lecture of the board's batch. The board is not changed.
    const addToLecture = (input: {
        slideId: string;
        chapterId: string | null;
        title: string;
        packageSessionId: string | undefined;
    }) => {
        if (!canReachSource(input.packageSessionId)) {
            toast.error(tRef.current('add.sourceNoAccess'));
            return;
        }
        const from = sourceBatchOf(input.packageSessionId);
        if (!input.chapterId || !from) {
            toast.error(tRef.current('add.sourceNotFound'));
            return;
        }
        setAddSource({
            slideId: input.slideId,
            chapterId: input.chapterId,
            title: input.title,
            from,
        });
    };
    const addEmbedToLecture = (id: string) => {
        const element = apiRef.current?.getSceneElements().find((item) => item.id === id);
        const data = element ? readEmbedData(element) : null;
        if (!data) return;
        addToLecture({
            slideId: data.slide_id,
            chapterId: data.chapter_id,
            title: data.title,
            packageSessionId: data.package_session_id,
        });
    };

    // ------------------------------------------------- save to lecture ---

    // The board (or the selection) as a stock whiteboard file: every placed
    // lecture is replaced by a picture of what it shows now. Reads the scene;
    // never changes it.
    const stockScene = useCallback(
        async (what: ExportScope, look: BoardTheme) => {
            const instance = apiRef.current;
            if (!instance) throw new Error('board not ready');
            const selected =
                what === 'selection' ? Object.keys(instance.getAppState().selectedElementIds) : [];
            // Notes and highlighter in the colours of the look the result is for.
            const chosen = selectExportElements(
                recolourForTheme(instance.getSceneElements(), look),
                selected
            );
            const images: Record<string, ExportImage> = {};
            let placeholders = 0;
            for (const id of exportEmbedIds(chosen)) {
                const element = chosen.find((item) => item.id === id);
                const stored = element ? readEmbedData(element) : null;
                if (!element) continue;
                if (!stored) {
                    // A kind this build does not know: a titled card.
                    images[id] = placeholderImage(
                        { width: element.width, height: element.height },
                        tRef.current('embed.unknown'),
                        readEmbedTitle(element)
                    );
                    placeholders += 1;
                    continue;
                }
                const live = runtime.getLive(id);
                const data = live && live.kind === stored.kind ? live : stored;
                const shot = await captureEmbed(
                    id,
                    data,
                    { width: element.width, height: element.height },
                    tRef.current(`type.${itemTypeOf(data)}`)
                );
                images[id] = shot.image;
                if (shot.placeholder) placeholders += 1;
            }
            const now = Date.now();
            const scene = toStockScene({
                elements: chosen,
                files: instance.getFiles() as unknown as Record<string, unknown>,
                images,
                now,
            });
            return { scene, placeholders, now };
        },
        [runtime]
    );

    const prepareExport = useCallback(
        async (what: ExportScope): Promise<PreparedExport> => {
            // A slide in a lecture is a light whiteboard.
            const { scene, placeholders, now } = await stockScene(what, 'light');
            const file = presentationFile(scene, parsed.background || BOARD_BACKGROUND, now);
            return { file, bytes: utf8Bytes(JSON.stringify(file)), placeholders };
        },
        [stockScene, parsed.background]
    );

    // ---------------------------------------------------- classroom tools ---

    /** The middle of what is on screen (above the toolbar), in scene units. */
    const viewCentre = () => {
        const state = apiRef.current?.getAppState();
        if (!state) return { x: 0, y: 0, zoom: 1 };
        const zoom = state.zoom.value;
        return {
            x: state.width / 2 / zoom - state.scrollX,
            y: (state.height - TOOLBAR_INSET) / 2 / zoom - state.scrollY,
            zoom,
        };
    };

    const selectOnly = (ids: readonly string[]) => {
        const selected: Record<string, true> = {};
        ids.forEach((id) => (selected[id] = true));
        return { selectedElementIds: selected, selectedGroupIds: {} };
    };

    const switchToSelect = () => {
        toolRef.current = 'select';
        setTool('select');
        apiRef.current?.setActiveTool({ type: 'selection' });
    };

    // A picture from the file picker or the camera, as a native image element.
    const insertPicture = async (file: File | null | undefined) => {
        const instance = apiRef.current;
        if (!instance || !file) return;
        try {
            const picture = await readPicture(file);
            const fileId = crypto.randomUUID() as FileId;
            instance.addFiles([
                {
                    id: fileId,
                    dataURL: picture.dataURL as BinaryFileData['dataURL'],
                    mimeType: picture.mimeType,
                    created: Date.now(),
                },
            ]);
            const state = instance.getAppState();
            const centre = viewCentre();
            const rect = pictureRect(
                picture,
                { width: state.width, height: state.height - TOOLBAR_INSET },
                centre,
                centre.zoom
            );
            const element = newImageElement({
                type: 'image',
                ...rect,
                fileId,
                status: 'saved',
                strokeColor: 'transparent',
                backgroundColor: 'transparent',
                roughness: 0,
            });
            const elements = instance.getSceneElementsIncludingDeleted();
            instance.updateScene({
                elements: elements.concat(element as unknown as (typeof elements)[number]),
                appState: selectOnly([element.id]),
                captureUpdate: CaptureUpdateAction.IMMEDIATELY,
            });
            switchToSelect();
        } catch (error) {
            toast.error(tRef.current('more.pictureFailed'));
        }
    };

    // Paste a copied picture (a screenshot, a photo). The editor's own image
    // tool is off on a board, so a pasted picture is taken here — before the
    // editor sees the paste — and goes in like one from the picker.
    const insertPictureRef = useRef(insertPicture);
    insertPictureRef.current = insertPicture;
    useEffect(() => {
        const onPaste = (event: ClipboardEvent) => {
            if (isWritable(event.target)) return;
            if (
                document.querySelector(
                    '[role="dialog"][data-state="open"], [role="alertdialog"][data-state="open"]'
                )
            ) {
                return;
            }
            const files = event.clipboardData?.files;
            let picture: File | null = null;
            for (let i = 0; files && i < files.length; i += 1) {
                const file = files[i];
                if (file && file.type.indexOf('image/') === 0) {
                    picture = file;
                    break;
                }
            }
            if (!picture) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            void insertPictureRef.current(picture);
        };
        window.addEventListener('paste', onPaste, true);
        return () => window.removeEventListener('paste', onPaste, true);
    }, []);

    // A coloured note with words on it: a shape with its own text, so it is
    // moved, resized and edited (double tap) like anything else on the board.
    const addNote = (colour: NoteColourKey) => {
        const instance = apiRef.current;
        const paper = NOTE_COLOURS.find((item) => item.key === colour) ?? NOTE_COLOURS[0];
        if (!instance || !paper) return;
        const centre = viewCentre();
        const made = convertToExcalidrawElements([
            {
                type: 'rectangle',
                ...noteRect(centre, centre.zoom),
                // On a dark board: the colours that read well there (see board-dark.ts).
                backgroundColor: noteFillFor(paper.fill, themeRef.current),
                strokeColor: noteEdgeFor(paper.edge, themeRef.current),
                fillStyle: 'solid',
                strokeWidth: 1,
                roughness: 0,
                label: {
                    text: tRef.current('more.noteText'),
                    fontSize: NOTE_FONT_SIZE,
                    strokeColor: noteTextFor(NOTE_TEXT_COLOUR, themeRef.current),
                },
            },
        ]);
        const elements = instance.getSceneElementsIncludingDeleted();
        const shape = made.find((element) => element.type === 'rectangle');
        instance.updateScene({
            elements: elements.concat(made),
            appState: selectOnly(shape ? [shape.id] : []),
            captureUpdate: CaptureUpdateAction.IMMEDIATELY,
        });
        switchToSelect();
        setMoreOpen(false);
    };

    /** The selection as the editor means it: with group members and text inside shapes. */
    const selectedElements = () => {
        const instance = apiRef.current;
        if (!instance) return [];
        const ids = Object.keys(instance.getAppState().selectedElementIds);
        return ids.length ? selectExportElements(instance.getSceneElements(), ids) : [];
    };

    const duplicateSelection = () => {
        const instance = apiRef.current;
        const chosen = selectedElements();
        if (!instance || chosen.length === 0) return;
        const zoom = instance.getAppState().zoom.value;
        type Loose = Parameters<typeof duplicateElements>[0][number];
        const copy = duplicateElements(
            chosen as unknown as Loose[],
            DUPLICATE_OFFSET / zoom,
            () => crypto.randomUUID(),
            Date.now()
        );
        let elements = instance.getSceneElementsIncludingDeleted().slice();
        type Scene = (typeof elements)[number];
        (copy.elements as unknown as Scene[]).forEach((element) => {
            // Lectures stay under the ink in the stack, like the ones placed from the drawer.
            if (element.type === 'embeddable') elements = insertEmbedElement(elements, element);
            else elements.push(element);
        });
        instance.updateScene({
            elements,
            appState: selectOnly(copy.ids),
            captureUpdate: CaptureUpdateAction.IMMEDIATELY,
        });
    };

    const setLocked = (ids: readonly string[] | null, locked: boolean) => {
        const instance = apiRef.current;
        if (!instance) return;
        const chosen: Record<string, true> = {};
        (ids || []).forEach((id) => (chosen[id] = true));
        let changed = false;
        const elements = instance.getSceneElementsIncludingDeleted().map((element) => {
            if (element.isDeleted || element.locked === locked) return element;
            if (ids && !chosen[element.id]) return element;
            changed = true;
            return newElementWith(element, { locked });
        });
        if (!changed) return;
        instance.updateScene({
            elements,
            // A locked thing cannot stay selected.
            ...(locked ? { appState: selectOnly([]) } : {}),
            captureUpdate: CaptureUpdateAction.IMMEDIATELY,
        });
    };

    const restackSelection = (where: 'front' | 'back') => {
        const instance = apiRef.current;
        const ids = selectedElements().map((element) => element.id);
        if (!instance || ids.length === 0) return;
        const elements = instance.getSceneElementsIncludingDeleted();
        const next = restack(elements, ids, where);
        if (next === elements) return;
        instance.updateScene({
            elements: next,
            captureUpdate: CaptureUpdateAction.IMMEDIATELY,
        });
    };

    // A clean sheet: the first empty area to the right of everything. Only the
    // view moves — nothing is added, so the board is not marked as changed.
    const goToBlankSpace = () => {
        const instance = apiRef.current;
        if (!instance) return;
        const zoom = instance.getAppState().zoom.value;
        const target = blankSpaceScroll(instance.getSceneElements(), zoom);
        if (!target) return;
        instance.updateScene({
            appState: {
                scrollX: target.scrollX + BLANK_SPACE_INSET / zoom,
                scrollY: target.scrollY + BLANK_SPACE_INSET / zoom,
            },
        });
    };

    const goToSection = (id: string) => {
        const instance = apiRef.current;
        const frame = instance?.getSceneElements().find((element) => element.id === id);
        if (!instance || !frame) return;
        instance.scrollToContent(frame, {
            fitToViewport: true,
            viewportZoomFactor: 0.9,
            animate: true,
        });
        setMoreOpen(false);
    };

    // The sections (frames) are read when the menu opens.
    const openMore = (open: boolean) => {
        if (open) {
            const frames = (apiRef.current?.getSceneElements() ?? []).filter(
                (element) => element.type === 'frame'
            );
            setSections(
                frames.map((frame) => ({
                    id: frame.id,
                    name: (('name' in frame ? frame.name : '') || '').trim(),
                }))
            );
        }
        setMoreOpen(open);
    };

    // The board (or what is on screen) as a PNG download. Placed lectures are
    // pictured the same way "Save to lecture" pictures them.
    const exportPicture = async (what: 'view' | 'board') => {
        const instance = apiRef.current;
        if (!instance) return;
        try {
            const { scene } = await stockScene('board', themeRef.current);
            if (scene.elements.length === 0) {
                toast(tRef.current('more.exportEmpty'));
                return;
            }
            const state = instance.getAppState();
            const zoom = state.zoom.value;
            const frame =
                what === 'view'
                    ? newFrameElement({
                          x: -state.scrollX,
                          y: -state.scrollY,
                          width: state.width / zoom,
                          height: state.height / zoom,
                      })
                    : null;
            const blob = await exportToBlob({
                elements: scene.elements as unknown as NonDeleted<ExcalidrawElement>[],
                files: scene.files as unknown as BinaryFiles,
                appState: {
                    exportBackground: true,
                    viewBackgroundColor: parsed.background || BOARD_BACKGROUND,
                    exportWithDarkMode: themeRef.current === 'dark',
                },
                exportingFrame: frame,
                exportPadding: what === 'board' ? 32 : 0,
                mimeType: 'image/png',
                // Sharp, but never an enormous file.
                getDimensions: (width: number, height: number) => {
                    const scale = Math.min(2, PICTURE_EXPORT_MAX_SIDE / Math.max(1, width, height));
                    return { width: width * scale, height: height * scale, scale };
                },
            });
            const name = (board.name || 'board').replace(/[\\/:*?"<>|]+/g, ' ').trim() || 'board';
            // Loaded only now: the download helper (and the native share sheet
            // behind it) is not needed to open a board.
            const { saveBlob } = await import('@/lib/save-blob');
            await saveBlob(blob, `${name}.png`);
        } catch (error) {
            toast.error(tRef.current('more.exportFailed'));
        }
    };

    const onMoreAction = (action: MoreAction) => {
        setMoreOpen(false);
        switch (action) {
            case 'picture':
                pictureInput.current?.click();
                break;
            case 'camera':
                cameraInput.current?.click();
                break;
            case 'section':
                changeTool('frame');
                break;
            case 'blank':
                goToBlankSpace();
                break;
            case 'timer':
                setTimerOpen((on) => !on);
                break;
            case 'picker':
                setPickerOpen((on) => !on);
                break;
            case 'curtain':
                setCurtainOn((on) => !on);
                break;
            case 'duplicate':
                duplicateSelection();
                break;
            case 'lock':
                setLocked(
                    selectedElements().map((element) => element.id),
                    true
                );
                break;
            case 'unlockAll':
                setLocked(null, false);
                break;
            case 'front':
                restackSelection('front');
                break;
            case 'back':
                restackSelection('back');
                break;
            case 'saveSelection':
                // The dialog opens on "only what is selected" when there is a selection.
                setSaveToOpen(true);
                break;
            case 'exportView':
                void exportPicture('view');
                break;
            case 'exportBoard':
                void exportPicture('board');
                break;
            default:
                break;
        }
    };

    // ----------------------------------------------------------- content ---

    // "Add as drawing": a whiteboard slide's elements become the board's own,
    // grouped and centred in what is on screen. One undo step.
    const addDrawing = useCallback(async (fileId: string) => {
        const instance = apiRef.current;
        if (!instance) return;
        let drawing = null;
        try {
            const url = await getPublicUrl(fileId);
            if (!url) throw new Error('no url');
            const response = await fetch(url);
            if (!response.ok) throw new Error('not found');
            drawing = readDrawingFile(await response.json());
        } catch (error) {
            drawing = null;
        }
        if (!drawing) {
            toast.error(tRef.current('drawer.drawingFailed'));
            return;
        }
        if (drawing.elements.length === 0) {
            toast(tRef.current('drawer.drawingEmpty'));
            return;
        }
        const state = instance.getAppState();
        const zoom = state.zoom.value;
        const imported = importDrawing(
            drawing,
            {
                x: state.width / 2 / zoom - state.scrollX,
                y: (state.height - TOOLBAR_INSET) / 2 / zoom - state.scrollY,
            },
            () => crypto.randomUUID(),
            Date.now()
        );
        const files = Object.values(imported.files) as BinaryFileData[];
        if (files.length) instance.addFiles(files);
        const selected: Record<string, true> = {};
        imported.ids.forEach((id) => (selected[id] = true));
        const elements = instance.getSceneElementsIncludingDeleted();
        instance.updateScene({
            elements: elements.concat(imported.elements as unknown as typeof elements),
            appState: {
                selectedElementIds: selected,
                selectedGroupIds: { [imported.groupId]: true },
            },
            captureUpdate: CaptureUpdateAction.IMMEDIATELY,
        });
        // Selected and ready to be moved.
        toolRef.current = 'select';
        setTool('select');
        instance.setActiveTool({ type: 'selection' });
        setDrawerOpen(false);
    }, []);

    const placeItem = useCallback(
        async (item: BoardLibraryItem) => {
            const instance = apiRef.current;
            if (!instance) return;
            if (!item.data) {
                if (item.drawingFileId) await addDrawing(item.drawingFileId);
                return;
            }
            const aspect = await embedAspect(item.data);
            const state = instance.getAppState();
            const elements = instance.getSceneElementsIncludingDeleted();
            const rect = placeEmbed({
                viewport: { width: state.width, height: state.height },
                scrollX: state.scrollX,
                scrollY: state.scrollY,
                zoom: state.zoom.value,
                aspect,
                occupied: occupiedRects(elements),
            });
            const element = createEmbedElement(rect, item.data);
            // Same placement code as Teach's "Open on board" (embed-element.ts).
            const next = insertEmbedElement(
                elements,
                element as unknown as (typeof elements)[number]
            );
            instance.updateScene({
                elements: next,
                captureUpdate: CaptureUpdateAction.IMMEDIATELY,
            });
            // Placed beside another lecture, it may be off screen: bring it into view.
            const left = (rect.x + state.scrollX) * state.zoom.value;
            const top = (rect.y + state.scrollY) * state.zoom.value;
            if (
                left < 0 ||
                top < 0 ||
                left + rect.width * state.zoom.value > state.width ||
                top + rect.height * state.zoom.value > state.height - TOOLBAR_INSET
            ) {
                const placed = instance.getSceneElements().find((item) => item.id === element.id);
                if (placed)
                    instance.scrollToContent(placed, { animate: true, fitToContent: false });
            }
            setFocusedId(element.id);
            setDrawerOpen(false);
            // eslint-disable-next-line react-hooks/exhaustive-deps
        },
        [addDrawing]
    );

    // ---------------------------------------------------------- keyboard ---

    // With a lecture focused, the arrow / page / space keys move IT. Caught in
    // the capture phase so the editor does not also nudge the selection or pan.
    useEffect(() => {
        const onKeyDown = (event: KeyboardEvent) => {
            const id = focusedRef.current;
            if (!id) return;
            if (event.ctrlKey || event.metaKey || event.altKey) return;
            if (isWritable(event.target)) return;
            // An open dialog / drawer owns the keys (the editor keeps hidden
            // role="dialog" popups of its own in the page, hence data-state).
            if (
                document.querySelector(
                    '[role="dialog"][data-state="open"], [role="alertdialog"][data-state="open"]'
                )
            ) {
                return;
            }
            if (event.key === 'Escape') {
                runtime.setInteractive(id, false);
                setFocusedId(null);
                return;
            }
            const controls = runtime.getControls(id);
            const status = runtime.getStatus(id);
            if (!controls || !status) return;
            let handled = true;
            if (event.key === 'ArrowRight' || event.key === 'PageDown') controls.step(1);
            else if (event.key === 'ArrowLeft' || event.key === 'PageUp') controls.step(-1);
            else if (event.key === ' ' || event.code === 'Space') {
                if (embedControlGroup(status.kind) === 'media') controls.togglePlay?.();
                else controls.step(event.shiftKey ? -1 : 1);
            } else handled = false;
            if (handled) {
                event.preventDefault();
                event.stopPropagation();
            }
        };
        const onKeyUp = (event: KeyboardEvent) => {
            // The editor's own key-up for Space would drop the selection.
            if (!focusedRef.current || isWritable(event.target)) return;
            if (event.key === ' ' || event.code === 'Space') event.stopPropagation();
        };
        window.addEventListener('keydown', onKeyDown, true);
        window.addEventListener('keyup', onKeyUp, true);
        return () => {
            window.removeEventListener('keydown', onKeyDown, true);
            window.removeEventListener('keyup', onKeyUp, true);
        };
    }, [runtime]);

    // -------------------------------------------------------- fullscreen ---

    useEffect(() => {
        const onChange = () => setIsFullscreen(!!document.fullscreenElement);
        document.addEventListener('fullscreenchange', onChange);
        return () => document.removeEventListener('fullscreenchange', onChange);
    }, []);
    const toggleFullscreen = () => {
        // A refused request (no user gesture, embedded frame) is harmless.
        if (document.fullscreenElement) document.exitFullscreen?.().catch(() => undefined);
        else document.documentElement.requestFullscreen?.().catch(() => undefined);
    };

    // Development only: a hook for headless checks (never in a production build).
    useEffect(() => {
        if (!import.meta.env.DEV) return undefined;
        const host = window as unknown as { __CLASS_BOARD_DEBUG__?: unknown };
        host.__CLASS_BOARD_DEBUG__ = {
            api: () => apiRef.current,
            runtime,
            saver,
            flush: flushNow,
        };
        return () => {
            delete host.__CLASS_BOARD_DEBUG__;
        };
    }, [runtime, saver, flushNow]);

    const surfaceStyle = useMemo(
        // The board colour is scene content (saved with the board), not a theme colour.
        // Its rules (grid / lines / dots) are written by applySheet().
        () => ({ backgroundColor: sheetColour(parsed.background || BOARD_BACKGROUND, theme) }),
        [parsed.background, theme]
    );
    const ready = api !== null;

    return (
        <BoardRuntimeContext.Provider value={runtime}>
            <div
                className="vboard fixed inset-0 z-50 flex flex-col bg-white"
                data-testid="class-board"
            >
                <BoardTopBar
                    batchName={batchName}
                    boardName={board.name}
                    saveStatus={saveStatus}
                    shared={shared}
                    shareBusy={shareBusy}
                    isFullscreen={isFullscreen}
                    onBack={() => leave(onBack)}
                    onOpenBoards={() => setBoardsOpen(true)}
                    onOpenContent={() => setDrawerOpen(true)}
                    onSaveToLecture={() => setSaveToOpen(true)}
                    onShareChange={onShareChange}
                    onToggleFullscreen={toggleFullscreen}
                />

                <div
                    ref={surfaceRef}
                    className="relative isolate min-h-0 flex-1 touch-none overflow-hidden"
                    style={surfaceStyle}
                    onPointerDownCapture={(event) => {
                        pointerDownRef.current = true;
                        // A tap anywhere else gives an item being used back to the ink.
                        const live = runtime.interactiveId();
                        const target = event.target as Element | null;
                        if (
                            live &&
                            !target?.closest?.('[data-board-live="true"], [data-board-strip]')
                        ) {
                            runtime.setInteractive(live, false);
                            // On the canvas that tap only ends "Use it": it
                            // must not also leave a dot of ink (or start a shape).
                            if (target?.tagName === 'CANVAS') event.stopPropagation();
                        }
                    }}
                >
                    <div className="vboard-canvas">
                        <Excalidraw
                            excalidrawAPI={handleApi}
                            initialData={initialData}
                            onChange={handleChange}
                            onScrollChange={handleScroll}
                            UIOptions={UI_OPTIONS}
                            renderEmbeddable={renderEmbeddable}
                            validateEmbeddable={validateEmbeddable}
                            zenModeEnabled
                            langCode="en"
                            theme={theme}
                            handleKeyboardGlobally
                            autoFocus
                        />
                    </div>

                    {ready && isEmpty && (
                        <div className="pointer-events-none absolute inset-0 z-10 flex flex-col items-center justify-center gap-2 p-8 text-center">
                            <p className="text-h3 text-neutral-400">{t('empty.title')}</p>
                            <p className="text-body text-neutral-400">{t('empty.body')}</p>
                        </div>
                    )}

                    <EmbedStrips
                        ref={stripsRef}
                        embeds={embeds}
                        runtime={runtime}
                        focusedId={focusedId}
                        readGeometry={readGeometry}
                        bottomInset={TOOLBAR_INSET}
                        onFocus={setFocusedId}
                        onRemove={removeEmbed}
                        onTeach={teachEmbed}
                        onOpen={openEmbed}
                        onAddToLecture={addEmbedToLecture}
                        canReachSource={canReachSource}
                    />

                    {/* Classroom widgets: over the board, never in the scene. */}
                    {curtainOn && <Curtain onClose={() => setCurtainOn(false)} />}
                    {timerOpen && <TimerWidget onClose={() => setTimerOpen(false)} />}
                    {pickerOpen && (
                        <PickerWidget
                            packageSessionId={batch?.packageSessionId ?? ''}
                            onClose={() => setPickerOpen(false)}
                        />
                    )}

                    <div className="pointer-events-none absolute inset-x-0 bottom-0 z-20 flex justify-center p-2 sm:p-3">
                        <BoardToolbar
                            tool={tool}
                            ink={ink}
                            strokeWidth={strokeWidth}
                            disabled={!ready}
                            zoomPercent={zoomPercent}
                            hasSelection={selectionCount > 0}
                            onTool={changeTool}
                            onInk={changeInk}
                            onStrokeWidth={changeStrokeWidth}
                            moreOpen={moreOpen}
                            onMoreOpenChange={openMore}
                            more={
                                <BoardMoreMenu
                                    hasSelection={selectionCount > 0}
                                    hasLocked={hasLocked}
                                    theme={theme}
                                    pattern={pattern}
                                    sections={sections}
                                    active={{
                                        timer: timerOpen,
                                        picker: pickerOpen,
                                        curtain: curtainOn,
                                    }}
                                    onAction={onMoreAction}
                                    onNote={addNote}
                                    onTheme={changeTheme}
                                    onPattern={changePattern}
                                    onSection={goToSection}
                                />
                            }
                            onUndo={() => api?.undo()}
                            onRedo={() => api?.redo()}
                            onZoomIn={() => api && zoomTo(api.getAppState().zoom.value * ZOOM_STEP)}
                            onZoomOut={() =>
                                api && zoomTo(api.getAppState().zoom.value / ZOOM_STEP)
                            }
                            onZoomReset={() => zoomTo(1)}
                            onFit={fitToContent}
                            onDeleteSelection={deleteSelection}
                        />
                    </div>
                </div>

                {/* Pickers for "Insert picture" and "Take a photo" (opened from More). */}
                <input
                    ref={pictureInput}
                    type="file"
                    accept="image/*"
                    className="hidden"
                    tabIndex={-1}
                    aria-hidden
                    data-testid="board-picture-input"
                    onChange={(event) => {
                        const file = event.target.files?.[0];
                        event.target.value = '';
                        void insertPicture(file);
                    }}
                />
                <input
                    ref={cameraInput}
                    type="file"
                    accept="image/*"
                    capture="environment"
                    className="hidden"
                    tabIndex={-1}
                    aria-hidden
                    onChange={(event) => {
                        const file = event.target.files?.[0];
                        event.target.value = '';
                        void insertPicture(file);
                    }}
                />

                <ContentDrawer
                    open={drawerOpen}
                    onOpenChange={setDrawerOpen}
                    batch={batch}
                    onPlace={placeItem}
                    onAddToLecture={(item, from) => {
                        setDrawerOpen(false);
                        addToLecture({
                            slideId: item.slideId,
                            chapterId: item.chapterId,
                            title: item.title,
                            packageSessionId: from,
                        });
                    }}
                />

                <AddToLectureDialog
                    source={addSource}
                    onClose={() => setAddSource(null)}
                    batch={batch}
                    onOpenLecture={(place) => leave(() => onOpenLecture(place))}
                />

                <SaveToLectureDialog
                    open={saveToOpen}
                    onOpenChange={setSaveToOpen}
                    batch={batch}
                    boardName={board.name}
                    selectionCount={selectionCount}
                    prepare={prepareExport}
                    onOpenLecture={(place) => {
                        setSaveToOpen(false);
                        leave(() => onOpenLecture(place));
                    }}
                />

                <BoardsDialog
                    open={boardsOpen}
                    onOpenChange={setBoardsOpen}
                    boards={boards}
                    currentId={boardId}
                    busy={boardsBusy}
                    onOpenBoard={(id) => {
                        setBoardsOpen(false);
                        if (id !== boardId) leave(() => onOpenBoard(id));
                    }}
                    onCreate={() => {
                        setBoardsOpen(false);
                        leave(onCreateBoard);
                    }}
                    onRename={onRenameBoard}
                    onDelete={deleteBoard}
                />

                {/* Someone else saved this board: never overwrite, let the teacher choose. */}
                <AlertDialog open={saveStatus === 'conflict'}>
                    <AlertDialogContent data-testid="board-conflict">
                        <AlertDialogHeader>
                            <AlertDialogTitle>{t('conflict.title')}</AlertDialogTitle>
                            <AlertDialogDescription>{t('conflict.body')}</AlertDialogDescription>
                        </AlertDialogHeader>
                        <AlertDialogFooter className="gap-2">
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="large"
                                className="h-11 sm:min-w-0"
                                disable={copyBusy}
                                onClick={onReload}
                                data-testid="board-conflict-reload"
                            >
                                {t('conflict.reload')}
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="primary"
                                scale="large"
                                className="h-11 sm:min-w-0"
                                disable={copyBusy}
                                onClick={() => void keepCopy()}
                                data-testid="board-conflict-copy"
                            >
                                {t('conflict.keepCopy')}
                            </MyButton>
                        </AlertDialogFooter>
                    </AlertDialogContent>
                </AlertDialog>

                {/* Leaving while a save has not gone through. */}
                <AlertDialog
                    open={pendingLeave !== null}
                    onOpenChange={(open) => {
                        if (!open) setPendingLeave(null);
                    }}
                >
                    <AlertDialogContent>
                        <AlertDialogHeader>
                            <AlertDialogTitle>{t('leave.title')}</AlertDialogTitle>
                            <AlertDialogDescription>{t('leave.body')}</AlertDialogDescription>
                        </AlertDialogHeader>
                        <AlertDialogFooter className="gap-2">
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="large"
                                className="h-11 sm:min-w-0"
                                onClick={() => {
                                    const action = pendingLeave;
                                    setPendingLeave(null);
                                    action?.();
                                }}
                            >
                                {t('leave.leave')}
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="primary"
                                scale="large"
                                className="h-11 sm:min-w-0"
                                onClick={() => setPendingLeave(null)}
                            >
                                {t('leave.stay')}
                            </MyButton>
                        </AlertDialogFooter>
                    </AlertDialogContent>
                </AlertDialog>
            </div>
        </BoardRuntimeContext.Provider>
    );
}

function serializeEmpty(): string {
    return serializeScene({
        elements: [],
        files: {},
        view: { scrollX: 0, scrollY: 0, zoom: 1 },
    });
}
