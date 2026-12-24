/**
 * Player avatars (contract v1.1): built-in emoji avatars in categories, background colours,
 * avatar id format, nickname generator and photo preparation for custom avatars.
 *
 * Avatar id formats (what the server stores):
 *   "tiger"             built-in emoji, theme default background
 *   "tiger.sky"         built-in emoji on a background colour (class gt-avatar-bg-sky)
 *   "img_ab12cd34ef56"  photo stored by the server (render via GameAvatarView imageUrl)
 *
 * SYNCED FILE (see themes.ts header).
 */

export interface GameAvatar {
    /** ^[a-z0-9_]{1,24}$, stable forever (stored by the server). */
    id: string;
    emoji: string;
    label: string;
}

export interface GameAvatarCategory {
    id: string;
    label: string;
    avatars: GameAvatar[];
}

export interface GameAvatarBackground {
    /** ^[a-z0-9_]{1,12}$; CSS class gt-avatar-bg-<id>. */
    id: string;
    label: string;
}

export type ParsedAvatar =
    | { kind: 'emoji'; avatar: GameAvatar; bg: string | null }
    | { kind: 'image'; imageId: string }
    | { kind: 'none' };

const FALLBACK_EMOJI = '🙂';

type Row = [id: string, emoji: string, label: string];

function category(id: string, label: string, rows: Row[]): GameAvatarCategory {
    return { id, label, avatars: rows.map(([aid, emoji, alabel]) => ({ id: aid, emoji, label: alabel })) };
}

