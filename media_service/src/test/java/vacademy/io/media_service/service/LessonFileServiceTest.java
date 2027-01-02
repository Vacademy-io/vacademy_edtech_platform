package vacademy.io.media_service.service;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.CopyObjectRequest;
import com.amazonaws.services.s3.model.ObjectMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.FileMetadataRepository;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;
import vacademy.io.media_service.security.PrivateMediaKey;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LessonFileServiceTest {

    private static final String INST = "0a1b2c3d-0000-4000-8000-000000000001";
    private static final String KEY = INST + "/PDF_DOCUMENTS/u-notes.pdf";
    private static final String MOVED = LessonFileService.PREFIX + KEY;

    private final AmazonS3 s3 = mock(AmazonS3.class);
    private final FileMetadataRepository files = mock(FileMetadataRepository.class);
    private final PrivateMediaAccessRepository rows = mock(PrivateMediaAccessRepository.class);
    private final CdnUrlService cdn = mock(CdnUrlService.class);
    private final CloudFrontSignerService signer = mock(CloudFrontSignerService.class);
    private LessonFileService service;

    @BeforeEach
    void setUp() {
        service = new LessonFileService(s3, files, rows, cdn, signer, "main", "public");
        when(signer.canSign(anyString())).thenReturn(true);
        when(s3.doesObjectExist("main", KEY)).thenReturn(true);
        when(s3.getObjectMetadata(anyString(), anyString())).thenAnswer(i -> size(10));
        when(rows.findByObjectKeyIn(any())).thenReturn(List.of());
    }

    private static ObjectMetadata size(long n) {
        ObjectMetadata m = new ObjectMetadata();
        m.setContentLength(n);
        return m;
    }

    private FileMetadata file(String key, String type) {
        FileMetadata f = new FileMetadata("n", type, key, INST, "PDF_DOCUMENTS");
        f.setId("f1");
        when(files.findById("f1")).thenReturn(Optional.of(f));
        return f;
    }

    @Test
    void copiesThenPointsTheSameFileIdAtTheCopyAndKeepsTheOriginal() {
        FileMetadata f = file(KEY, "application/pdf");
        assertEquals("protected", service.protect(List.of("f1")).get("f1"));
        assertEquals(MOVED, f.getKey());
        ArgumentCaptor<CopyObjectRequest> copy = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(s3).copyObject(copy.capture());
        assertEquals("main", copy.getValue().getDestinationBucketName());
        verify(s3, never()).deleteObject(anyString(), anyString());
        assertEquals("already", service.protect(List.of("f1")).get("f1"));
    }

    @Test
    void movesNothingOnAServerThatCannotSignLinks() {
        FileMetadata f = file(KEY, "application/pdf");
        when(signer.canSign(anyString())).thenReturn(false);
        assertTrue(service.protect(List.of("f1")).isEmpty());
        assertEquals(KEY, f.getKey());
        verifyNoInteractions(s3);
    }

    @Test
    void putsFilesBackOnlyWhereThereIsNoCdn() {
        FileMetadata f = file(MOVED, "application/pdf");
        when(files.findTop200ByKeyStartingWith(LessonFileService.PREFIX)).thenReturn(List.of(f), List.of());
        when(cdn.isCdnEnabled()).thenReturn(true);
        service.restoreWhereLinksCannotBeSigned();
        assertEquals(MOVED, f.getKey());
        when(cdn.isCdnEnabled()).thenReturn(false);
        when(signer.canSign(anyString())).thenReturn(false);
        service.restoreWhereLinksCannotBeSigned();
        assertEquals(KEY, f.getKey());
    }

    @Test
    void restorePutsTheOldKeyBack() {
        FileMetadata f = file(MOVED, "application/pdf");
        assertEquals("restored", service.restore(List.of("f1")).get("f1"));
        assertEquals(KEY, f.getKey());
    }

    @Test
    void takesTheFileFromThePublicBucketWhenItIsOnlyThere() {
        file(KEY, "application/pdf");
        when(s3.doesObjectExist("main", KEY)).thenReturn(false);
        when(s3.doesObjectExist("public", KEY)).thenReturn(true);
        assertEquals("protected", service.protect(List.of("f1")).get("f1"));
    }

    @Test
    void aShortCopyLeavesTheRecordAlone() {
        FileMetadata f = file(KEY, "application/pdf");
        when(s3.getObjectMetadata("main", MOVED)).thenReturn(size(3));
        assertEquals("failed", service.protect(List.of("f1")).get("f1"));
        assertEquals(KEY, f.getKey());
        verify(files, never()).save(any());
    }

    @Test
    void picturesStayOpenAndPrivateFoldersAreLeftAlone() {
        file(INST + "/ADMIN/u-cover.png", "image/png");
        assertEquals("skipped", service.protect(List.of("f1")).get("f1"));
        FileMetadata shared = new FileMetadata("n", "video/mp4", "CONTENT_LIBRARY/CONTENT_LIBRARY/u.mp4",
                "CONTENT_LIBRARY", "CONTENT_LIBRARY");
        when(files.findById("lib")).thenReturn(Optional.of(shared));
        assertEquals("skipped", service.protect(List.of("lib")).get("lib"));
        file("BBB_RECORDING/x/u-class.mp4", "video/mp4");
        when(cdn.isRoutedToPrivateOrigin("BBB_RECORDING/x/u-class.mp4")).thenReturn(true);
        assertEquals("skipped", service.protect(List.of("f1")).get("f1"));
        verify(s3, never()).copyObject(any(CopyObjectRequest.class));
    }

    @Test
    void whoMayOpenItTravelsWithTheFile() {
        file(KEY, "application/pdf");
        when(rows.findByObjectKeyIn(List.of(KEY)))
                .thenReturn(List.of(new PrivateMediaAccess("r", KEY, INST, "u1", "MEMBERS", "UPLOAD")));
        service.protect(List.of("f1"));
        verify(rows).saveAll(argThat((Iterable<PrivateMediaAccess> it) ->
                it.iterator().next().getObjectKey().equals(MOVED)));
        assertEquals(INST, PrivateMediaKey.instituteOf(MOVED));
    }

    @Test
    void unknownAndMissingFilesAreReported() {
        assertEquals("not_found", service.protect(List.of("nope")).get("nope"));
        file(KEY, "application/pdf");
        when(s3.doesObjectExist("main", KEY)).thenReturn(false);
        assertEquals("missing", service.protect(List.of("f1")).get("f1"));
    }
}
