package vacademy.io.media_service.service;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.CopyObjectRequest;
import com.amazonaws.services.s3.model.GeneratePresignedUrlRequest;
import com.amazonaws.services.s3.model.ObjectMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.repository.FileMetadataRepository;
import vacademy.io.media_service.repository.UserToFileRepository;

import java.net.URL;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * The CDN serves the public bucket only (no failover to the main bucket), so a permanent
 * URL must point at an object that is in the public bucket, and a signed CDN URL is only
 * issued for keys the distribution routes to the main bucket.
 */
class FileServiceImplCdnPublishTest {

    private static final String KEY = "inst/PDF_DOCUMENTS/abc-notes.pdf";

    private AmazonS3 s3;
    private CdnUrlService cdn;
    private CloudFrontSignerService signer;
    private FileMetadataRepository repo;
    private FileServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        s3 = mock(AmazonS3.class);
        cdn = mock(CdnUrlService.class);
        signer = mock(CloudFrontSignerService.class);
        repo = mock(FileMetadataRepository.class);
        service = new FileServiceImpl(s3, mock(UserToFileRepository.class), cdn, signer);
        ReflectionTestUtils.setField(service, "fileMetadataRepository", repo);
        ReflectionTestUtils.setField(service, "bucketName", "main");
        ReflectionTestUtils.setField(service, "publicBucket", "public");
        when(cdn.isCdnEnabled()).thenReturn(true);
        when(cdn.publicUrl(anyString())).thenReturn("https://cdn/" + KEY);
        when(cdn.publicUrl(anyString(), anyString())).thenReturn("https://cdn/" + KEY);
        when(s3.getObjectMetadata("main", KEY)).thenReturn(new ObjectMetadata());
        when(s3.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
                .thenReturn(new URL("https://main.s3.amazonaws.com/presigned"));
    }

    private void file(String key, String source) {
        FileMetadata fm = new FileMetadata("notes.pdf", "application/pdf", key, source, "inst");
        fm.setId("f1");
        when(repo.findById("f1")).thenReturn(Optional.of(fm));
    }

    @Test
    void batchPublishesEveryPrivateOnlyObjectAndChecksEachKeyOnce() {
        List<FileMetadata> files = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String key = "inst/COURSES/" + i + "-cover.png";
            FileMetadata fm = new FileMetadata("cover.png", "image/png", key, "COURSES", "inst");
            fm.setId("b" + i);
            files.add(fm);
            when(repo.findById("b" + i)).thenReturn(Optional.of(fm));
            when(s3.doesObjectExist("public", key)).thenReturn(i % 2 == 0); // 1 and 3 are private-only
            when(s3.doesObjectExist("main", key)).thenReturn(true);
            when(s3.getObjectMetadata("main", key)).thenReturn(new ObjectMetadata());
        }
        when(repo.findAllById(any())).thenReturn(files);

        var urls = service.getMultiplePublicUrlWithExpiryAndId("b0,b1,b2,b3,b4");

