package vacademy.io.media_service.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.media_service.entity.FileMetadata;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.repository.PrivateMediaAccessRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PersonFileCheckTest {

    private static final String INST = "11111111-1111-1111-1111-111111111111";
    private static final String OTHER = "22222222-2222-2222-2222-222222222222";

    private PrivateMediaAccessRepository repo;
    private PersonFileCheck check;
    private PersonFileCheck.Owners owners;
    private boolean lookupWorks;

    @BeforeEach
    void setUp() {
        repo = mock(PrivateMediaAccessRepository.class);
        when(repo.findByObjectKeyIn(any())).thenReturn(List.of());
        check = new PersonFileCheck("log", "ASSIGNMENT,CHECKED_ASSIGNMENT,GOOGLE_MEET_RECORDING,ZOOM_RECORDING,BBB_RECORDING,WHATSAPP_INBOX", repo);
        owners = PersonFileCheck.Owners.of(Map.of());
        lookupWorks = true;
        check.setOwnerSource(id -> lookupWorks ? Optional.of(owners) : Optional.empty());
    }

    private static FileMetadata file(String source, String sourceId) {
        FileMetadata f = new FileMetadata("a.pdf", "application/pdf", source + "/" + sourceId + "/a.pdf", source, sourceId);
        f.setId("33333333-3333-3333-3333-333333333333");
        return f;
    }

    private static PrivateMediaAccessPolicy.Caller caller(String userId, String institute, String role) {
        return new PrivateMediaAccessPolicy.Caller(userId, false,
                institute == null ? Map.of() : Map.of(institute, Set.of(role)));
    }

    @Test
    void submissionIsReadableByItsLearnerAndTheirStaffOnly() {
        owners = PersonFileCheck.Owners.of(Map.of("ownerUserIds", Set.of("learner-1"), "ownerInstituteIds", Set.of(INST)));
        FileMetadata f = file("ASSIGNMENT", "slide-1");

        assertNull(check.refusal(f, caller("learner-1", INST, "STUDENT")));
        assertNull(check.refusal(f, caller("teacher", INST, "TEACHER")));
        assertEquals("not_owner", check.refusal(f, caller("learner-2", INST, "STUDENT")));
        assertEquals("not_owner", check.refusal(f, caller("teacher-x", OTHER, "ADMIN")));
    }

    @Test
    void theUploaderMayReadAFileNotYetSubmitted() {
        PrivateMediaAccess row = new PrivateMediaAccess("r", "ASSIGNMENT/slide-1/a.pdf", INST, "learner-1", "MEMBERS", "UPLOAD");
        when(repo.findByObjectKeyIn(any())).thenReturn(List.of(row));
        FileMetadata f = file("ASSIGNMENT", "slide-1");

        assertNull(check.refusal(f, caller("learner-1", INST, "STUDENT")));
        assertEquals("not_referenced", check.refusal(f, caller("learner-2", INST, "STUDENT")));
    }

    @Test
    void recordingIsReadableByMembersOfTheClassInstitute() {
        owners = PersonFileCheck.Owners.of(Map.of("sessionInstituteIds", Set.of(INST)));
        FileMetadata f = file("BBB_RECORDING", "meeting-1");

        assertNull(check.refusal(f, caller("learner", INST, "STUDENT")));
        assertEquals("not_owner", check.refusal(f, caller("learner", OTHER, "STUDENT")));
        assertEquals("not_signed_in", check.refusal(f, null));
    }

    @Test
    void inboxAttachmentIsForStaffOfItsInstitute() {
        FileMetadata f = file("WHATSAPP_INBOX", INST);
        assertNull(check.refusal(f, caller("staff", INST, "ADMIN")));
        assertEquals("not_staff", check.refusal(f, caller("learner", INST, "STUDENT")));
    }

    @Test
    void aFailedLookupIsNeverRefused() {
        lookupWorks = false;
        PersonFileCheck enforcing = new PersonFileCheck("enforce", "ASSIGNMENT", repo);
        enforcing.setOwnerSource(id -> Optional.empty());
        FileMetadata f = file("ASSIGNMENT", "slide-1");
        assertEquals("lookup_failed", enforcing.refusal(f, caller("learner", INST, "STUDENT")));
    }

    @Test
    void otherSourcesAreNotCovered() {
        assertFalse(check.covers(file("COURSES", INST)));
        assertTrue(check.covers(file("ZOOM_RECORDING", "x")));
    }
}
