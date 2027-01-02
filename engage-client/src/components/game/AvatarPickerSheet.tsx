// src/components/game/AvatarPickerSheet.tsx
// Phone-first avatar picker: bottom sheet on phones, centred dialog on wider screens.
// Must render inside a GameThemeRoot (uses gt-* classes and --gt-* tokens).
import React, { useEffect, useId, useMemo, useRef, useState } from 'react';
import {
    GAME_AVATAR_BACKGROUNDS,
    GAME_AVATAR_CATEGORIES,
    GameAvatarView,
    getGameAvatar,
    makeAvatarId,
    parseAvatar,
    prepareAvatarImage,
    randomAvatarId,
    haptic,
} from '@/game-theme';
import { getLastBuiltInAvatar, rememberBuiltInAvatar } from '@/lib/gameShow';
import './gameShow.css';

const LOCAL_PREVIEW_ID = 'img_localpreview';

interface AvatarPickerSheetProps {
    /** Current avatar (built-in or img_ photo). */
    current: string | null;
    /** Show 'Upload photo' (session allows photo avatars and the learner has joined). */
    allowUpload: boolean;
    /** Shown instead of the upload button when photos aren't possible here. */
    uploadHint?: string;
    onClose: () => void;
    /** Save a built-in avatar. Reject with an Error whose message is shown to the learner. */
    onSaveBuiltIn: (avatarId: string) => Promise<void> | void;
    /** Upload a prepared photo (data URL). Reject with a friendly Error. */
    onUploadPhoto?: (dataUrl: string, onProgress: (percent: number) => void) => Promise<void>;
    imageUrl?: (avatarId: string) => string;
}

type Busy = { kind: 'saving' } | { kind: 'preparing' } | { kind: 'uploading'; percent: number } | null;

const splitBuiltIn = (id: string | null): { emoji: string; bg: string | null } | null => {
    const parsed = parseAvatar(id);
    return parsed.kind === 'emoji' ? { emoji: parsed.avatar.id, bg: parsed.bg } : null;
};

