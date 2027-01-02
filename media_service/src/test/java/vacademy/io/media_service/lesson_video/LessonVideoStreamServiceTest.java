package vacademy.io.media_service.lesson_video;

import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.ObjectMetadata;
import com.amazonaws.services.s3.model.PutObjectRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.service.CloudFrontSignerService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LessonVideoStreamServiceTest {

    private static final String DEMO = "6b600940-2134-40ec-93ed-b61e403c5a87";

    private final LessonVideoStreamRepository repo = mock(LessonVideoStreamRepository.class);
    private final VideoPackager packager = mock(VideoPackager.class);
    private final CloudFrontSignerService signer = mock(CloudFrontSignerService.class);
    private final AmazonS3 s3 = mock(AmazonS3.class);
    private LessonVideoStreamService service;
    private FileMetadata video;

    @BeforeEach
    void setUp() {
        service = new LessonVideoStreamService(repo, packager, signer, s3, "main", DEMO, 1000, "secret");
        when(signer.canSign(anyString())).thenReturn(true);
        when(signer.signedUrl(anyString(), any())).thenAnswer(i -> "https://cdn/" + i.getArgument(0) + "?sig");
        when(s3.getObjectMetadata(anyString(), anyString())).thenReturn(new ObjectMetadata());
        video = new FileMetadata("n", "video/mp4", "PRIVATE_UPLOAD/LESSON/x/ADMIN/u.mp4", "x", "ADMIN");
        video.setId("f1");
    }

    private LessonVideoStream prepared() throws Exception {
        when(packager.canPackage(any(), any())).thenReturn(true);
        doAnswer(i -> {
            Path folder = i.getArgument(1);
            Files.writeString(folder.resolve("s00000.ts"), "locked");
            Files.writeString(folder.resolve("index.m3u8"),
                    "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"KEYURI\",IV=0x1\n#EXTINF:5,\ns00000.ts\n#EXT-X-ENDLIST\n");
            return null;
        }).when(packager).cut(any(), any(), any(), any());
        LessonVideoStream s = new LessonVideoStream();
        s.setFileId("f1");
        service.prepare(s, video.getKey(), "https://link");
        when(repo.findById("f1")).thenReturn(Optional.of(s));
        return s;
    }

    @Test
    void readyVideoPlaysFromSignedPiecesWithTheKeyBehindThePass() throws Exception {
        LessonVideoStream s = prepared();
        assertEquals(LessonVideoStream.READY, s.getStatus());
        verify(s3).putObject(any(PutObjectRequest.class));
        String pass = service.passFor(video, List.of(DEMO), () -> fail("no link needed")).orElseThrow();
        String list = service.playlist(pass).orElseThrow();
        assertTrue(list.contains("URI=\"key?t=" + pass + "\""));
        assertTrue(list.contains("https://cdn/" + s.getFolder() + "s00000.ts?sig"));
        assertFalse(list.contains(s.getContentKey()));
        assertEquals(16, service.key(pass).orElseThrow().length);
    }

    @Test
    void changedOrExpiredPassOpensNothing() throws Exception {
        prepared();
        String pass = service.passFor(video, List.of(DEMO), () -> "").orElseThrow();
        assertTrue(service.key(pass.replace("f1.", "f2.")).isEmpty());
        assertTrue(service.key(pass + "x").isEmpty());
        assertTrue(service.playlist("junk").isEmpty());
        LessonVideoToken t = new LessonVideoToken("secret");
        assertEquals("f1", t.fileIdOf(t.issue("f1", 100, 50), 150));
        assertNull(t.fileIdOf(t.issue("f1", 100, 50), 151));
        assertNull(new LessonVideoToken("other").fileIdOf(t.issue("f1", 100, 50), 100));
    }

    @Test
    void otherInstitutesAndSharedVideosKeepTheOrdinaryLink() {
        assertTrue(service.passFor(video, List.of("someone-else"), () -> fail()).isEmpty());
        video.setSource("CONTENT_LIBRARY");
        assertTrue(service.passFor(video, List.of(DEMO), () -> fail()).isEmpty());
        verifyNoInteractions(repo);
    }

    @Test
    void forEveryoneMeansUploadedVideosAndRecordingsOnlyForListedInstitutes() {
        LessonVideoStream ready = new LessonVideoStream();
        ready.setStatus(LessonVideoStream.READY);
        when(repo.findById("f1")).thenReturn(Optional.of(ready));
        LessonVideoStreamService all = new LessonVideoStreamService(repo, packager, signer, s3, "main", "*," + DEMO, 1000, "secret");
        assertTrue(all.passFor(video, List.of("any"), () -> "").isPresent());
        video.setKey("BBB_RECORDING/m/u.mp4");
        assertTrue(all.passFor(video, List.of("any"), () -> "").isEmpty());
        assertTrue(all.passFor(video, List.of(DEMO), () -> "").isPresent());
    }

    @Test
    void formatsThatNeedConvertingStayFiles() throws Exception {
        when(packager.canPackage(any(), any())).thenReturn(false);
        LessonVideoStream s = new LessonVideoStream();
        service.prepare(s, "k", "l");
        assertEquals(LessonVideoStream.UNSUPPORTED, s.getStatus());
        assertFalse(LessonVideoStreamService.needsPreparing(s));
        assertTrue(VideoPackager.playable("  Stream #0:0[0x1](und): Video: h264 (High) (avc1)\n  Stream #0:1[0x2](und): Audio: aac (LC)"));
        assertTrue(VideoPackager.playable("Stream #0:0: Video: h264 (High)"));
        assertFalse(VideoPackager.playable("Stream #0:0: Video: vp9\nStream #0:1: Audio: opus"));
        assertFalse(VideoPackager.playable("Stream #0:0(und): Video: hevc (Main)"));
    }

    @Test
    void triesAgainOnlyAfterAWhileAndNotForever() {
        LessonVideoStream s = new LessonVideoStream();
        s.setStatus(LessonVideoStream.FAILED);
        s.setAttempts(1);
        s.setUpdatedAt(LocalDateTime.now());
        assertFalse(LessonVideoStreamService.needsPreparing(s));
        s.setUpdatedAt(LocalDateTime.now().minusHours(1));
        assertTrue(LessonVideoStreamService.needsPreparing(s));
        s.setAttempts(3);
        assertFalse(LessonVideoStreamService.needsPreparing(s));
    }
}
