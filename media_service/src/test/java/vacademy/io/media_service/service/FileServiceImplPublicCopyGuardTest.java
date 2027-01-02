package vacademy.io.media_service.service;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.CopyObjectRequest;
import com.amazonaws.services.s3.model.ObjectMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.repository.FileMetadataRepository;
import vacademy.io.media_service.repository.UserToFileRepository;
import vacademy.io.media_service.security.MediaPublicCopyGuard;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** The open get-public-url route copies private-only objects to the public bucket; anonymous copies are staged. */
class FileServiceImplPublicCopyGuardTest {

    private static final String KEY = "inst/STUDENT_DOCS/abc-id.pdf";

    private AmazonS3 s3;
    private FileServiceImpl service;

    @BeforeEach
    void setUp() {
        s3 = mock(AmazonS3.class);
        CdnUrlService cdn = mock(CdnUrlService.class);
        FileMetadataRepository repo = mock(FileMetadataRepository.class);
        service = new FileServiceImpl(s3, mock(UserToFileRepository.class), cdn, mock(CloudFrontSignerService.class));
        ReflectionTestUtils.setField(service, "fileMetadataRepository", repo);
        ReflectionTestUtils.setField(service, "bucketName", "main");
        ReflectionTestUtils.setField(service, "publicBucket", "public");
        when(cdn.isCdnEnabled()).thenReturn(true);
        when(cdn.publicUrl(anyString(), anyString())).thenReturn("https://cdn/" + KEY);
        when(s3.getObjectMetadata("main", KEY)).thenReturn(new ObjectMetadata());
        when(s3.doesObjectExist("public", KEY)).thenReturn(false);
        when(s3.doesObjectExist("main", KEY)).thenReturn(true);
        FileMetadata fm = new FileMetadata("id.pdf", "application/pdf", KEY, "inst", "STUDENT_DOCS");
        fm.setId("f1");
        when(repo.findById("f1")).thenReturn(Optional.of(fm));
    }

    private void guard(String mode) {
        ReflectionTestUtils.setField(service, "publicCopyGuard", new MediaPublicCopyGuard(mode, "", ""));
    }

    @Test
    void logModeStillCopiesForAnonymousCaller() {
        guard("log");
        assertEquals("https://cdn/" + KEY, service.getPublicUrl("f1", false));
        verify(s3).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void enforceSkipsTheCopyForAnonymousCallerButReturnsTheSameUrl() {
        guard("enforce");
        assertEquals("https://cdn/" + KEY, service.getPublicUrl("f1", false));
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
        // not remembered as published: a signed-in caller still publishes it
        service.getPublicUrl("f1", true);
        verify(s3).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void signedInCallerKeepsOldBehaviour() {
        guard("enforce");
        service.getPublicUrl("f1");
        verify(s3).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void fileTheCallerMayNotReadIsNotCopied() {
        assertEquals("https://cdn/" + KEY, service.getPublicUrl("f1", true, file -> false));
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }
}