/** Never rename or remove an id: the server stores them. Append new ones at the end of a category. */
export const GAME_AVATAR_CATEGORIES: GameAvatarCategory[] = [
    category('animals', 'Animals', [
        ['tiger', '🐯', 'Tiger'],
        ['lion', '🦁', 'Lion'],
        ['elephant', '🐘', 'Elephant'],
        ['monkey', '🐵', 'Monkey'],
        ['panda', '🐼', 'Panda'],
        ['rabbit', '🐰', 'Rabbit'],
        ['fox', '🦊', 'Fox'],
        ['bear', '🐻', 'Bear'],
        ['koala', '🐨', 'Koala'],
        ['cat', '🐱', 'Cat'],
        ['dog', '🐶', 'Dog'],
        ['camel', '🐫', 'Camel'],
        ['giraffe', '🦒', 'Giraffe'],
        ['zebra', '🦓', 'Zebra'],
        ['rhino', '🦏', 'Rhino'],
        ['hedgehog', '🦔', 'Hedgehog'],
        ['sloth', '🦥', 'Sloth'],
        ['kangaroo', '🦘', 'Kangaroo'],
    ]),
    category('birds', 'Birds', [
        ['peacock', '🦚', 'Peacock'],
        ['parrot', '🦜', 'Parrot'],
        ['owl', '🦉', 'Owl'],
        ['penguin', '🐧', 'Penguin'],
        ['eagle', '🦅', 'Eagle'],
        ['flamingo', '🦩', 'Flamingo'],
        ['swan', '🦢', 'Swan'],
        ['duck', '🦆', 'Duck'],
        ['chick', '🐥', 'Chick'],
        ['rooster', '🐓', 'Rooster'],
    ]),
    category('sea', 'Sea', [
        ['dolphin', '🐬', 'Dolphin'],
        ['whale', '🐳', 'Whale'],
        ['tropical_fish', '🐠', 'Tropical fish'],
        ['blowfish', '🐡', 'Blowfish'],
        ['octopus', '🐙', 'Octopus'],
        ['crab', '🦀', 'Crab'],
        ['turtle', '🐢', 'Turtle'],
        ['shark', '🦈', 'Shark'],
        ['squid', '🦑', 'Squid'],
        ['shell', '🐚', 'Shell'],
    ]),
    category('space', 'Space', [
        ['rocket', '🚀', 'Rocket'],
        ['planet', '🪐', 'Planet'],
        ['moon', '🌕', 'Full moon'],
        ['glowing_star', '🌟', 'Glowing star'],
        ['comet', '☄️', 'Comet'],
        ['satellite', '🛰️', 'Satellite'],
        ['ufo', '🛸', 'Flying saucer'],
        ['telescope', '🔭', 'Telescope'],
        ['sun', '🌞', 'Sunny face'],
        ['earth', '🌏', 'Earth'],
    ]),
    category('sports', 'Sports', [
        ['cricket_bat', '🏏', 'Cricket bat'],
        ['football', '⚽', 'Football'],
        ['basketball', '🏀', 'Basketball'],
        ['badminton', '🏸', 'Badminton'],
        ['tennis', '🎾', 'Tennis'],
        ['volleyball', '🏐', 'Volleyball'],
        ['table_tennis', '🏓', 'Table tennis'],
        ['chess', '♟️', 'Chess'],
        ['kite', '🪁', 'Kite'],
        ['trophy', '🏆', 'Trophy'],
        ['skateboard', '🛹', 'Skateboard'],
        ['frisbee', '🥏', 'Flying disc'],
    ]),
    category('food', 'Food', [
        ['mango', '🥭', 'Mango'],
        ['banana', '🍌', 'Banana'],
        ['watermelon', '🍉', 'Watermelon'],
        ['apple', '🍎', 'Apple'],
        ['grapes', '🍇', 'Grapes'],
        ['pineapple', '🍍', 'Pineapple'],
        ['strawberry', '🍓', 'Strawberry'],
        ['coconut', '🥥', 'Coconut'],
        ['corn', '🌽', 'Corn'],
        ['popcorn', '🍿', 'Popcorn'],
        ['ice_cream', '🍦', 'Ice cream'],
        ['cupcake', '🧁', 'Cupcake'],
    ]),
    category('music_art', 'Music & art', [
        ['guitar', '🎸', 'Guitar'],
        ['drum', '🥁', 'Drum'],
        ['trumpet', '🎺', 'Trumpet'],
        ['violin', '🎻', 'Violin'],
        ['piano', '🎹', 'Piano'],
        ['headphones', '🎧', 'Headphones'],
        ['palette', '🎨', 'Paint palette'],
        ['crayon', '🖍️', 'Crayon'],
    ]),
    category('school', 'School & science', [
        ['books', '📚', 'Books'],
        ['pencil', '✏️', 'Pencil'],
        ['microscope', '🔬', 'Microscope'],
        ['bulb', '💡', 'Light bulb'],
        ['puzzle', '🧩', 'Puzzle'],
        ['magnet', '🧲', 'Magnet'],
        ['abacus', '🧮', 'Abacus'],
        ['globe', '🌐', 'Globe'],
    ]),
    category('fantasy', 'Faces & fantasy', [
        ['robot', '🤖', 'Robot'],
        ['unicorn', '🦄', 'Unicorn'],
        ['dragon', '🐲', 'Dragon'],
        ['alien', '👽', 'Alien'],
        ['cool', '😎', 'Cool face'],
        ['star_eyes', '🤩', 'Star eyes'],
        ['nerd', '🤓', 'Nerd face'],
        ['party', '🥳', 'Party face'],
        ['superhero', '🦸', 'Superhero'],
        ['rainbow', '🌈', 'Rainbow'],
    ]),
    category('garden', 'Garden & nature', [
        ['sunflower', '🌻', 'Sunflower'],
        ['cactus', '🌵', 'Cactus'],
        ['tree', '🌳', 'Tree'],
        ['palm_tree', '🌴', 'Palm tree'],
        ['mushroom', '🍄', 'Mushroom'],
        ['clover', '🍀', 'Clover'],
        ['butterfly', '🦋', 'Butterfly'],
        ['bee', '🐝', 'Bee'],
        ['ladybug', '🐞', 'Ladybug'],
        ['snail', '🐌', 'Snail'],
        ['snowflake', '❄️', 'Snowflake'],
        ['wave', '🌊', 'Wave'],
    ]),
    category('travel', 'On the move', [
        ['auto_rickshaw', '🛺', 'Auto rickshaw'],
        ['bicycle', '🚲', 'Bicycle'],
        ['scooter', '🛵', 'Scooter'],
        ['train', '🚂', 'Train'],
        ['bus', '🚌', 'Bus'],
        ['airplane', '✈️', 'Aeroplane'],
        ['sailboat', '⛵', 'Sailboat'],
        ['helicopter', '🚁', 'Helicopter'],
        ['tractor', '🚜', 'Tractor'],
        ['balloon', '🎈', 'Balloon'],
    ]),
];

