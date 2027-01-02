package vacademy.io.admin_core_service.features.learner_offline;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.learner_offline.service.OfflineAssetExtractor;
import vacademy.io.admin_core_service.features.learner_study_library.dto.LearnerSlidesDetailDTO;
import vacademy.io.admin_core_service.features.slide.dto.DocumentSlideDTO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A Simulation slide is played online only. The other document kinds download as they did. */
class SimulationNotDownloadableTest {

    private static DocumentSlideDTO document(String kind, String publishedData) {
        DocumentSlideDTO document = new DocumentSlideDTO();
        document.setType(kind);
        document.setPublishedData(publishedData);
        return document;
    }

    private static OfflineAssetExtractor.Extraction extract(DocumentSlideDTO document) {
        LearnerSlidesDetailDTO slide = new LearnerSlidesDetailDTO();
        slide.setSourceType("DOCUMENT");
        slide.setDocumentSlide(document);
        return new OfflineAssetExtractor().extract(slide);
    }

    @Test
    void aSimulationIsNotDownloadable() {
        OfflineAssetExtractor.Extraction simulation = extract(document("SIMULATION", "{\"format\":1}"));
        assertFalse(simulation.s3Backed);
        assertTrue(simulation.assets.isEmpty());
        assertNull(simulation.inlinePayload);
    }

    @Test
    void theOtherDocumentKindsDownloadAsBefore() {
        DocumentSlideDTO page = document("HTML", "<p>Hello</p>");
        OfflineAssetExtractor.Extraction html = extract(page);
        assertTrue(html.s3Backed);
        assertSame(page, html.inlinePayload);

        OfflineAssetExtractor.Extraction pdf = extract(document("PDF", "file-1"));
        assertTrue(pdf.s3Backed);
        assertEquals(1, pdf.assets.size());
    }
}
