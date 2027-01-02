import { describe, expect, it } from 'vitest';
import { encodeCanvas } from './image-prep';
import { IMAGE_SLOTS } from './image-slots';

/** A canvas that encodes to the given sizes; `alpha` is every pixel's opacity. */
const canvasOf = (bytes: { png: number; jpeg: number }, alpha = 255) =>
    ({
        width: 10,
        height: 10,
        getContext: () => ({
            getImageData: () => ({ data: new Uint8ClampedArray(400).fill(alpha) }),
        }),
        toBlob: (done: (b: Blob | null) => void, type: string) =>
            done(
                new Blob([new Uint8Array(type === 'image/png' ? bytes.png : bytes.jpeg)], { type })
            ),
    }) as unknown as HTMLCanvasElement;

const heavyPng = { png: 3000, jpeg: 200 };

describe('encodeCanvas', () => {
    it('saves a heavy opaque PNG as JPEG where the image is a picture', async () => {
        const file = await encodeCanvas(canvasOf(heavyPng), 'cover.png', 'image/png', true);
        expect([file.name, file.type, file.size]).toEqual(['cover.jpg', 'image/jpeg', 200]);
    });

    it('keeps the PNG when it is the smaller file, or has transparency', async () => {
        const flat = await encodeCanvas(
            canvasOf({ png: 100, jpeg: 200 }),
            'flat.png',
            'image/png',
            true
        );
        expect([flat.name, flat.type]).toEqual(['flat.png', 'image/png']);
        const clear = await encodeCanvas(canvasOf(heavyPng, 0), 'clear.png', 'image/png', true);
        expect([clear.name, clear.type]).toEqual(['clear.png', 'image/png']);
    });

    it('keeps a PNG a PNG everywhere else, and a JPEG a JPEG', async () => {
        const logo = await encodeCanvas(canvasOf(heavyPng), 'logo.png', 'image/png');
        expect([logo.name, logo.type]).toEqual(['logo.png', 'image/png']);
        const photo = await encodeCanvas(canvasOf(heavyPng), 'photo.jpeg', 'image/jpeg');
        expect([photo.name, photo.type]).toEqual(['photo.jpg', 'image/jpeg']);
    });

    it('is on for blog covers only', () => {
        expect(
            Object.values(IMAGE_SLOTS)
                .filter((s) => s.photo)
                .map((s) => s.id)
        ).toEqual(['blogCover']);
    });
});
