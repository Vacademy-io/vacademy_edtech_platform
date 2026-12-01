package vacademy.io.media_service.service;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.GeneratePresignedUrlRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.repository.FileMetadataRepository;
import vacademy.io.media_service.repository.UserToFileRepository;

import java.net.URL;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * upload-file / upload-file-v2 write SERVICE_UPLOAD objects to the public bucket only. A link from
 * get-url/id must be signed for that bucket, or it 403s (AI-checked copies at result release).
 */
class FileServiceImplPublicOnlyUrlTest {

    private static final String SERVICE_KEY = "SERVICE_UPLOAD/9f1c_evaluated-copy-a1.pdf";
    private static final String MAIN_KEY = "inst/ASSESSMENT_REPORT/report_a1.pdf";

    private AmazonS3 s3;
    private CloudFrontSignerService signer;
    private FileMetadataRepository repo;
    private FileServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        s3 = mock(AmazonS3.class);
        signer = mock(CloudFrontSignerService.class);
        repo = mock(FileMetadataRepository.class);
        service = new FileServiceImpl(s3, mock(UserToFileRepository.class), mock(CdnUrlService.class), signer);
        ReflectionTestUtils.setField(service, "fileMetadataRepository", repo);
        ReflectionTestUtils.setField(service, "bucketName", "main");
        ReflectionTestUtils.setField(service, "publicBucket", "public");
        when(s3.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
                .thenAnswer(inv -> new URL("https://" + ((GeneratePresignedUrlRequest) inv.getArgument(0)).getBucketName()
                        + ".s3.amazonaws.com/signed"));
    }

    private void file(String id, String key) {
        FileMetadata fm = new FileMetadata("x.pdf", "application/pdf", key, "SERVICE_UPLOAD", "SERVICE_UPLOAD");
        fm.setId(id);
        when(repo.findById(id)).thenReturn(Optional.of(fm));
    }

    @Test
    void serviceUploadOnlyInThePublicBucketIsSignedForThePublicBucket() throws Exception {
        file("f1", SERVICE_KEY);
        when(s3.doesObjectExist("main", SERVICE_KEY)).thenReturn(false);
        when(s3.doesObjectExist("public", SERVICE_KEY)).thenReturn(true);

        assertEquals("https://public.s3.amazonaws.com/signed", service.getUrlWithExpiryAndId("f1", 1));
        // checked once, then remembered
        assertEquals("https://public.s3.amazonaws.com/signed", service.getUrlWithExpiryAndId("f1", 1));
        verify(s3, times(1)).doesObjectExist("public", SERVICE_KEY);
        verifyNoInteractions(signer);
    }

    @Test
    void olderServiceUploadInTheMainBucketKeepsTheMainBucket() throws Exception {
        file("f1", SERVICE_KEY);
        when(s3.doesObjectExist("main", SERVICE_KEY)).thenReturn(true);

        assertEquals("https://main.s3.amazonaws.com/signed", service.getUrlWithExpiryAndId("f1", 1));
        verify(s3, never()).doesObjectExist(eq("public"), anyString());
    }

    @Test
    void otherKeysAreNeverChecked() throws Exception {
        file("f1", MAIN_KEY);

        assertEquals("https://main.s3.amazonaws.com/signed", service.getUrlWithExpiryAndId("f1", 1));
        verify(s3, never()).doesObjectExist(anyString(), anyString());
    }

    @Test
    void aKeyInNeitherBucketKeepsTheMainBucketAndIsCheckedAgainLater() throws Exception {
        file("f1", SERVICE_KEY);
        when(s3.doesObjectExist(anyString(), eq(SERVICE_KEY))).thenReturn(false);

        assertEquals("https://main.s3.amazonaws.com/signed", service.getUrlWithExpiryAndId("f1", 1));
        when(s3.doesObjectExist("public", SERVICE_KEY)).thenReturn(true); // upload finished
        assertEquals("https://public.s3.amazonaws.com/signed", service.getUrlWithExpiryAndId("f1", 1));
    }

    @Test
    void aFailedCheckFallsBackToTheMainBucket() throws Exception {
        file("f1", SERVICE_KEY);
        when(s3.doesObjectExist("main", SERVICE_KEY)).thenThrow(new RuntimeException("S3 down"));

        assertEquals("https://main.s3.amazonaws.com/signed", service.getUrlWithExpiryAndId("f1", 1));
    }

    @Test
    void theKeyAndSourceLookupsUseTheSameBucket() throws Exception {
        when(s3.doesObjectExist("main", SERVICE_KEY)).thenReturn(false);
        when(s3.doesObjectExist("public", SERVICE_KEY)).thenReturn(true);
        FileMetadata fm = new FileMetadata("x.pdf", "application/pdf", SERVICE_KEY, "SRC", "S1");
        when(repo.findTopBySourceAndSourceId("SRC", "S1")).thenReturn(Optional.of(fm));

        assertEquals("https://public.s3.amazonaws.com/signed", service.getPublicUrlWithExpiry(SERVICE_KEY, 1));
        assertEquals("https://public.s3.amazonaws.com/signed", service.getPublicUrlWithExpiryAndSource("SRC", "S1", 1));
        ArgumentCaptor<GeneratePresignedUrlRequest> req = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
        verify(s3, atLeastOnce()).generatePresignedUrl(req.capture());
        assertTrue(req.getAllValues().stream().allMatch(r -> "public".equals(r.getBucketName())));
    }
}
