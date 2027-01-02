package vacademy.io.media_service.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.amazonaws.services.s3.model.AmazonS3Exception;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.media_service.service.FileService;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The upload route for other services. A stored file is answered with its address; when the upload
 * fails the caller gets a plain message and the cause stays in the log.
 */
class InternalFileControllerTest {

    private static final String ROUTE = "/media-service/internal/upload-file";
    private static final String PLAIN = "Error uploading file. Please try again.";

    private final MockMultipartFile file =
            new MockMultipartFile("file", "notes.pdf", "application/pdf", new byte[]{1, 2, 3});
    private final Logger logger = (Logger) LoggerFactory.getLogger(InternalFileController.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private FileService fileService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        fileService = mock(FileService.class);
        InternalFileController controller = new InternalFileController();
        ReflectionTestUtils.setField(controller, "fileService", fileService);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
    }

    @Test
    void aStoredFileIsAnsweredWithItsAddress() throws Exception {
        doReturn("https://files.example.com/SERVICE_UPLOAD/notes.pdf").when(fileService).uploadFile(any());

        mvc.perform(multipart(HttpMethod.PUT, ROUTE).file(file))
                .andExpect(status().isOk())
                .andExpect(content().string("https://files.example.com/SERVICE_UPLOAD/notes.pdf"));

        assertTrue(logs.list.isEmpty());
    }

    @Test
    void aFailedUploadGetsThePlainMessageAndTheCauseStaysInTheLog() throws Exception {
        AmazonS3Exception storage = new AmazonS3Exception("Access Denied");
        storage.setServiceName("S3");
        storage.setStatusCode(403);
        storage.setErrorCode("AccessDenied");
        storage.setRequestId("4C1BEXAMPLE");

        for (Exception failure : List.of(
                storage,
                new IllegalStateException("Unable to verify integrity of data upload."
                        + " (bucketName: example-bucket, key: SERVICE_UPLOAD/9f1c_notes.pdf)"),
                new IllegalStateException("could not execute statement [ERROR: null value in column"
                        + " \"file_name\" of relation \"file_metadata\" violates not-null constraint]"),
                new IOException("/tmp/upload_7.tmp (No such file or directory)"))) {
            logs.list.clear();
            doThrow(failure).when(fileService).uploadFile(any());

            mvc.perform(multipart(HttpMethod.PUT, ROUTE).file(file))
                    .andExpect(status().isInternalServerError())
                    .andExpect(content().string(PLAIN));

            assertEquals(1, logs.list.size());
            ILoggingEvent line = logs.list.get(0);
            assertEquals(Level.ERROR, line.getLevel());
            assertTrue(line.getFormattedMessage().contains(failure.toString()), line.getFormattedMessage());
        }
    }
}
