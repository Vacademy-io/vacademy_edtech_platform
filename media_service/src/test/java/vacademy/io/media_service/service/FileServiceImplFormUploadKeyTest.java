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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Public form uploads are stored in a folder named after the form the link was issued for. */
class FileServiceImplFormUploadKeyTest {

    private AmazonS3 s3;
    private FileMetadataRepository repo;
    private FileServiceImpl service;

    @BeforeEach
    void setUp() throws Exception {
        s3 = mock(AmazonS3.class);
        repo = mock(FileMetadataRepository.class);
        service = new FileServiceImpl(s3, mock(UserToFileRepository.class), mock(CdnUrlService.class),
                mock(CloudFrontSignerService.class));
        ReflectionTestUtils.setField(service, "fileMetadataRepository", repo);
        ReflectionTestUtils.setField(service, "bucketName", "main");
        when(s3.generatePresignedUrl(any(GeneratePresignedUrlRequest.class)))
                .thenReturn(new URL("https://main.s3.amazonaws.com/presigned"));
    }

    private FileMetadata saved() {
        ArgumentCaptor<FileMetadata> fm = ArgumentCaptor.forClass(FileMetadata.class);
        verify(repo).save(fm.capture());
        return fm.getValue();
    }

    @Test
    void formUploadKeyCarriesTheFormFolder() {
        service.getPublicPreSignedUrl("a.pdf", "application/pdf", "CUSTOM_FIELD", "PUBLIC_UPLOAD", "aud1");
        FileMetadata fm = saved();
        assertTrue(fm.getKey().startsWith("CUSTOM_FIELD/PUBLIC_UPLOAD/form-aud1/"), fm.getKey());
        assertEquals("PUBLIC_UPLOAD", fm.getSourceId());
        assertEquals("CUSTOM_FIELD", fm.getSource());
    }

    @Test
    void uploadWithoutFormKeepsTheOldKeyShape() {
        service.getPublicPreSignedUrl("a.pdf", "application/pdf", "CUSTOM_FIELD", "PUBLIC_UPLOAD");
        FileMetadata fm = saved();
        assertTrue(fm.getKey().startsWith("CUSTOM_FIELD/PUBLIC_UPLOAD/"), fm.getKey());
        assertFalse(fm.getKey().contains("/form-"), fm.getKey());
    }

    private static final String FORM = "1b2c3d4e-0000-4000-8000-000000000001";

    private String presignedKey() {
        ArgumentCaptor<GeneratePresignedUrlRequest> req = ArgumentCaptor.forClass(GeneratePresignedUrlRequest.class);
        verify(s3).generatePresignedUrl(req.capture());
        return req.getValue().getKey();
    }

    @Test
    void shortNameIsKeptWhole() {
        service.getPublicPreSignedUrl("cv.pdf", "application/pdf", "CUSTOM_FIELD", "PUBLIC_UPLOAD", FORM);
        FileMetadata fm = saved();
        assertTrue(fm.getKey().endsWith("-cv.pdf"), fm.getKey());
        assertEquals(fm.getKey(), presignedKey());
    }

    @Test
    void longNameIsShortenedSoTheKeyFitsItsColumn() {
        String name = "n".repeat(170) + ".pdf"; // fits without a form folder, not with one
        service.getPublicPreSignedUrl(name, "application/pdf", "CUSTOM_FIELD", "PUBLIC_UPLOAD", FORM);
        FileMetadata fm = saved();
        assertEquals(FileServiceImpl.MAX_KEY_LENGTH, fm.getKey().length(), fm.getKey());
        assertTrue(fm.getKey().startsWith("CUSTOM_FIELD/PUBLIC_UPLOAD/form-" + FORM + "/"), fm.getKey());
        assertTrue(fm.getKey().endsWith("nnn.pdf"), fm.getKey());
        assertEquals(name, fm.getFileName());
        assertEquals(fm.getKey(), presignedKey());
    }

    @Test
    void signedInUploadKeyFitsItsColumnToo() {
        service.getPreSignedUrl("d".repeat(300) + ".docx", "application/msword", "inst-1", "STUDENTS");
        FileMetadata fm = saved();
        assertTrue(fm.getKey().length() <= FileServiceImpl.MAX_KEY_LENGTH, fm.getKey());
        assertTrue(fm.getKey().startsWith("inst-1/STUDENTS/"), fm.getKey());
        assertTrue(fm.getKey().endsWith(".docx"), fm.getKey());
    }

    @Test
    void fitFileNameKeepsTheExtensionAndWholeCharacters() {
        assertEquals("abc.pdf", FileServiceImpl.fitFileName("abc.pdf", 7));
        assertEquals("ab.pdf", FileServiceImpl.fitFileName("abcdef.pdf", 6));
        assertEquals("abcd", FileServiceImpl.fitFileName("abcdefgh", 4));
        assertEquals("abcd", FileServiceImpl.fitFileName("abcd.verylongextension_x", 4));
        assertEquals(".pdf", FileServiceImpl.fitFileName("\uD83D\uDE00.pdf", 5));
        assertEquals("a.pdf", FileServiceImpl.fitFileName("a\uD83D\uDE00b.pdf", 6));
        assertEquals("abc", FileServiceImpl.fitFileName("abc", 0));
        assertNull(FileServiceImpl.fitFileName(null, 10));
    }
}
