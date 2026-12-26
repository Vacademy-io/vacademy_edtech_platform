package vacademy.io.media_service.security;

import org.junit.jupiter.api.Test;
import vacademy.io.media_service.entity.FileMetadata;

import static org.junit.jupiter.api.Assertions.*;

class MediaPublicCopyGuardTest {

    private static FileMetadata file(String source, String sourceId) {
        FileMetadata f = new FileMetadata("a.pdf", "application/pdf", source + "/" + sourceId + "/k-a.pdf", source, sourceId);
        f.setId("f1");
        return f;
    }

    @Test
    void logModeAlwaysAllows() {
        MediaPublicCopyGuard g = new MediaPublicCopyGuard("log", "", "ASSIGNMENT");
        assertTrue(g.allowCopy(file("inst", "ASSIGNMENT"), true));
        assertTrue(g.allowCopy(file("inst", "COURSES"), false));
    }

    @Test
    void enforceRefusesAnonymousUnlessSourceIsListedPublic() {
        MediaPublicCopyGuard g = new MediaPublicCopyGuard("enforce", "COURSES, institute_logo", "");
        assertFalse(g.allowCopy(file("inst", "STUDENT_DOCS"), false));
        assertTrue(g.allowCopy(file("inst", "courses"), false));
        assertTrue(g.allowCopy(file("INSTITUTE_LOGO", "inst"), false));
        assertTrue(g.allowCopy(file("inst", "STUDENT_DOCS"), true));
    }

    @Test
    void enforceRefusesPrivateSourcesForEveryone() {
        MediaPublicCopyGuard g = new MediaPublicCopyGuard("enforce", "ASSIGNMENT", "ASSIGNMENT,ID_DOCUMENT");
        assertFalse(g.allowCopy(file("inst", "ASSIGNMENT"), true));
        assertFalse(g.allowCopy(file("ID_DOCUMENT", "u1"), false));
    }
}
