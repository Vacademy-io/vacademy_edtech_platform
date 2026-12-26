package vacademy.io.media_service.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MediaErrorTextTest {

    @Test
    void ourOwnMessagesPassThrough() {
        for (String message : new String[]{"File Not Found",
                "File not found: 33333333-3333-3333-3333-333333333333",
                "You do not have access to this file", "You can only access your own files",
                "This source is reserved", "Please sign in to upload or convert files",
                "Too many uploads from this network. Please try again later.",
                "Short code already exists: k7m2px", "Short link is not active: k7m2px",
                "Short link not found for source: PACKAGE_SESSION, sourceId: 42",
                "Short links can only point to this institute's own sites",
                "Uploaded file not found for fileId: f1", "Failed to download PDF. Status: 404 NOT_FOUND",
                "At most 200 links per request", "Could not generate URL for file",
                "File metadata is still referenced by other records and cannot be deleted",
                "PPT to PDF conversion failed: the file is password protected",
                "See https://help.example.com/app/guide"}) {
            assertEquals(message, MediaErrorText.of(message));
        }
        assertNull(MediaErrorText.of(null));
    }

    @Test
    void databaseAndJvmTextIsReplaced() {
        for (String message : new String[]{
                // names a table
                "could not execute statement [ERROR: relation \"file_metadata\" does not exist]",
                // names a table and a column
                "JDBC exception executing SQL [select fm1_0.id,fm1_0.file_key from file_metadata fm1_0"
                        + " where fm1_0.id=?] [ERROR: column fm1_0.file_key does not exist]",
                "null value in column \"file_id\" of relation \"user_to_file\" violates not-null constraint",
                // names a class
                "Failed to process question settings Cannot invoke \"String.length()\" because the return value"
                        + " of \"vacademy.io.media_service.dto.QuestionDTO.getText()\" is null",
                "java.lang.IllegalStateException: stream closed",
                "Cannot deserialize value of type `java.util.ArrayList<java.lang.Object>` from Object value",
                // names a place on the server
                "Failed to process question settings /tmp/upload_7.docx (No such file or directory)"}) {
            assertEquals(MediaErrorText.GENERIC, MediaErrorText.of(message), message);
        }
    }

    @Test
    void storageClientTextIsReplaced() {
        for (String message : new String[]{
                "Upload failed: The specified bucket does not exist (Service: S3; Status Code: 404;"
                        + " Error Code: NoSuchBucket; Request ID: 4C1BEXAMPLE; Proxy: null)",
                "Upload failed: Access Denied; Request ID: 4C1BEXAMPLE",
                "com.amazonaws.services.s3.model.AmazonS3Exception: Access Denied",
                "Upload failed: Unable to execute HTTP request: Read timed out",
                // names a storage key
                "Upload failed: Unable to verify integrity of data upload. Client calculated content hash"
                        + " (contentMD5: q1w2 in base 64) didn't match hash (etag: a1b2 in hex)."
                        + " (bucketName: example-bucket, key: COURSE/42/9f1c-deck.pptx)",
                "Could not read s3://example-bucket/COURSE/42/9f1c-deck.pptx",
                "PPT to PDF conversion failed: https://example-bucket.s3.ap-south-1.amazonaws.com"
                        + "/PPT_TO_PDF/inst-1/9f1c-deck.pptx",
                "Failed to download converted PDF: https://files.example.com/COURSE/42/9f1c-deck.pptx"
                        + "?X-Amz-Expires=3600&X-Amz-Signature=abc",
                "Could not open https://files.example.com/COURSE/42/9f1c-deck.pptx?Expires=1&Signature=abc"
                        + "&Key-Pair-Id=K1"}) {
            assertEquals(MediaErrorText.GENERIC, MediaErrorText.of(message), message);
        }
    }

    @Test
    void aRepeatStillSaysAlreadyExists() {
        String driver = "ERROR: duplicate key value violates unique constraint \"short_link_short_name_key\"";
        assertEquals(MediaErrorText.DUPLICATE, MediaErrorText.of("could not execute statement [" + driver + "]"));
        assertEquals(MediaErrorText.DUPLICATE,
                MediaErrorText.ofUnexpected(new RuntimeException("save failed", new SQLException(driver))));
    }

    @Test
    void aSqlCauseIsNeverEchoed() {
        assertEquals(MediaErrorText.GENERIC, MediaErrorText.ofUnexpected(
                new RuntimeException("anything", new SQLException("ERROR: column fm.file_key does not exist"))));
    }

    @Test
    @SuppressWarnings("deprecation")
    void anUnreadableBodyDoesNotNameClasses() {
        assertEquals(MediaErrorText.UNREADABLE, MediaErrorText.ofUnexpected(
                new HttpMessageNotReadableException("JSON parse error: `vacademy.io.media_service.dto.FileDto`")));
    }

    @Test
    void anUnexpectedMessageFollowsTheSameRule() {
        assertEquals("Unsupported question type: ESSAY",
                MediaErrorText.ofUnexpected(new IllegalArgumentException("Unsupported question type: ESSAY")));
        assertEquals(MediaErrorText.GENERIC, MediaErrorText.ofUnexpected(
                new RuntimeException("Could not read s3://example-bucket/COURSE/42/9f1c-deck.pptx")));
        assertNull(MediaErrorText.ofUnexpected(new RuntimeException()));
    }

    /** The first list and the three sentences are the shared rule's; when it changes, change them here too. */
    @Test
    void theListIsTheSharedOne() throws Exception {
        Class<?> shared = Class.forName("vacademy.io.common.core.exception.ClientErrorText");
        for (String list : new String[]{"INTERNAL", "DUPLICATE_KEY"}) {
            Pattern theirs = (Pattern) ReflectionTestUtils.getField(shared, list);
            Pattern ours = (Pattern) ReflectionTestUtils.getField(MediaErrorText.class, list);
            assertEquals(theirs.pattern(), ours.pattern(), list);
            assertEquals(theirs.flags(), ours.flags(), list);
        }
        for (String sentence : new String[]{"GENERIC", "DUPLICATE", "UNREADABLE"}) {
            assertEquals(ReflectionTestUtils.getField(shared, sentence),
                    ReflectionTestUtils.getField(MediaErrorText.class, sentence), sentence);
        }
    }
}
