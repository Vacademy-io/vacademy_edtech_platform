package vacademy.io.media_service.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrivateMediaKeyTest {

    private static final String BUCKET = "main-media";
    private static final String INST = "5ad8a70e-150f-4f99-afb6-01e2022da032";

    @Test
    void readsKeyFromEveryBucketLinkForm() {
        assertEquals("CUSTOM_FIELD/PUBLIC_UPLOAD/a-b (2).pdf",
                PrivateMediaKey.keyOf("https://main-media.s3.amazonaws.com/CUSTOM_FIELD/PUBLIC_UPLOAD/a-b%20%282%29.pdf", BUCKET));
        assertEquals("CHATBOT_IMAGES/LEARNER/x.png",
                PrivateMediaKey.keyOf("https://main-media.s3.ap-south-1.amazonaws.com/CHATBOT_IMAGES/LEARNER/x.png?X-Amz-Date=1#frag", BUCKET));
        assertEquals("k/x.png", PrivateMediaKey.keyOf("https://main-media.s3-ap-south-1.amazonaws.com/k/x.png", BUCKET));
        assertEquals("k/x.png", PrivateMediaKey.keyOf("https://s3.ap-south-1.amazonaws.com/main-media/k/x.png", BUCKET));
        assertEquals("k/a+b.png", PrivateMediaKey.keyOf("HTTPS://MAIN-MEDIA.S3.AMAZONAWS.COM/k/a+b.png", BUCKET));
        assertEquals("k/x.png", PrivateMediaKey.keyOf("  /k/x.png ", BUCKET));
    }

    @Test
    void otherHostsAreNotBucketLinks() {
        assertNull(PrivateMediaKey.keyOf("https://main-media-public.s3.amazonaws.com/k/x.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://cdn.example.com/k/x.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://main-media.s3.amazonaws.com.example.com/k/x.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://user@main-media.s3.amazonaws.com/k/x.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://s3.amazonaws.com/other-bucket/k/x.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("ftp://main-media.s3.amazonaws.com/k/x.png", BUCKET));
        assertFalse(PrivateMediaKey.isBucketLink("https://cdn.example.com/k/x.png", BUCKET));
        assertTrue(PrivateMediaKey.isBucketLink("https://main-media.s3.amazonaws.com/k/x.png", BUCKET));
    }

    @Test
    void refusesKeysThatCannotBeObjects() {
        assertNull(PrivateMediaKey.keyOf("https://main-media.s3.amazonaws.com/", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://main-media.s3.amazonaws.com/a/../b.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://main-media.s3.amazonaws.com/a/%2e%2e/b.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://main-media.s3.amazonaws.com/a/%0Ab.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("https://main-media.s3.amazonaws.com/a/%zz.png", BUCKET));
        assertNull(PrivateMediaKey.keyOf("folder/", BUCKET));
        assertNull(PrivateMediaKey.keyOf(null, BUCKET));
        assertNull(PrivateMediaKey.keyOf("k/x.png", ""));
    }

    @Test
    void readsInstituteFromKey() {
        assertEquals(INST, PrivateMediaKey.instituteOf(INST + "/STUDENTS/x.png"));
        assertEquals(INST, PrivateMediaKey.instituteOf(INST.toUpperCase() + "/x.png"));
        assertEquals(INST, PrivateMediaKey.instituteOf("SUPPORT_ATTACHMENT/" + INST + "/x.png"));
        assertNull(PrivateMediaKey.instituteOf("CHAT_MESSAGE/" + INST + "/x.png"));
        assertNull(PrivateMediaKey.instituteOf("CUSTOM_FIELD/PUBLIC_UPLOAD/x.png"));
        assertNull(PrivateMediaKey.instituteOf(INST));
        assertNull(PrivateMediaKey.instituteOf("not-a-uuid/x.png"));
    }
}
