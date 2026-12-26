/**
 * Round avatar badge: built-in emoji on its background colour, or a server photo
 * (img_… ids, loaded lazily through `imageUrl`). Falls back to 🙂 when the id is unknown,
 * when no imageUrl is given for a photo, or when the photo fails to load.
 * Works inside or outside GameThemeRoot (needs game-theme.css, which GameThemeRoot imports).
 *
 * SYNCED FILE (see themes.ts header).
 */
import { useState } from 'react';
import type { JSX } from 'react';
import { parseAvatar } from './avatars';

const FALLBACK = '🙂';

export function GameAvatarView(props: {
    avatar?: string | null;
    size?: 'xs' | 'sm' | 'md' | 'lg' | 'xl';
    imageUrl?: (avatarId: string) => string;
    className?: string;
    title?: string;
}): JSX.Element {
    const { avatar, size = 'md', imageUrl, className, title } = props;
    const [failedId, setFailedId] = useState<string | null>(null);
    const parsed = parseAvatar(avatar);
    const a11y = title
        ? ({ role: 'img', 'aria-label': title, title } as const)
        : ({ 'aria-hidden': true } as const);

    if (parsed.kind === 'image' && imageUrl && failedId !== parsed.imageId) {
        const cls = ['gt-avatar', `gt-avatar-${size}`, 'gt-avatar-photo', className ?? ''].filter(Boolean).join(' ');
        return (
            <span className={cls} {...a11y}>
                <img
                    src={imageUrl(parsed.imageId)}
                    alt=""
                    loading="lazy"
                    decoding="async"
                    draggable={false}
                    onError={() => setFailedId(parsed.imageId)}
                />
            </span>
        );
    }

    const emoji = parsed.kind === 'emoji' ? parsed.avatar.emoji : FALLBACK;
    const bg = parsed.kind === 'emoji' && parsed.bg ? `gt-avatar-bg-${parsed.bg}` : '';
    const cls = ['gt-avatar', `gt-avatar-${size}`, bg, className ?? ''].filter(Boolean).join(' ');
    return (
        <span className={cls} {...a11y}>
            {emoji}
        </span>
    );
}
