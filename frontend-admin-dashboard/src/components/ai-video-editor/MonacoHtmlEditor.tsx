import { useCallback, useEffect, useRef, type MutableRefObject } from 'react';
import Editor, { OnMount } from '@monaco-editor/react';

// Monaco's types live in `monaco-editor` which isn't installed as a direct
// dep — it's lazy-loaded via the loader. We infer what we need from OnMount.
type MonacoEditor = Parameters<OnMount>[0];
type MonacoNs = Parameters<OnMount>[1];

/**
 * Regex matching inline base64 data URIs (image or video) long enough to be
 * worth collapsing. We require ≥200 base64 chars (~150 bytes of payload);
 * tiny inline SVG/PNG icons under that stay readable.
 */
const BASE64_RE = /data:(image|video)\/[a-zA-Z0-9.+-]+;base64,[A-Za-z0-9+/=]{200,}/g;

interface Base64Hit {
    /** 0-based absolute offset in the document text where the data: URI starts. */
    start: number;
    /** 0-based absolute offset just past the last base64 char. */
    end: number;
    /** "image" | "video" — drives whether we offer a hover thumbnail. */
    kind: 'image' | 'video';
    /** Full data URI string — used for hover preview. */
    uri: string;
    /** Byte-size estimate of the payload (base64 is ~33% larger than raw). */
    bytes: number;
}

function scanBase64(text: string): Base64Hit[] {
    const hits: Base64Hit[] = [];
    BASE64_RE.lastIndex = 0;
    let m: RegExpExecArray | null;
    while ((m = BASE64_RE.exec(text)) !== null) {
        const uri = m[0];
        const payloadLen = uri.length - uri.indexOf(',') - 1;
        hits.push({
            start: m.index,
            end: m.index + uri.length,
            kind: m[1] as 'image' | 'video',
            uri,
            bytes: Math.floor((payloadLen * 3) / 4),
        });
    }
    return hits;
}

function formatBytes(n: number): string {
    if (n < 1024) return `${n} B`;
    if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
    return `${(n / (1024 * 1024)).toFixed(2)} MB`;
}

/**
 * Finds the quoted attribute value (href="…", src="…") on `line` that holds the
 * 0-based column span [from, to), or null. Values with spaces don't count, so a
 * cursor between two attributes never matches.
 */
