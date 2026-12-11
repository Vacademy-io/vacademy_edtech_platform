package vacademy.io.admin_core_service.features.onboarding.documents;

import org.springframework.web.multipart.MultipartFile;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.io.IOException;
import java.io.InputStream;

/** The type is taken from the file's own first bytes, never from what the sender says it is. */
final class DocumentUploadRules {

    static final int MAX_FILES = 6;
    static final long MAX_BYTES = 10L * 1024 * 1024;

    private DocumentUploadRules() {
    }

    static String typeOf(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new InvalidRequestException("The file is empty.");
        if (file.getSize() > MAX_BYTES) {
            throw new InvalidRequestException("Each file can be at most 10 MB.");
        }
        try (InputStream in = file.getInputStream()) {
            String type = sniff(in.readNBytes(12));
            if (type != null) return type;
        } catch (IOException e) {
            throw new InvalidRequestException("The file could not be read.");
        }
        throw new InvalidRequestException("Upload a PDF or a photo (JPG, PNG or WebP).");
    }

    static String sniff(byte[] b) {
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') return "application/pdf";
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (b.length >= 4 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        return null;
    }

    static String safeName(String name) {
        String clean = name == null ? "" : name.replaceAll("[\\p{Cntrl}\\\\/\"]", "_").trim();
        if (clean.isEmpty()) return "document";
        return clean.length() > 150 ? clean.substring(clean.length() - 150) : clean;
    }
}
