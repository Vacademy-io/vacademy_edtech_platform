package vacademy.io.media_service.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.media_service.controller.PublicFileController;
import vacademy.io.media_service.dto.PreSignedUrlRequest;
import vacademy.io.media_service.dto.PreSignedUrlResponse;
import vacademy.io.media_service.service.FileService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class OpenUploadFormTest {

    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void captureLogs() {
        logger = (Logger) LoggerFactory.getLogger(OpenUploadForm.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
        SecurityContextHolder.clearContext();
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void plainFormIdIsRecorded() {
        assertEquals("aud-123_X", OpenUploadForm.formIdToRecord(" aud-123_X ", false));
        assertEquals("1b2c3d4e-0000-4000-8000-000000000001",
                OpenUploadForm.formIdToRecord("1b2c3d4e-0000-4000-8000-000000000001", false));
    }

    @Test
    void missingOrOddFormIdIsNotRecorded() {
        assertNull(OpenUploadForm.formIdToRecord(null, false));
        assertNull(OpenUploadForm.formIdToRecord("  ", false));
        assertNull(OpenUploadForm.formIdToRecord("../other", false));
        assertNull(OpenUploadForm.formIdToRecord("a/b", true));
        assertNull(OpenUploadForm.formIdToRecord("x".repeat(65), false));
    }

    @Test
    void folderAddsFormSegmentOnlyWhenGiven() {
        assertEquals("PUBLIC_UPLOAD", OpenUploadForm.folder("PUBLIC_UPLOAD", null));
        assertEquals("PUBLIC_UPLOAD/form-aud1", OpenUploadForm.folder("PUBLIC_UPLOAD", "aud1"));
    }

    private static PublicFileController controller(FileService fileService) {
        PublicFileController c = new PublicFileController();
        ReflectionTestUtils.setField(c, "fileService", fileService);
        return c;
    }

    @Test
    void uploadLinkWithFormIdIsIssuedForThatForm() {
        FileService fileService = mock(FileService.class);
        PreSignedUrlResponse ok = new PreSignedUrlResponse("f1", "https://s3/put");
        when(fileService.getPublicPreSignedUrl("a.pdf", "application/pdf", "CUSTOM_FIELD", "PUBLIC_UPLOAD", "aud1"))
                .thenReturn(ok);
        PreSignedUrlRequest req = new PreSignedUrlRequest("a.pdf", "application/pdf", "CUSTOM_FIELD",
                "PUBLIC_UPLOAD", "aud1");
        assertSame(ok, controller(fileService).uploadFile(req, new MockHttpServletRequest()).getBody());
        verify(fileService, never()).getPublicPreSignedUrl(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void uploadLinkWithoutFormIdIsServedAsBefore() {
        FileService fileService = mock(FileService.class);
        PreSignedUrlResponse ok = new PreSignedUrlResponse("f1", "https://s3/put");
        when(fileService.getPublicPreSignedUrl("a.pdf", "application/pdf", "CUSTOM_FIELD", "PUBLIC_UPLOAD"))
                .thenReturn(ok);
        PreSignedUrlRequest req = new PreSignedUrlRequest("a.pdf", "application/pdf", "CUSTOM_FIELD",
                "PUBLIC_UPLOAD");
        assertSame(ok, controller(fileService).uploadFile(req, new MockHttpServletRequest()).getBody());
        verify(fileService, never()).getPublicPreSignedUrl(any(), any(), any(), any(), any());
    }

    /** The ids the signed-out pages send: audience, session, invite, assessment and product-page ids, page slugs and fixed form names. */
    @Test
    void idsSentByTheFormPagesAreRecordedWithoutALog() {
        for (String id : new String[]{"1b2c3d4e-0000-4000-8000-000000000001", "intro-call",
                "sub-org-registration", "institute-signup"}) {
            assertEquals(id, OpenUploadForm.formIdToRecord(id, false));
        }
        assertTrue(lines().isEmpty(), lines().toString());
    }

    @Test
    void anonymousRequestWithoutFormIdIsLogged() {
        assertNull(OpenUploadForm.formIdToRecord(null, false));
        assertNull(OpenUploadForm.formIdToRecord("a b", false));
        assertEquals(List.of(
                "OPEN_UPLOAD_FORM_WOULD_REFUSE route=public/get-signed-url reason=no_form_id",
                "OPEN_UPLOAD_FORM_WOULD_REFUSE route=public/get-signed-url reason=bad_form_id"), lines());
    }

    @Test
    void signedInRequestWithoutFormIdIsNotLogged() {
        assertNull(OpenUploadForm.formIdToRecord(null, true));
        assertTrue(lines().isEmpty(), lines().toString());
    }

    @Test
    void signedInUploadIsServedAsBeforeAndNotLogged() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "staff", null, List.of(new SimpleGrantedAuthority("ADMIN"))));
        FileService fileService = mock(FileService.class);
        PreSignedUrlResponse ok = new PreSignedUrlResponse("f1", "https://s3/put");
        when(fileService.getPublicPreSignedUrl("logo.png", "image/png", "inst1", "STUDENTS")).thenReturn(ok);
        PreSignedUrlRequest req = new PreSignedUrlRequest("logo.png", "image/png", "inst1", "STUDENTS");
        assertSame(ok, controller(fileService).uploadFile(req, new MockHttpServletRequest()).getBody());
        verify(fileService, never()).getPublicPreSignedUrl(any(), any(), any(), any(), any());
        assertTrue(lines().isEmpty(), lines().toString());
    }
}
