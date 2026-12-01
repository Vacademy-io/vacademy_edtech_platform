import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import {
    CaptureUpdateAction,
    Excalidraw,
    getSceneVersion,
    newElementWith,
} from '@excalidraw/excalidraw';
import { getStateForZoom } from '@excalidraw/excalidraw/scene/zoom';
import { getNormalizedZoom } from '@excalidraw/excalidraw/scene/normalize';
import type {
    ExcalidrawElement,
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
    boardToolFromEditor,
    editorToolFor,
    strokeStyleFor,
} from '@/components/common/class-board/board-tools';
import type { BoardTool, InkColourKey } from '@/components/common/class-board/board-tools';
import { itemTypeOf } from '@/components/common/class-board/board-library';
import type { BoardLibraryItem } from '@/components/common/class-board/board-library';
import { importDrawing, readDrawingFile } from '@/components/common/class-board/board-import';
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
import { SaveToLectureDialog } from './export/save-to-lecture-dialog';
import type {
    ExportScope,
    PreparedExport,
    SavedLecturePlace,
} from './export/save-to-lecture-dialog';
import { EmbedStrips } from './embed-strips';
import type { EmbedStripsHandle, StripEmbed, StripGeometry } from './embed-strips';
import { BoardEmbed, UnknownEmbed } from './embeds/board-embed';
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
    onDeleteBoard: (id: string) => Promise<void>;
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
}: BoardWorkspaceProps) {
    const { t } = useTranslation('classBoard');
    const boardId = board.id;

    const [parsed] = useState(() => parseScene(board.scene_json));
    const [runtime] = useState(createBoardRuntime);
    const [api, setApi] = useState<ExcalidrawImperativeAPI | null>(null);
    const [tool, setTool] = useState<BoardTool>('pen');
    const [ink, setInk] = useState<InkColourKey>(DEFAULT_INK);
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
            elements: instance.getSceneElements(),
            files: instance.getFiles() as unknown as Record<string, unknown>,
            view: { scrollX: state.scrollX, scrollY: state.scrollY, zoom: state.zoom.value },
            background: parsed.background,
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
        elements: parsed.elements as unknown as ExcalidrawInitialDataState['elements'],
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

                const list: StripEmbed[] = [];
                let live = 0;
                for (const element of elements) {
                    if (element.isDeleted) continue;
                    live += 1;
                    if (element.type !== 'embeddable') continue;
                    const data = readEmbedData(element);
                    if (data) {
                        list.push({
                            id: element.id,
                            kind: data.kind,
                            type: itemTypeOf(data),
                            title: data.title,
                        });
                    }
                }
                setIsEmpty(live === 0);
                const key = list
                    .map((item) => `${item.id}:${item.kind}:${item.type}:${item.title}`)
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
        [saver]
    );

    const handleScroll = useCallback((_x: number, _y: number, zoom: AppState['zoom']) => {
        const percent = Math.round(zoom.value * 100);
        setZoomPercent((old) => (old === percent ? old : percent));
        stripsRef.current?.layout();
    }, []);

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

    const changeTool = (next: BoardTool) => {
        toolRef.current = next;
        setTool(next);
        if (!api) return;
        api.updateScene({ appState: strokeStyleFor(next, ink) });
        api.setActiveTool({ type: editorToolFor(next) });
    };

    const changeInk = (next: InkColourKey) => {
        setInk(next);
        if (api) api.updateScene({ appState: strokeStyleFor(toolRef.current, next) });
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

    // ------------------------------------------------- save to lecture ---

    // The board (or the selection) as a stock whiteboard file: every placed
    // lecture is replaced by a picture of what it shows now. Reads the scene;
    // never changes it.
    const prepareExport = useCallback(
        async (what: ExportScope): Promise<PreparedExport> => {
            const instance = apiRef.current;
            if (!instance) throw new Error('board not ready');
            const selected =
                what === 'selection' ? Object.keys(instance.getAppState().selectedElementIds) : [];
            const chosen = selectExportElements(instance.getSceneElements(), selected);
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
            const file = presentationFile(scene, parsed.background || BOARD_BACKGROUND, now);
            return { file, bytes: utf8Bytes(JSON.stringify(file)), placeholders };
        },
        [runtime, parsed.background]
    );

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
        () => ({ backgroundColor: parsed.background || BOARD_BACKGROUND }),
        [parsed.background]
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
                            theme="light"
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
                    />

                    <div className="pointer-events-none absolute inset-x-0 bottom-0 z-20 flex justify-center p-2 sm:p-3">
                        <BoardToolbar
                            tool={tool}
                            ink={ink}
                            disabled={!ready}
                            zoomPercent={zoomPercent}
                            hasSelection={selectionCount > 0}
                            onTool={changeTool}
                            onInk={changeInk}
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

                <ContentDrawer
                    open={drawerOpen}
                    onOpenChange={setDrawerOpen}
                    batch={batch}
                    onPlace={placeItem}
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
                    onDelete={onDeleteBoard}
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
