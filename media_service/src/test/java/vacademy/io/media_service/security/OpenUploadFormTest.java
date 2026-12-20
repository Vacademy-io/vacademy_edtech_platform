package vacademy.io.media_service.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.media_service.controller.PublicFileController;
import vacademy.io.media_service.dto.PreSignedUrlRequest;
import vacademy.io.media_service.dto.PreSignedUrlResponse;
import vacademy.io.media_service.service.FileService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class OpenUploadFormTest {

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
}