export const GAME_AVATARS: GameAvatar[] = GAME_AVATAR_CATEGORIES.flatMap((c) => c.avatars);

/** Light backgrounds only, so every emoji (incl. dark ones like panda / penguin) stays readable. */
export const GAME_AVATAR_BACKGROUNDS: GameAvatarBackground[] = [
    { id: 'sky', label: 'Sky' },
    { id: 'mint', label: 'Mint' },
    { id: 'lemon', label: 'Lemon' },
    { id: 'peach', label: 'Peach' },
    { id: 'rose', label: 'Rose' },
    { id: 'lilac', label: 'Lilac' },
    { id: 'coral', label: 'Coral' },
    { id: 'aqua', label: 'Aqua' },
    { id: 'sand', label: 'Sand' },
    { id: 'cloud', label: 'Cloud' },
];

const AVATAR_BY_ID = new Map<string, GameAvatar>(GAME_AVATARS.map((a) => [a.id, a]));
const BG_IDS = new Set<string>(GAME_AVATAR_BACKGROUNDS.map((b) => b.id));

const EMOJI_ID_RE = /^[a-z0-9_]{1,24}$/;
const BG_ID_RE = /^[a-z0-9_]{1,12}$/;
/** Server photo ids: "img_" + random alphanumerics (12 today; 6..32 accepted). */
const IMAGE_ID_RE = /^img_[A-Za-z0-9]{6,32}$/;

export function getGameAvatar(emojiId?: string | null): GameAvatar | null {
    if (!emojiId) return null;
    return AVATAR_BY_ID.get(emojiId) ?? null;
}

export function isAvatarBackground(bgId?: string | null): boolean {
    return !!bgId && BG_IDS.has(bgId);
}

/** "tiger" | "tiger.sky" | "img_ab12cd34ef56" → parsed form. Unknown → { kind: 'none' }. */
export function parseAvatar(id?: string | null): ParsedAvatar {
    if (!id || typeof id !== 'string') return { kind: 'none' };
    const raw = id.trim();
    if (IMAGE_ID_RE.test(raw)) return { kind: 'image', imageId: raw };
    const dot = raw.indexOf('.');
    const emojiId = dot >= 0 ? raw.slice(0, dot) : raw;
    const bgId = dot >= 0 ? raw.slice(dot + 1) : '';
    if (!EMOJI_ID_RE.test(emojiId)) return { kind: 'none' };
    const avatar = AVATAR_BY_ID.get(emojiId);
    if (!avatar) return { kind: 'none' };
    const bg = bgId && BG_ID_RE.test(bgId) && BG_IDS.has(bgId) ? bgId : null;
    return { kind: 'emoji', avatar, bg };
}

/** makeAvatarId('tiger', 'sky') → 'tiger.sky'; unknown bg is dropped. */
export function makeAvatarId(emojiId: string, bgId?: string | null): string {
    const base = AVATAR_BY_ID.has(emojiId) ? emojiId : (GAME_AVATARS[0]?.id ?? 'tiger');
    return bgId && BG_IDS.has(bgId) ? `${base}.${bgId}` : base;
}

/** Emoji for any avatar id; photos and unknown ids → 🙂. */
export function avatarEmoji(id?: string | null): string {
    const p = parseAvatar(id);
    return p.kind === 'emoji' ? p.avatar.emoji : FALLBACK_EMOJI;
}

function randomInt(max: number): number {
    if (max <= 1) return 0;
    try {
        const c = globalThis.crypto;
        if (c && typeof c.getRandomValues === 'function') {
            const buf = new Uint32Array(1);
            c.getRandomValues(buf);
            return (buf[0] ?? 0) % max;
        }
    } catch {
        /* fall through */
    }
    return Math.floor(Math.random() * max);
}