export function quotedValueAround(
    line: string,
    from: number,
    to: number
): { start: number; end: number } | null {
    const re = /(["'])([^"'\s<>]*)\1/g;
    let m: RegExpExecArray | null;
    while ((m = re.exec(line)) !== null) {
        const start = m.index + 1;
        const end = start + (m[2]?.length ?? 0);
        if (from >= start && to <= end) return { start, end };
    }
    return null;
}

/** What a parent can do with the editor once it is mounted. */
export interface MonacoHtmlEditorApi {
    /**
     * Puts `text` in place of the link at the cursor: the whole quoted attribute
     * value the cursor or selection sits in (click anywhere inside href="…"), else
     * the selected text. Returns false and changes nothing when there is neither.
     */
    replaceLinkAtCursor: (text: string) => boolean;
}

interface MonacoHtmlEditorProps {
    value: string;
    onChange: (next: string) => void;
    /** Triggered on ⌘/Ctrl + Enter. */
    onApply?: () => void;
    /**
     * For an editor inside a scrolling page or dialog: once the code is scrolled
     * to its top or bottom, the mouse wheel scrolls the page instead of stopping.
     */
    scrollPageAtEnds?: boolean;
    /** Filled with the editor's API on mount, cleared on unmount. */
    apiRef?: MutableRefObject<MonacoHtmlEditorApi | null>;
}

/**
 * Monaco-based HTML editor with a base64-image UX tuned for the video-shot
 * editor: every inline `data:image/…;base64,…` URI is auto-folded to a single
 * marker line and reveals an image thumbnail on hover. The underlying text is
 * never modified — folding is a pure display transform.
 */
export function MonacoHtmlEditor({
    value,
    onChange,
    onApply,
    scrollPageAtEnds = false,
    apiRef,
}: MonacoHtmlEditorProps) {
    const editorRef = useRef<MonacoEditor | null>(null);
    const monacoRef = useRef<MonacoNs | null>(null);
    // Hits are recomputed on every content change; refolding happens after.
    const hitsRef = useRef<Base64Hit[]>([]);
    // The text this editor last reported through onChange. When `value` comes
    // back equal to it, the change was typed here and must not refold.
    const lastEmittedRef = useRef<string | null>(null);
    const onApplyRef = useRef(onApply);
    onApplyRef.current = onApply;

    const foldAllBase64 = useCallback((only?: Base64Hit[]) => {
        const ed = editorRef.current;
        const model = ed?.getModel();
        const hits = only ?? hitsRef.current;
        if (!ed || !model || hits.length === 0) return;
        const lines = [...new Set(hits.map((h) => model.getPositionAt(h.start).lineNumber - 1))];
        // levels + direction fold the innermost region at each line and leave it
        // folded if it already is. Without them Monaco folds "the first uncollapsed
        // parent" instead, so each refold closed one more level of the document.
        ed.trigger('base64-collapser', 'editor.fold', {
            levels: 1,
            direction: 'up',
            selectionLines: lines,
        });
    }, []);

    const handleMount: OnMount = useCallback(
        (ed, monaco) => {
            editorRef.current = ed;
            monacoRef.current = monaco;

            if (apiRef) {
                apiRef.current = {
                    replaceLinkAtCursor: (text) => {
                        const model = ed.getModel();
                        const sel = ed.getSelection();
                        if (!model || !sel) return false;
                        let range: {
                            startLineNumber: number;
                            startColumn: number;
                            endLineNumber: number;
                            endColumn: number;
                        } | null = null;
                        if (sel.startLineNumber === sel.endLineNumber) {
                            const quoted = quotedValueAround(
                                model.getLineContent(sel.startLineNumber),
                                sel.startColumn - 1,
                                sel.endColumn - 1
                            );
                            if (quoted) {
                                range = {
                                    startLineNumber: sel.startLineNumber,
                                    startColumn: quoted.start + 1,
                                    endLineNumber: sel.startLineNumber,
                                    endColumn: quoted.end + 1,
                                };
                            }
                        }
                        if (!range && !sel.isEmpty()) {
                            range = {
                                startLineNumber: sel.startLineNumber,
                                startColumn: sel.startColumn,
                                endLineNumber: sel.endLineNumber,
                                endColumn: sel.endColumn,
                            };
                        }
                        if (!range) return false;
                        ed.executeEdits('replace-link', [{ range, text, forceMoveMarkers: true }]);
                        const inserted = model.getPositionAt(
                            model.getOffsetAt({
                                lineNumber: range.startLineNumber,
                                column: range.startColumn,
                            }) + text.length
                        );
                        const insertedRange = {
                            startLineNumber: range.startLineNumber,
                            startColumn: range.startColumn,
                            endLineNumber: inserted.lineNumber,
                            endColumn: inserted.column,
                        };
                        ed.setSelection(insertedRange);
                        ed.revealRangeInCenterIfOutsideViewport(insertedRange);
                        ed.focus();
                        return true;
                    },
                };
            }

            // A paste is typed into the editor, so the value effect below skips it;
            // fold the base64 the pasted text brings with it here instead. Only the
            // pasted part: a block the admin opened elsewhere stays open.
            ed.onDidPaste((e) => {
                const model = ed.getModel();
                if (!model) return;
                hitsRef.current = scanBase64(model.getValue());
                const from = model.getOffsetAt({
                    lineNumber: e.range.startLineNumber,
                    column: e.range.startColumn,
                });
                const to = model.getOffsetAt({
                    lineNumber: e.range.endLineNumber,
                    column: e.range.endColumn,
                });
                const pasted = hitsRef.current.filter((h) => h.start >= from && h.end <= to);
                if (pasted.length > 0) setTimeout(() => foldAllBase64(pasted), 0);
            });

            // Hover: show a thumbnail for image data URIs.
            const hoverDisposable = monaco.languages.registerHoverProvider('html', {
                provideHover: (model, position) => {
                    const offset = model.getOffsetAt(position);
                    const hit = hitsRef.current.find(
                        (h) => offset >= h.start && offset <= h.end
                    );
                    if (!hit) return null;
                    const start = model.getPositionAt(hit.start);
                    const end = model.getPositionAt(hit.end);
                    const label = `**Inline ${hit.kind}** — ${formatBytes(hit.bytes)}`;
                    const contents =
                        hit.kind === 'image'
                            ? [
                                  { value: label },
                                  {
                                      // Monaco renders markdown images directly from data URIs.
                                      value: `![preview](${hit.uri}|width=320)`,
                                  },
                              ]
                            : [{ value: `${label}\n\n_Inline video — expand to view source._` }];
                    return {
                        range: {
                            startLineNumber: start.lineNumber,
                            startColumn: start.column,
                            endLineNumber: end.lineNumber,
                            endColumn: end.column,
                        },
                        contents,
                    };
                },
            });

            // Folding provider: mark each base64 hit as a collapsible region.
            const foldingDisposable = monaco.languages.registerFoldingRangeProvider('html', {
                provideFoldingRanges: (model) => {
                    const ranges: Array<{ start: number; end: number; kind: unknown }> = [];
                    for (const h of hitsRef.current) {
                        const start = model.getPositionAt(h.start);
                        const end = model.getPositionAt(h.end);
                        if (start.lineNumber === end.lineNumber) continue;
                        ranges.push({
                            start: start.lineNumber,
                            end: end.lineNumber,
                            kind: monaco.languages.FoldingRangeKind.Region,
                        });
                    }
                    // Cast at return — the inferred shape matches FoldingRange.
                    return ranges as ReturnType<
                        NonNullable<
                            Parameters<
                                MonacoNs['languages']['registerFoldingRangeProvider']
                            >[1]['provideFoldingRanges']
                        >
                    >;
                },
            });

            // ⌘/Ctrl + Enter → apply
            ed.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.Enter, () => {
                onApplyRef.current?.();
            });

            // Initial scan + fold once the model is ready.
            const model = ed.getModel();
            if (model) {
                hitsRef.current = scanBase64(model.getValue());
                // Defer: folding must run after the provider has been consulted.
                setTimeout(() => foldAllBase64(), 0);
            }

            ed.onDidDispose(() => {
                hoverDisposable.dispose();
                foldingDisposable.dispose();
                if (apiRef) apiRef.current = null;
            });
        },
        [foldAllBase64, apiRef]
    );

    // When the incoming `value` prop changes (external update: undo, remake,
    // different entry selected), rescan + refold. Edits typed here only rescan:
    // refolding on every keystroke kept closing the code being edited.
    useEffect(() => {
        hitsRef.current = scanBase64(value);
        if (value === lastEmittedRef.current) return;
        // An outside change: forget the typed text, so going back to it later
        // (switching entries) counts as outside too and folds again.
        lastEmittedRef.current = null;
        const ed = editorRef.current;
        if (!ed?.getModel()) return;
        // Let the folding provider re-run, then collapse.
        setTimeout(() => foldAllBase64(), 0);
    }, [value, foldAllBase64]);

    const handleChange = useCallback(
        (next: string | undefined) => {
            lastEmittedRef.current = next ?? '';
            onChange(next ?? '');
        },
        [onChange]
    );

    return (
        <Editor
            height="100%"
            defaultLanguage="html"
            value={value}
            onChange={handleChange}
            onMount={handleMount}
            theme="vs-dark"
            options={{
                minimap: { enabled: false },
                fontSize: 12,
                lineNumbers: 'on',
                scrollBeyondLastLine: false,
                wordWrap: 'on',
                padding: { top: 8, bottom: 8 },
                tabSize: 2,
                folding: true,
                foldingStrategy: 'auto',
                renderLineHighlight: 'line',
                automaticLayout: true,
                // Only read when the editor is created, so it can't change later.
                scrollbar: { alwaysConsumeMouseWheel: !scrollPageAtEnds },
            }}
        />
    );
}

/** Exposed for callers that want to report inline-media counts/sizes in UI. */
export function countInlineBase64(html: string): { count: number; totalBytes: number } {
    const hits = scanBase64(html);
    return {
        count: hits.length,
        totalBytes: hits.reduce((sum, h) => sum + h.bytes, 0),
    };
}
