package vacademy.io.assessment_service.features.content_library;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.ResponseEntity;
import vacademy.io.assessment_service.features.content_library.service.ContentLibraryFiles;
import vacademy.io.assessment_service.features.content_library.service.ContentLibraryService;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;

import java.net.InetSocketAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContentLibraryRulesTest {

    private final ContentLibraryFiles files = new ContentLibraryFiles(null, new ObjectMapper(), "http://media",
            "assessment_service", "obj.diksha.gov.in");

    @Test
    void takesOnlyLicencesAPaidProductMayUse() {
        for (String fine : new String[]{"CC BY 4.0", "cc by-sa 3.0", "AGPL 3.0", "GPL 3.0", "MIT", "Apache 2.0", "Public domain"}) assertThat(ContentLibraryService.reusable(fine)).as(fine).isTrue();
        for (String not : new String[]{"CC BY-NC 4.0", "CC BY-ND 4.0", "BUSL 1.1", "All rights reserved", "", null}) assertThat(ContentLibraryService.reusable(not)).as(not).isFalse();
    }

    @Test
    void copiesOnlyFromKnownSites() {
        assertThat(files.canCopyFrom("https://obj.diksha.gov.in/a/b%20c.mp4")).isTrue();
        assertThat(files.canCopyFrom("https://obj.diksha.gov.in/a/b c.mp4")).isTrue();
        assertThat(files.canCopyFrom("http://obj.diksha.gov.in/a.mp4")).isFalse();
        assertThat(files.canCopyFrom("https://obj.diksha.gov.in.evil.com/a.mp4")).isFalse();
        assertThat(files.canCopyFrom("https://x@obj.diksha.gov.in/a.mp4")).isFalse();
        assertThat(files.canCopyFrom("https://obj.diksha.gov.in:8443/a.mp4")).isFalse();
        assertThat(files.canCopyFrom("https://169.254.169.254/latest")).isFalse();
        assertThat(files.canCopyFrom("not a url")).isFalse();
    }

    @Test
    void packsTreatRewordedUploadsAsTheSameTitle() {
        assertThat(ContentLibraryService.titleKey("Chapter-1: Chemical Reactions And Equations"))
                .isEqualTo(ContentLibraryService.titleKey("Ch 1 CHEMICAL REACTIONS AND EQUATIONS"))
                .isEqualTo(ContentLibraryService.titleKey("Chemical  Reactions and Equations"));
        assertThat(ContentLibraryService.titleKey("Metals Part 1")).isNotEqualTo(ContentLibraryService.titleKey("Metals Part 2"));
        assertThat(ContentLibraryService.titleKey("\u0935\u093f\u0926\u094d\u092f\u0941\u0924")).isNotBlank();
        assertThat(ContentLibraryService.forTeachers("LESSON PLAN-CARBON")).isTrue();
        assertThat(ContentLibraryService.forTeachers("Plant cells")).isFalse();
        assertThat(ContentLibraryService.forTeachers("1.4 Density of solids (teacher instructions)")).isTrue();
        assertThat(ContentLibraryService.forTeachers("B6 Renewable energies (answer sheet 3)")).isTrue();
        assertThat(ContentLibraryService.forTeachers("Guideline (for teachers)")).isTrue();
        assertThat(ContentLibraryService.forTeachers("1.4 Density of solids (student instructions)")).isFalse();
    }

    /** A real DIKSHA file, streamed into a stand-in for our storage. Needs the internet, so it is opt-in. */
    @Test
    @EnabledIfEnvironmentVariable(named = "CONTENT_LIBRARY_REAL_COPY", matches = "1")
    void copiesARealFileByteForByte() throws Exception {
        var stored = new java.io.ByteArrayOutputStream();
        var type = new java.util.concurrent.atomic.AtomicReference<String>();
        HttpServer storage = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        storage.createContext("/put", x -> {
            type.set(x.getRequestMethod() + " " + x.getRequestHeaders().getFirst("Content-Type"));
            x.getRequestBody().transferTo(stored);
            x.sendResponseHeaders(200, -1);
            x.close();
        });
        storage.start();
        try {
            InternalClientUtils client = mock(InternalClientUtils.class);
            when(client.makeHmacRequest(any(), any(), any(), any(), any())).thenReturn(ResponseEntity.ok(
                    "{\"url\":\"http://127.0.0.1:" + storage.getAddress().getPort() + "/put\"}"));
            var real = new ContentLibraryFiles(client, new ObjectMapper(), "http://media", "assessment_service", "obj.diksha.gov.in");
            long size = real.copy("f1", "PDF", "https://obj.diksha.gov.in/ntp-content-production/content/assets/"
                    + "do_31280561753531187215378/activity_on_control_and_coordination_x_1560128175795.pdf");
            assertThat(size).isEqualTo(stored.size());
            // The checksum DIKSHA itself publishes for this file. (The size in its catalogue is wrong.)
            assertThat(java.util.Base64.getEncoder().encodeToString(
                    java.security.MessageDigest.getInstance("MD5").digest(stored.toByteArray()))).isEqualTo("HrztWW59ts70xEFc7YPLOQ==");
            assertThat(type.get()).isEqualTo("PUT application/pdf");
        } finally {
            storage.stop(0);
        }
    }
}
