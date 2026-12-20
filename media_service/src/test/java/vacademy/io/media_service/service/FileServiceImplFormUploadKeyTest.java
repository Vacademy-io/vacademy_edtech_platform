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
}
