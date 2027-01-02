package vacademy.io.community_service.feature.session.game;

import vacademy.io.common.exceptions.VacademyException;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Photo avatars of one live session, held in memory only (never in the DB) and dropped with the
 * session. Each upload gets a new random id, replacing (and freeing) the participant's previous
 * photo. Limits: {@link GameShowSettings#MAX_AVATAR_IMAGE_BYTES} per photo,
 * {@link GameShowSettings#MAX_AVATAR_UPLOADS} uploads per participant and
 * {@link GameShowSettings#MAX_SESSION_AVATAR_IMAGE_BYTES} held per session.
 */
public final class AvatarImageStore {

    public record Image(byte[] bytes, String contentType) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] ID_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789".toCharArray();
    private static final Set<String> DECLARED_TYPES = Set.of("image/png", "image/jpeg", "image/jpg", "image/webp");
    /** Longest base64 text that can decode to an allowed photo. */
    private static final int MAX_BASE64_CHARS = 4 * ((GameShowSettings.MAX_AVATAR_IMAGE_BYTES + 2) / 3);

    private final Map<String, Image> images = new ConcurrentHashMap<>();
    // Guarded by this.
    private final Map<String, Integer> uploadsByUsername = new HashMap<>();
    private long totalBytes;

    public Image get(String avatarId) {
        return avatarId == null ? null : images.get(avatarId);
    }

    /**
     * Stores a photo for this participant under a new id, deleting their previous one.
     *
     * @param previousAvatarId the participant's current photo id, or null
     */
    public synchronized String add(String username, String previousAvatarId, Image image) {
        int uploads = uploadsByUsername.getOrDefault(username, 0);
        if (uploads >= GameShowSettings.MAX_AVATAR_UPLOADS) {
            throw new VacademyException(GameShowSettings.PHOTO_LIMIT);
        }
        Image previous = previousAvatarId != null ? images.get(previousAvatarId) : null;
        long freed = previous != null ? previous.bytes().length : 0;
        if (totalBytes - freed + image.bytes().length > GameShowSettings.MAX_SESSION_AVATAR_IMAGE_BYTES) {
            throw new VacademyException(GameShowSettings.PHOTO_STORE_FULL);
        }
        remove(previousAvatarId);
        String id;
        do {
            id = newId();
        } while (images.containsKey(id));
        images.put(id, image);
        totalBytes += image.bytes().length;
        uploadsByUsername.put(username, uploads + 1);
        return id;
    }

    /** Deletes a stored photo; unknown ids are ignored. */
    public synchronized void remove(String avatarId) {
        if (avatarId == null) {
            return;
        }
        Image removed = images.remove(avatarId);
        if (removed != null) {
            totalBytes -= removed.bytes().length;
        }
    }

    public synchronized long totalBytes() {
        return totalBytes;
    }

    private static String newId() {
        StringBuilder sb = new StringBuilder(GameShowSettings.IMAGE_AVATAR_PREFIX);
        for (int i = 0; i < 12; i++) {
            sb.append(ID_CHARS[RANDOM.nextInt(ID_CHARS.length)]);
        }
        return sb.toString();
    }

    /**
     * Decodes {@code data:image/(webp|jpeg|png);base64,...}. The bytes must really be WebP, JPEG
     * or PNG (checked by their magic bytes, which also give the stored content type) and at most
     * {@link GameShowSettings#MAX_AVATAR_IMAGE_BYTES} long.
     */
    public static Image parseDataUrl(String dataUrl) {
        if (dataUrl == null) {
            throw new VacademyException(GameShowSettings.PHOTO_TYPE);
        }
        String text = dataUrl.trim();
        int comma = text.indexOf(',');
        if (!text.regionMatches(true, 0, "data:", 0, 5) || comma < 0) {
            throw new VacademyException(GameShowSettings.PHOTO_TYPE);
        }
        String meta = text.substring(5, comma).trim().toLowerCase(Locale.ROOT);
        if (!meta.endsWith(";base64")
                || !DECLARED_TYPES.contains(meta.substring(0, meta.length() - ";base64".length()).trim())) {
            throw new VacademyException(GameShowSettings.PHOTO_TYPE);
        }
        // Refuse oversized text before decoding it (whitespace allowance included).
        if (text.length() - comma - 1 > MAX_BASE64_CHARS + 1024) {
            throw new VacademyException(GameShowSettings.PHOTO_TOO_BIG);
        }
        String payload = text.substring(comma + 1).replaceAll("\\s", "");
        if (payload.length() > MAX_BASE64_CHARS) {
            throw new VacademyException(GameShowSettings.PHOTO_TOO_BIG);
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new VacademyException(GameShowSettings.PHOTO_TYPE);
        }
        if (bytes.length > GameShowSettings.MAX_AVATAR_IMAGE_BYTES) {
            throw new VacademyException(GameShowSettings.PHOTO_TOO_BIG);
        }
        String contentType = sniff(bytes);
        if (contentType == null) {
            throw new VacademyException(GameShowSettings.PHOTO_TYPE);
        }
        // A few KB can declare a huge canvas (e.g. lossless WebP 16383 x 16383) that would blow up
        // the presenter's screen when shown. Real avatars are small squares.
        long[] size = dimensions(bytes, contentType);
        if (size != null && (size[0] > GameShowSettings.MAX_AVATAR_IMAGE_SIDE
                || size[1] > GameShowSettings.MAX_AVATAR_IMAGE_SIDE)) {
            throw new VacademyException(GameShowSettings.PHOTO_TOO_BIG);
        }
        return new Image(bytes, contentType);
    }

    /** {width, height} from the image header, or null when the header cannot be read. */
    static long[] dimensions(byte[] b, String contentType) {
        switch (contentType) {
            case "image/png":
                // IHDR is always the first chunk: length, "IHDR", width, height (big-endian).
                if (b.length >= 24 && b[12] == 'I' && b[13] == 'H' && b[14] == 'D' && b[15] == 'R') {
                    return new long[] { uint32be(b, 16), uint32be(b, 20) };
                }
                return null;
            case "image/webp":
                return webpDimensions(b);
            case "image/jpeg":
                return jpegDimensions(b);
            default:
                return null;
        }
    }

    /** First chunk after "RIFF....WEBP": VP8 (lossy), VP8L (lossless) or VP8X (extended canvas). */
    private static long[] webpDimensions(byte[] b) {
        if (b.length < 30) {
            return null;
        }
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == ' ') {
            return new long[] { uint16le(b, 26) & 0x3FFF, uint16le(b, 28) & 0x3FFF };
        }
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'L' && (b[20] & 0xFF) == 0x2F) {
            long bits = (b[21] & 0xFF) | (b[22] & 0xFF) << 8 | (b[23] & 0xFF) << 16 | (long) (b[24] & 0xFF) << 24;
            return new long[] { (bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1 };
        }
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'X') {
            return new long[] { uint24le(b, 24) + 1, uint24le(b, 27) + 1 };
        }
        return null;
    }

    /** Walks the JPEG markers to the first frame header (SOFn). */
    private static long[] jpegDimensions(byte[] b) {
        int i = 2; // after SOI
        while (i + 1 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                return null;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) { // fill byte
                i++;
                continue;
            }
            i += 2;
            if (marker == 0x01 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue; // markers without a length
            }
            if (marker == 0xD9 || marker == 0xDA || i + 1 >= b.length) {
                return null; // end of image / scan data before any frame header
            }
            int length = (b[i] & 0xFF) << 8 | (b[i + 1] & 0xFF);
            if (length < 2) {
                return null;
            }
            boolean frame = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (frame) {
                if (i + 6 >= b.length) {
                    return null;
                }
                long height = (b[i + 3] & 0xFF) << 8 | (b[i + 4] & 0xFF);
                long width = (b[i + 5] & 0xFF) << 8 | (b[i + 6] & 0xFF);
                return new long[] { width, height };
            }
            i += length;
        }
        return null;
    }

    private static long uint32be(byte[] b, int at) {
        return (long) (b[at] & 0xFF) << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | (b[at + 3] & 0xFF);
    }

    private static long uint16le(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    private static long uint24le(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16;
    }

    /** image/png, image/jpeg or image/webp from the file's first bytes; null for anything else. */
    static String sniff(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
            return "image/png";
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
    }
}
