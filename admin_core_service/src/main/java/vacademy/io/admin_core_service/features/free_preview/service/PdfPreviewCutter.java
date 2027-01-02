package vacademy.io.admin_core_service.features.free_preview.service;

import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.PdfWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.common.media.dto.InMemoryMultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Makes a PDF that holds only the first pages of a lesson's PDF. Visitors get that file, so
 * the remaining pages never reach their browser.
 */
@Component
public class PdfPreviewCutter {

    private static final Logger log = LoggerFactory.getLogger(PdfPreviewCutter.class);
    private static final long MAX_SOURCE_BYTES = 150L * 1024 * 1024;

    private final MediaService mediaService;

    public PdfPreviewCutter(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    /** Cuts the file and stores the result. Returns the new file's id. */
    public String cut(String sourceFileId, int pages) {
        // Temp files, not byte arrays: a scanned book can be far larger than the pages kept.
        Path source = null;
        Path target = null;
        try {
            source = Files.createTempFile("free-preview-src", ".pdf");
            target = Files.createTempFile("free-preview-out", ".pdf");
            download(sourceFileId, source);
            firstPages(source, target, pages);
            String name = "free-preview-" + pages + "-pages.pdf";
            FileDetailsDTO stored = mediaService.uploadFileV2(
                    new InMemoryMultipartFile(name, name, "application/pdf", Files.readAllBytes(target)));
            if (stored == null || !StringUtils.hasText(stored.getId())) {
                throw new VacademyException("The shortened PDF could not be saved. Please try again.");
            }
            return stored.getId();
        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[free-preview] could not cut PDF {}: {}", sourceFileId, e.toString());
            throw new VacademyException("This PDF could not be shortened. It may be password protected or damaged.");
        } finally {
            deleteQuietly(source);
            deleteQuietly(target);
        }
    }

    /** Writes the first {@code pages} pages of {@code source} (all of them when it has fewer). */
    static void firstPages(Path source, Path target, int pages) throws IOException {
        try (PdfDocument in = new PdfDocument(new PdfReader(source.toFile()));
             PdfDocument out = new PdfDocument(new PdfWriter(target.toFile()))) {
            in.copyPagesTo(1, Math.min(Math.max(pages, 1), in.getNumberOfPages()), out);
        }
    }

    private void download(String fileId, Path target) throws IOException {
        String url = mediaService.getFilePublicUrlById(fileId);
        if (!StringUtils.hasText(url)) {
            throw new VacademyException("The lesson's PDF was not found.");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8_000);
        conn.setReadTimeout(60_000);
        try {
            if (conn.getResponseCode() != 200) {
                throw new IOException("HTTP " + conn.getResponseCode());
            }
            try (InputStream in = conn.getInputStream(); OutputStream out = Files.newOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                int n;
                while ((n = in.read(buffer)) != -1) {
                    total += n;
                    if (total > MAX_SOURCE_BYTES) {
                        throw new VacademyException("This PDF is too large to shorten (over 150 MB).");
                    }
                    out.write(buffer, 0, n);
                }
            }
        } finally {
            conn.disconnect();
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // The container's temp folder is cleared with the pod.
        }
    }
}
