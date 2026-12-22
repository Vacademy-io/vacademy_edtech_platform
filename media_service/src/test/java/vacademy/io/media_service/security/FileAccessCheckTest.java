package vacademy.io.media_service.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.media_service.controller.PptToPdfController;
import vacademy.io.media_service.dto.PptToPdfByIdRequest;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.service.FileService;
import vacademy.io.media_service.service.PptToPdfService;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A route that answers with a file's content asks both file checks first. */
class FileAccessCheckTest {

    private static final String FILE = "33333333-3333-3333-3333-333333333333";

    private final FileService files = mock(FileService.class);
    private final MediaFileReadGuard readGuard = mock(MediaFileReadGuard.class);
    private final PersonFileCheck personCheck = mock(PersonFileCheck.class);
    private final FileAccessCheck check = new FileAccessCheck(files, readGuard, personCheck);
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @BeforeEach
    void aReadableDeck() {
        aFileFrom("COURSE_CONTENT");
        when(readGuard.allow(anyString(), any(), any(), any())).thenReturn(true);
        when(personCheck.allow(anyString(), any(), any())).thenReturn(true);
    }

    private void aFileFrom(String source) {
        when(files.findMetadata(FILE)).thenReturn(Optional.of(
                new FileMetadata("a.pptx", "application/vnd.ms-powerpoint", source + "/x/a.pptx", source, "x")));
    }

    @Test
    void bothChecksMustAgree() {
        assertTrue(check.allows("r", FILE, request));

        when(personCheck.allow(anyString(), any(), any())).thenReturn(false);
        assertFalse(check.allows("r", FILE, request));

        when(personCheck.allow(anyString(), any(), any())).thenReturn(true);
        when(readGuard.allow(anyString(), any(), any(), any())).thenReturn(false);
        assertFalse(check.allows("r", FILE, request));
    }

    @Test
    void anUnknownIdIsLeftToTheRoute() {
        when(files.findMetadata("other")).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> check.require("r", "other", request));
    }

    @Test
    void theConverterReadsNothingWhenRefused() {
        PptToPdfService converter = mock(PptToPdfService.class);
        when(converter.convertPptToPdfByFileId(any(), any())).thenReturn(new byte[]{1});
        PptToPdfController controller = new PptToPdfController(converter, check);
        PptToPdfByIdRequest body = new PptToPdfByIdRequest();
        body.setFileId(FILE);
        body.setFileName("a.pptx");

        assertEquals(HttpStatus.OK,
                controller.convertPptToPdfById(new CustomUserDetails(), body, "standard", request).getStatusCode());

        when(personCheck.allow(eq("ppt-to-pdf-by-id"), any(), any())).thenReturn(false);
        PptToPdfService untouched = mock(PptToPdfService.class);
        VacademyException refused = assertThrows(VacademyException.class, () -> new PptToPdfController(untouched, check)
                .convertPptToPdfById(new CustomUserDetails(), body, "standard", request));
        assertEquals(HttpStatus.FORBIDDEN, refused.getStatus());
        verify(untouched, never()).convertPptToPdfByFileId(any(), any());
    }
}