function pick<T>(list: readonly T[], fallback: T): T {
    return list[randomInt(list.length)] ?? fallback;
}

/** Random built-in emoji on a random background, e.g. "owl.mint". */
export function randomAvatarId(): string {
    const a = pick(GAME_AVATARS, { id: 'tiger', emoji: '🐯', label: 'Tiger' });
    const bg = pick(GAME_AVATAR_BACKGROUNDS, { id: 'sky', label: 'Sky' });
    return makeAvatarId(a.id, bg.id);
}

// ---- Nicknames ----------------------------------------------------------------------------

const NICK_ADJECTIVES = [
    'Swift', 'Brave', 'Clever', 'Jolly', 'Bright', 'Lucky', 'Sunny', 'Mighty', 'Happy', 'Calm',
    'Smart', 'Speedy', 'Witty', 'Bold', 'Cheerful', 'Gentle', 'Shiny', 'Zippy', 'Royal', 'Golden',
    'Sparkly', 'Curious', 'Nimble', 'Daring', 'Peppy', 'Chatur', 'Mast', 'Tez', 'Kind', 'Cosmic',
    'Rapid', 'Steady', 'Super', 'Fearless', 'Groovy', 'Merry', 'Quick', 'Wise', 'Breezy', 'Starry',
];

const NICK_ANIMALS = [
    'Mynah', 'Koel', 'Hornbill', 'Peacock', 'Tiger', 'Elephant', 'Cheetah', 'Leopard', 'Langur',
    'Mongoose', 'Kingfisher', 'Sparrow', 'Parakeet', 'Bulbul', 'Dolphin', 'Rhino', 'Yak', 'Camel',
    'Squirrel', 'Owl', 'Eagle', 'Falcon', 'Heron', 'Sarus', 'Otter', 'Gaur', 'Turtle', 'Gecko',
    'Firefly', 'Butterfly', 'Panda', 'Lion', 'Bison', 'Hoopoe', 'Robin', 'Swan', 'Koala',
];

/** Indian-friendly "Adjective Animal", always ≤ 24 characters. */
export function randomNickname(): string {
    for (let i = 0; i < 8; i++) {
        const name = `${pick(NICK_ADJECTIVES, 'Swift')} ${pick(NICK_ANIMALS, 'Mynah')}`;
        if (name.length <= 24) return name;
    }
    return 'Swift Mynah';
}

// ---- Photo avatars ---------------------------------------------------------------------------

const PHOTO_SIZE = 128;
const MAX_SOURCE_BYTES = 30 * 1024 * 1024;

function friendly(message: string): Error {
    return new Error(message);
}

/** Bytes after base64 decoding of a data URL. */
function dataUrlBytes(dataUrl: string): number {
    const comma = dataUrl.indexOf(',');
    const b64 = comma >= 0 ? dataUrl.slice(comma + 1) : dataUrl;
    const pad = b64.endsWith('==') ? 2 : b64.endsWith('=') ? 1 : 0;
    return Math.floor((b64.length * 3) / 4) - pad;
}

type Drawable = { source: CanvasImageSource; width: number; height: number; close: () => void };

async function decodeWithBitmap(file: Blob): Promise<Drawable | null> {
    if (typeof createImageBitmap !== 'function') return null;
    try {
        // imageOrientation 'from-image' applies EXIF rotation from phone cameras. Browsers that
        // do not know the option throw a TypeError and we fall back to an <img>, which applies
        // EXIF orientation by default in every current browser.
        const bmp = await createImageBitmap(file, { imageOrientation: 'from-image' });
        return { source: bmp, width: bmp.width, height: bmp.height, close: () => bmp.close() };
    } catch {
        return null;
    }
}