        assertEquals(List.of("b0", "b1", "b2", "b3", "b4"),
                urls.stream().map(m -> m.keySet().iterator().next()).toList());
        verify(s3, times(2)).copyObject(any(CopyObjectRequest.class));
        for (FileMetadata f : files) {
            verify(s3, times(1)).doesObjectExist("public", f.getKey()); // the per-id loop hit the cache
        }
    }

    @Test
    void publishesAPrivateOnlyObjectOnceBeforeHandingOutItsCdnUrl() throws Exception {
        file(KEY, "PDF_DOCUMENTS");
        when(s3.doesObjectExist("public", KEY)).thenReturn(false);
        when(s3.doesObjectExist("main", KEY)).thenReturn(true);

        assertEquals("https://cdn/" + KEY, service.getPublicUrlWithExpiryAndId("f1"));
        assertEquals("https://cdn/" + KEY, service.getPublicUrl("f1"));
        assertEquals("https://cdn/" + KEY, service.getPublicBucketUrl("f1", 1));

        ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3, times(1)).copyObject(copy.capture());
        assertEquals("main", copy.getValue().getSourceBucketName());
        assertEquals("public", copy.getValue().getDestinationBucketName());
        assertEquals(KEY, copy.getValue().getDestinationKey());
        verify(s3, times(1)).doesObjectExist("public", KEY); // remembered after the first call
    }

    @Test
    void leavesObjectsAlreadyInThePublicBucketAlone() {
        file(KEY, "PDF_DOCUMENTS");
        when(s3.doesObjectExist("public", KEY)).thenReturn(true);

        service.getPublicUrl("f1");
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void neverPublishesKeysTheCdnRoutesToTheMainBucket() {
        file("BBB_RECORDING/x.mp4", "BBB_RECORDING");
        when(cdn.isRoutedToPrivateOrigin("BBB_RECORDING/x.mp4")).thenReturn(true);

        service.getPublicUrl("f1");
        verify(s3, never()).doesObjectExist(anyString(), anyString());
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void aClassRecordingGetsASignedLinkForATrustedCallerOnly() throws Exception {
        String key = "BBB_RECORDING/m/x.mp4";
        ReflectionTestUtils.setField(service, "signedLinkPrefixes", List.of("BBB_RECORDING/"));
        file(key, "BBB_RECORDING");
        when(cdn.isRoutedToPrivateOrigin(key)).thenReturn(true);
        when(signer.canSign(key)).thenReturn(true);
        when(signer.signedUrl(org.mockito.ArgumentMatchers.eq(key), any())).thenReturn("https://cdn/signed");

        assertEquals("https://cdn/signed", service.getPublicUrl("f1", true));
        assertEquals("https://cdn/signed", service.getPublicUrlWithExpiryAndId("f1"));
        assertNotEquals("https://cdn/signed", service.getPublicUrl("f1", false));

        file("PRIVATE_UPLOAD/x.mp3", "PRIVATE_UPLOAD");
        assertNotEquals("https://cdn/signed", service.getPublicUrl("f1", true));
    }

    @Test
    void aFormUploadStaysInThePrivateBucket() throws Exception {
        String key = "CUSTOM_FIELD/PUBLIC_UPLOAD/id-card.jpg";
        ReflectionTestUtils.setField(service, "signedOnlySources", List.of("CUSTOM_FIELD"));
        file(key, "CUSTOM_FIELD");
        when(cdn.encodeS3Key(key)).thenReturn(key);
        when(s3.doesObjectExist("main", key)).thenReturn(true);

        assertEquals("https://main.s3.amazonaws.com/" + key, service.getPublicUrl("f1"));
        assertEquals("https://main.s3.amazonaws.com/" + key, service.getPublicUrl("f1", false));
        assertEquals("https://main.s3.amazonaws.com/" + key, service.getPublicUrlWithExpiryAndId("f1"));
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void neverPublishesAiEvaluationApiFiles() throws Exception {
        file("eval-api/inst/sheet.pdf", "AI_EVAL_API_CHECKED_COPY");

        service.getPublicUrlWithExpiryAndId("f1");
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void retriesAnUploadThatHasNotLandedYet() {
        file(KEY, "PDF_DOCUMENTS");
        when(s3.doesObjectExist(anyString(), anyString())).thenReturn(false);

        service.getPublicUrl("f1");
        service.getPublicUrl("f1");
        verify(s3, times(2)).doesObjectExist("public", KEY); // not remembered
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void stillReturnsTheUrlWhenPublishingFails() {
        file(KEY, "PDF_DOCUMENTS");
        when(s3.doesObjectExist("public", KEY)).thenThrow(new RuntimeException("S3 down"));

        assertEquals("https://cdn/" + KEY, service.getPublicUrl("f1"));
    }

    @Test
    void doesNothingExtraWithoutTheCdn() {
        file(KEY, "PDF_DOCUMENTS");
        when(cdn.isCdnEnabled()).thenReturn(false);

        service.getPublicUrl("f1");
        verify(s3, never()).doesObjectExist(anyString(), anyString());
    }

    @Test
    void privateUrlPresignsKeysTheCdnCannotSignAndCapsTheExpiryAtSevenDays() throws Exception {
        file(KEY, "EVALUATIONS");
        when(signer.canSign(KEY)).thenReturn(false);

        assertEquals("https://main.s3.amazonaws.com/presigned", service.getUrlWithExpiryAndId("f1", 30));

        ArgumentCaptor<GeneratePresignedUrlRequest> req = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
        verify(s3).generatePresignedUrl(req.capture());
        long sevenDays = 7L * 24 * 60 * 60 * 1000;
        assertTrue(req.getValue().getExpiration().getTime() <= System.currentTimeMillis() + sevenDays);
        verify(signer, never()).signedUrl(anyString(), any());
    }

    @Test
    void privateUrlSignsKeysTheCdnRoutesToTheMainBucket() throws Exception {
        file("BBB_RECORDING/x.mp4", "BBB_RECORDING");
        when(signer.canSign("BBB_RECORDING/x.mp4")).thenReturn(true);
        when(signer.signedUrl(eq("BBB_RECORDING/x.mp4"), any())).thenReturn("https://cdn/BBB_RECORDING/x.mp4?Signature=s");

        assertEquals("https://cdn/BBB_RECORDING/x.mp4?Signature=s", service.getUrlWithExpiryAndId("f1", 30));
        verify(s3, never()).generatePresignedUrl(any(GeneratePresignedUrlRequest.class));
    }

    @Test
    void routedPrefixesMatchTheDistributionsBehaviors() {
        CdnUrlService real = new CdnUrlService();
        ReflectionTestUtils.setField(real, "privateRoutedPrefixes",
                List.of("PRIVATE_UPLOAD/", "ADMIN_UPLOAD/", "BBB_RECORDING/", "AI_CALL_RECORDING/"));
        assertTrue(real.isRoutedToPrivateOrigin("BBB_RECORDING/meeting/video.mp4"));
        assertTrue(real.isRoutedToPrivateOrigin(" PRIVATE_UPLOAD/a.mp3"));
        assertFalse(real.isRoutedToPrivateOrigin("BBB_RECORDINGS_OLD/x.mp4"));
        assertFalse(real.isRoutedToPrivateOrigin("inst/EVALUATIONS/BBB_RECORDING/x"));
        assertFalse(real.isRoutedToPrivateOrigin(null));
    }

    private static <T> T eq(T value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }

    @Test
    void anUploadUnderAPrivateRoutedFolderIsNotCopiedAndGetsASignedLink() throws Exception {
        String key = "ASSIGNMENT/a1/answer.pdf";
        ReflectionTestUtils.setField(service, "signedLinkPrefixes", List.of("BBB_RECORDING/", "ASSIGNMENT/"));
        FileMetadata fm = new FileMetadata("answer.pdf", "application/pdf", key, "ASSIGNMENT", "a1");
        fm.setId("f1");
        when(repo.findById("f1")).thenReturn(Optional.of(fm));
        when(cdn.isRoutedToPrivateOrigin(key)).thenReturn(true);
        when(signer.canSign(key)).thenReturn(true);
        when(signer.signedUrl(org.mockito.ArgumentMatchers.eq(key), any())).thenReturn("https://cdn/signed");
        when(s3.doesObjectExist("main", key)).thenReturn(true);

        vacademy.io.media_service.dto.AcknowledgeRequest req = new vacademy.io.media_service.dto.AcknowledgeRequest();
        req.setFileId("f1");
        req.setUserId("u1");
        var details = service.acknowledgeClientUploadAndGetPublicUrl(req);

        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
        assertNotNull(details);
        assertEquals("https://cdn/signed", details.getUrl());
    }

    @Test
    void storedLinksAreSignedOnlyForSignedLinkFolders() throws Exception {
        CdnUrlService real = new CdnUrlService();
        ReflectionTestUtils.setField(real, "publicBaseUrl", "https://cdn.example.net");
        ReflectionTestUtils.setField(real, "privateRoutedPrefixes", List.of("WHATSAPP_INBOX/"));
        FileServiceImpl svc = new FileServiceImpl(s3, mock(UserToFileRepository.class), real, signer);
        ReflectionTestUtils.setField(svc, "signedLinkPrefixes", List.of("WHATSAPP_INBOX/"));
        String key = "WHATSAPP_INBOX/inst/a b%.pdf";
        when(signer.canSign(key)).thenReturn(true);
        when(signer.signedUrl(org.mockito.ArgumentMatchers.eq(key), any())).thenReturn("https://cdn/signed");

        String stored = "https://cdn.example.net/WHATSAPP_INBOX/inst/a%20b%25.pdf";
        String old = "https://cdn.example.net/WHATSAPP_INBOX/inst/a%20b%25.pdf?Expires=1&Signature=x&Key-Pair-Id=k";
        String other = "https://cdn.example.net/COURSES/x.png";
        String foreign = "https://evil.example.com/WHATSAPP_INBOX/inst/a%20b%25.pdf";
        var out = svc.signStoredCdnLinks(java.util.Arrays.asList(stored, old, other, foreign, null), 99);

        assertEquals("https://cdn/signed", out.get(stored));
        assertEquals("https://cdn/signed", out.get(old));
        assertEquals(other, out.get(other));
        assertEquals(foreign, out.get(foreign));
        assertEquals(4, out.size());
    }
}