export const AvatarPickerSheet: React.FC<AvatarPickerSheetProps> = ({
    current,
    allowUpload,
    uploadHint,
    onClose,
    onSaveBuiltIn,
    onUploadPhoto,
    imageUrl,
}) => {
    const titleId = useId();
    const statusId = useId();
    const sheetRef = useRef<HTMLDivElement | null>(null);
    const closeRef = useRef<HTMLButtonElement | null>(null);
    const fileRef = useRef<HTMLInputElement | null>(null);
    const mountedRef = useRef(true);

    const initial = useMemo(
        () => splitBuiltIn(current) ?? splitBuiltIn(getLastBuiltInAvatar()) ?? splitBuiltIn(randomAvatarId()) ?? { emoji: 'tiger', bg: 'sky' },
        // only on open
        // eslint-disable-next-line react-hooks/exhaustive-deps
        []
    );
    const currentIsPhoto = parseAvatar(current).kind === 'image';
    const [emoji, setEmoji] = useState(initial.emoji);
    const [bg, setBg] = useState<string | null>(initial.bg);
    const [category, setCategory] = useState(
        () => GAME_AVATAR_CATEGORIES.find((c) => c.avatars.some((a) => a.id === initial.emoji))?.id ?? GAME_AVATAR_CATEGORIES[0]?.id ?? ''
    );
    // A photo stays the preview until the learner picks an emoji
    const [showPhoto, setShowPhoto] = useState(currentIsPhoto);
    const [localPhoto, setLocalPhoto] = useState<string | null>(null);
    const [busy, setBusy] = useState<Busy>(null);
    const [error, setError] = useState<string | null>(null);

    const draftId = makeAvatarId(emoji, bg);
    const draftAvatar = getGameAvatar(emoji);
    const bgLabel = GAME_AVATAR_BACKGROUNDS.find((b) => b.id === bg)?.label;
    const activeCategory = GAME_AVATAR_CATEGORIES.find((c) => c.id === category) ?? GAME_AVATAR_CATEGORIES[0];

    // Focus, Escape, a simple focus trap and no page scroll behind the sheet
    useEffect(() => {
        mountedRef.current = true;
        const opener = document.activeElement as HTMLElement | null;
        closeRef.current?.focus();
        const prevOverflow = document.body.style.overflow;
        document.body.style.overflow = 'hidden';
        return () => {
            mountedRef.current = false;
            document.body.style.overflow = prevOverflow;
            opener?.focus?.();
        };
    }, []);

    const onKeyDown = (e: React.KeyboardEvent) => {
        if (e.key === 'Escape') {
            e.stopPropagation();
            if (!busy) onClose();
            return;
        }
        if (e.key !== 'Tab' || !sheetRef.current) return;
        const focusables = Array.from(
            sheetRef.current.querySelectorAll<HTMLElement>('button:not([disabled]), input:not([disabled]):not([tabindex="-1"]), [tabindex="0"]')
        ).filter((el) => el.offsetParent !== null);
        if (focusables.length === 0) return;
        const first = focusables[0];
        const last = focusables[focusables.length - 1];
        if (e.shiftKey && document.activeElement === first) {
            e.preventDefault();
            last.focus();
        } else if (!e.shiftKey && document.activeElement === last) {
            e.preventDefault();
            first.focus();
        }
    };

    const pickEmoji = (id: string) => {
        haptic('tap');
        setEmoji(id);
        setShowPhoto(false);
        setError(null);
    };

    const pickBg = (id: string | null) => {
        haptic('tap');
        setBg(id);
        setShowPhoto(false);
        setError(null);
    };

    const surprise = () => {
        const parts = splitBuiltIn(randomAvatarId());
        if (!parts) return;
        haptic('tap');
        setEmoji(parts.emoji);
        setBg(parts.bg);
        setShowPhoto(false);
        setError(null);
        const cat = GAME_AVATAR_CATEGORIES.find((c) => c.avatars.some((a) => a.id === parts.emoji));
        if (cat) setCategory(cat.id);
    };

    const save = async () => {
        if (busy) return;
        if (showPhoto) {
            onClose(); // the photo is already saved on the server
            return;
        }
        setError(null);
        setBusy({ kind: 'saving' });
        try {
            await onSaveBuiltIn(draftId);
            rememberBuiltInAvatar(draftId);
            if (mountedRef.current) onClose();
        } catch (e) {
            if (mountedRef.current) setError(e instanceof Error && e.message ? e.message : 'Could not change your avatar. Please try again.');
        } finally {
            if (mountedRef.current) setBusy(null);
        }
    };

    const onFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
        const file = e.target.files?.[0];
        e.target.value = ''; // the same photo can be picked again after an error
        if (!file || !onUploadPhoto || busy) return;
        setError(null);
        setBusy({ kind: 'preparing' });
        try {
            const dataUrl = await prepareAvatarImage(file);
            if (!mountedRef.current) return;
            setLocalPhoto(dataUrl);
            setShowPhoto(true);
            setBusy({ kind: 'uploading', percent: 0 });
            await onUploadPhoto(dataUrl, (percent) => {
                if (mountedRef.current) setBusy({ kind: 'uploading', percent });
            });
            if (mountedRef.current) onClose();
        } catch (err) {
            if (!mountedRef.current) return;
            setLocalPhoto(null);
            setShowPhoto(currentIsPhoto);
            setError(err instanceof Error && err.message ? err.message : 'Could not use that photo. Please try another one.');
        } finally {
            if (mountedRef.current) setBusy(null);
        }
    };

    const previewAvatar = showPhoto ? (localPhoto ? LOCAL_PREVIEW_ID : current) : draftId;
    const previewUrl = (id: string) => (id === LOCAL_PREVIEW_ID && localPhoto ? localPhoto : imageUrl ? imageUrl(id) : '');
    const previewLabel = showPhoto ? 'Your photo' : `${draftAvatar?.label ?? 'Avatar'}${bgLabel ? ` on ${bgLabel}` : ''}`;

    const statusText =
        busy?.kind === 'preparing'
            ? 'Preparing your photo…'
            : busy?.kind === 'uploading'
              ? `Uploading… ${busy.percent}%`
              : busy?.kind === 'saving'
                ? 'Saving…'
                : '';

    return (
        <>
            <div className="gs-sheet-backdrop" onClick={() => !busy && onClose()} aria-hidden="true" />
            <div
                ref={sheetRef}
                className="gs-sheet"
                role="dialog"
                aria-modal="true"
                aria-labelledby={titleId}
                onKeyDown={onKeyDown}
            >
                <div className="gs-sheet-head">
                    <h2 id={titleId} className="gt-heading gs-sheet-title">
                        Choose your avatar
                    </h2>
                    <button ref={closeRef} type="button" className="gs-icon-btn" onClick={onClose} disabled={!!busy} aria-label="Close avatar picker">
                        ✕
                    </button>
                </div>

                <div className="gs-sheet-body">
                    <div className="gs-sheet-preview">
                        <GameAvatarView avatar={previewAvatar} size="xl" imageUrl={previewUrl} title={previewLabel} />
                        <div className="gs-sheet-preview-text">
                            <p className="gs-text" aria-live="polite">
                                <strong>{previewLabel}</strong>
                            </p>
                            <div className="gs-row gs-sheet-actions">
                                <button type="button" className="gt-btn" onClick={surprise} disabled={!!busy}>
                                    <span aria-hidden="true">🎲</span> Surprise me
                                </button>
                                {allowUpload && onUploadPhoto ? (
                                    <button type="button" className="gt-btn" onClick={() => fileRef.current?.click()} disabled={!!busy}>
                                        <span aria-hidden="true">📷</span> Upload photo
                                    </button>
                                ) : null}
                            </div>
                            {allowUpload && onUploadPhoto ? (
                                <input
                                    ref={fileRef}
                                    type="file"
                                    accept="image/*"
                                    className="gs-file-input"
                                    tabIndex={-1}
                                    aria-hidden="true"
                                    onChange={(e) => void onFile(e)}
                                />
                            ) : null}
                        </div>
                    </div>

                    {!allowUpload && uploadHint ? <p className="gs-small gt-muted">{uploadHint}</p> : null}

                    <div id={statusId} role="status" aria-live="polite">
                        {busy?.kind === 'uploading' || busy?.kind === 'preparing' ? (
                            <div className="gs-stack gs-stretch">
                                <p className="gs-small">{statusText}</p>
                                <div className="gs-progress" aria-hidden="true">
                                    <span style={{ transform: `scaleX(${busy.kind === 'uploading' ? busy.percent / 100 : 0.08})` }} />
                                </div>
                            </div>
                        ) : busy?.kind === 'saving' ? (
                            <p className="gs-small">{statusText}</p>
                        ) : null}
                    </div>
                    {error ? (
                        <p className="gs-note is-error" role="alert">
                            {error}
                        </p>
                    ) : null}

                    <div>
                        <p className="gs-sheet-label">Pick a character</p>
                        <div className="gs-tabs" role="tablist" aria-label="Avatar categories">
                            {GAME_AVATAR_CATEGORIES.map((c) => (
                                <button
                                    key={c.id}
                                    type="button"
                                    role="tab"
                                    aria-selected={c.id === activeCategory?.id}
                                    className={`gt-chip gs-tab${c.id === activeCategory?.id ? ' is-accent' : ''}`}
                                    onClick={() => setCategory(c.id)}
                                >
                                    {c.label}
                                </button>
                            ))}
                        </div>
                    </div>
                    <div className="gs-emoji-grid" role="group" aria-label={`${activeCategory?.label ?? ''} avatars`}>
                        {(activeCategory?.avatars ?? []).map((a) => (
                            <button
                                key={a.id}
                                type="button"
                                className="gs-emoji-btn"
                                aria-pressed={!showPhoto && a.id === emoji}
                                aria-label={a.label}
                                onClick={() => pickEmoji(a.id)}
                            >
                                <GameAvatarView avatar={makeAvatarId(a.id, bg)} size="md" />
                            </button>
                        ))}
                    </div>

                    <div>
                        <p className="gs-sheet-label">Background colour</p>
                        <div className="gs-swatches" role="group" aria-label="Background colours">
                            {GAME_AVATAR_BACKGROUNDS.map((b) => (
                                <button
                                    key={b.id}
                                    type="button"
                                    className="gs-emoji-btn"
                                    aria-pressed={!showPhoto && bg === b.id}
                                    aria-label={`${b.label} background`}
                                    onClick={() => pickBg(b.id)}
                                >
                                    <GameAvatarView avatar={makeAvatarId(emoji, b.id)} size="md" />
                                </button>
                            ))}
                        </div>
                    </div>
                </div>

                <div className="gs-sheet-foot">
                    <button type="button" className="gt-btn" onClick={onClose} disabled={!!busy}>
                        Cancel
                    </button>
                    <button type="button" className="gt-btn-primary" onClick={() => void save()} disabled={!!busy} aria-describedby={statusId}>
                        {busy?.kind === 'saving' ? 'Saving…' : showPhoto ? 'Done' : 'Use this avatar'}
                    </button>
                </div>
            </div>
        </>
    );
};