function decodeWithImage(file: Blob): Promise<Drawable> {
    return new Promise((resolve, reject) => {
        if (typeof Image === 'undefined' || typeof URL === 'undefined') {
            reject(friendly('Photos cannot be prepared on this device.'));
            return;
        }
        const url = URL.createObjectURL(file);
        const img = new Image();
        img.decoding = 'async';
        img.onload = () => {
            resolve({
                source: img,
                width: img.naturalWidth,
                height: img.naturalHeight,
                close: () => URL.revokeObjectURL(url),
            });
        };
        img.onerror = () => {
            URL.revokeObjectURL(url);
            reject(friendly('We could not open that photo. Please try a JPG or PNG image.'));
        };
        img.src = url;
    });
}

function makeCanvas(size: number): HTMLCanvasElement {
    const c = document.createElement('canvas');
    c.width = size;
    c.height = size;
    return c;
}

function context2d(canvas: HTMLCanvasElement): CanvasRenderingContext2D {
    const ctx = canvas.getContext('2d');
    if (!ctx) throw friendly('Photos cannot be prepared on this device.');
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';
    return ctx;
}

/**
 * Centre-crop to a square on white (JPEG has no alpha), then scale down in halving steps,
 * which stays sharp on browsers whose single-step downscale aliases (Safari).
 */
function drawSquare(img: Drawable, size: number): HTMLCanvasElement {
    const side = Math.min(img.width, img.height);
    const sx = (img.width - side) / 2;
    const sy = (img.height - side) / 2;
    let canvas = makeCanvas(Math.max(size, Math.min(side, size * 4)));
    const first = context2d(canvas);
    first.fillStyle = 'white';
    first.fillRect(0, 0, canvas.width, canvas.height);
    first.drawImage(img.source, sx, sy, side, side, 0, 0, canvas.width, canvas.height);
    while (canvas.width > size) {
        const next = makeCanvas(Math.max(size, Math.ceil(canvas.width / 2)));
        context2d(next).drawImage(canvas, 0, 0, next.width, next.height);
        canvas = next;
    }
    return canvas;
}

function encodeUnder(canvas: HTMLCanvasElement, maxBytes: number): string | null {
    const qualities = [0.86, 0.78, 0.7, 0.62, 0.54, 0.46, 0.38, 0.3];
    for (const type of ['image/webp', 'image/jpeg']) {
        for (const q of qualities) {
            const url = canvas.toDataURL(type, q);
            // Browsers without a WebP encoder silently return PNG: move on to JPEG.
            if (!url.startsWith(`data:${type}`)) break;
            if (dataUrlBytes(url) <= maxBytes) return url;
        }
    }
    return null;
}

/**
 * Prepare a phone photo for upload as an avatar: centre-crop square, 128 px, WebP (JPEG
 * fallback), quality lowered until the decoded bytes are ≤ maxBytes. Resolves to a data URL.
 * Rejects with a friendly, user-facing Error message for non-images / undecodable files.
 */
export async function prepareAvatarImage(file: File | Blob, maxBytes: number = 40 * 1024): Promise<string> {
    if (typeof document === 'undefined') throw friendly('Photos cannot be prepared here.');
    if (!file || typeof file.size !== 'number' || file.size === 0) {
        throw friendly('That file is empty. Please pick a photo.');
    }
    const type = (file.type || '').toLowerCase();
    if (type && !type.startsWith('image/')) {
        throw friendly('That file is not a photo. Please pick a JPG, PNG or WebP image.');
    }
    if (type === 'image/svg+xml') {
        throw friendly('Please pick a photo (JPG, PNG or WebP), not a drawing file.');
    }
    if (file.size > MAX_SOURCE_BYTES) {
        throw friendly('That photo is too large. Please pick one under 30 MB.');
    }
    const limit = Math.max(4 * 1024, Math.floor(maxBytes));

    const img = (await decodeWithBitmap(file)) ?? (await decodeWithImage(file));
    try {
        if (!img.width || !img.height) {
            throw friendly('We could not read that photo. Please try another one.');
        }
        for (const size of [PHOTO_SIZE, 112, 96]) {
            const canvas = drawSquare(img, size);
            const url = encodeUnder(canvas, limit);
            if (url) return url;
        }
        throw friendly('We could not make that photo small enough. Please try another one.');
    } finally {
        img.close();
    }
}
