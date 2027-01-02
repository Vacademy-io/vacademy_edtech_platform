import { pictureStoreSize } from '@/components/common/class-board/board-classroom';

/**
 * A picture file (from the file picker or the camera) made ready for the
 * board: scaled down to a sensible size and encoded as a data URL, because
 * the board saves its pictures inside the scene (which has a size limit).
 */
export interface BoardPicture {
    dataURL: string;
    mimeType: 'image/png' | 'image/jpeg';
    width: number;
    height: number;
}

/** A PNG bigger than this is stored as JPEG instead (photos, screenshots of photos). */
const PNG_MAX_CHARS = 900000;
const SHEET = '#ffffff'; // design-lint-ignore: backdrop of a flattened picture

function load(url: string): Promise<HTMLImageElement> {
    return new Promise((resolve, reject) => {
        const image = new Image();
        image.onload = () => resolve(image);
        image.onerror = () => reject(new Error('not a picture'));
        image.src = url;
    });
}

export async function readPicture(file: Blob): Promise<BoardPicture> {
    const url = URL.createObjectURL(file);
    try {
        const image = await load(url);
        const size = pictureStoreSize(image.naturalWidth || 1, image.naturalHeight || 1);
        const canvas = document.createElement('canvas');
        canvas.width = size.width;
        canvas.height = size.height;
        const context = canvas.getContext('2d');
        if (!context) throw new Error('no 2d context');
        const photo = file.type === 'image/jpeg' || file.type === 'image/jpg';
        if (!photo) {
            context.drawImage(image, 0, 0, size.width, size.height);
            const png = canvas.toDataURL('image/png');
            if (png.length <= PNG_MAX_CHARS) {
                return { dataURL: png, mimeType: 'image/png', ...size };
            }
        }
        // JPEG has no transparency: flatten onto white.
        context.globalCompositeOperation = 'destination-over';
        context.fillStyle = SHEET;
        context.fillRect(0, 0, size.width, size.height);
        context.globalCompositeOperation = 'source-over';
        if (photo) context.drawImage(image, 0, 0, size.width, size.height);
        return { dataURL: canvas.toDataURL('image/jpeg', 0.85), mimeType: 'image/jpeg', ...size };
    } finally {
        URL.revokeObjectURL(url);
    }
}
