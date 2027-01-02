package vacademy.io.media_service.security;

import org.junit.jupiter.api.Test;
import vacademy.io.media_service.entity.PrivateMediaAccess;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy.Caller;
import vacademy.io.media_service.security.PrivateMediaAccessPolicy.Reason;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PrivateMediaAccessPolicyTest {

    private static final String A = "11111111-1111-1111-1111-111111111111";
    private static final String B = "22222222-2222-2222-2222-222222222222";

    private static Caller caller(String id, Map<String, Set<String>> roles) {
        return new Caller(id, false, roles);
    }

    private static PrivateMediaAccess grant(String key, String institute, String owner, String audience) {
        return new PrivateMediaAccess("g-" + key.hashCode(), key, institute, owner, audience, "TEST");
    }

    @Test
    void instituteKeyNeedsAnyRoleInThatInstitute() {
        String key = A + "/STUDENTS/x.png";
        assertEquals(Reason.INSTITUTE, PrivateMediaAccessPolicy.decide(key, caller("u", Map.of(A, Set.of("STUDENT"))), List.of()));
        assertEquals(Reason.NO_INSTITUTE_ROLE, PrivateMediaAccessPolicy.decide(key, caller("u", Map.of(B, Set.of("ADMIN"))), List.of()));
        assertEquals(Reason.INSTITUTE, PrivateMediaAccessPolicy.decide("SUPPORT_ATTACHMENT/" + A + "/x.png",
                caller("u", Map.of(A, Set.of("ADMIN"))), List.of()));
    }

    @Test
    void grantedKeyOpensForOwnerAndStaff() {
        String key = "CUSTOM_FIELD/PUBLIC_UPLOAD/x.png";
        List<PrivateMediaAccess> grants = List.of(grant(key, A, "learner-1", PrivateMediaAccess.AUDIENCE_STAFF));
        assertEquals(Reason.OWNER, PrivateMediaAccessPolicy.decide(key, caller("learner-1", Map.of()), grants));
        assertEquals(Reason.GRANT, PrivateMediaAccessPolicy.decide(key, caller("staff", Map.of(A, Set.of("TEACHER"))), grants));
        assertEquals(Reason.NO_GRANT, PrivateMediaAccessPolicy.decide(key, caller("learner-2", Map.of(A, Set.of("STUDENT"))), grants));
        assertEquals(Reason.NO_GRANT, PrivateMediaAccessPolicy.decide(key, caller("parent", Map.of(A, Set.of("PARENT"))), grants));
        assertEquals(Reason.NO_GRANT, PrivateMediaAccessPolicy.decide(key, caller("staff-b", Map.of(B, Set.of("ADMIN"))), grants));
        assertEquals(Reason.NO_GRANT, PrivateMediaAccessPolicy.decide(key, caller("staff", Map.of(A, Set.of("ADMIN"))), List.of()));
    }

    @Test
    void membersGrantOpensForLearnersOfTheInstitute() {
        String key = "DOUBT_RESOLUTION/IMAGES/x.png";
        List<PrivateMediaAccess> grants = List.of(grant(key, A, "asker", PrivateMediaAccess.AUDIENCE_MEMBERS));
        assertEquals(Reason.GRANT, PrivateMediaAccessPolicy.decide(key, caller("learner", Map.of(A, Set.of("STUDENT"))), grants));
        assertEquals(Reason.NO_GRANT, PrivateMediaAccessPolicy.decide(key, caller("learner", Map.of(B, Set.of("STUDENT"))), grants));
    }

    @Test
    void grantForAnotherKeyIsIgnored() {
        String key = "CHATBOT_IMAGES/LEARNER/x.png";
        List<PrivateMediaAccess> grants = List.of(grant("CHATBOT_IMAGES/LEARNER/other.png", A, "u", "STAFF"));
        assertEquals(Reason.NO_GRANT, PrivateMediaAccessPolicy.decide(key, caller("u", Map.of(A, Set.of("ADMIN"))), grants));
    }

    @Test
    void superAdminReadsAnythingButReservedFolders() {
        Caller admin = new Caller("root", true, Map.of());
        assertEquals(Reason.SUPER_ADMIN, PrivateMediaAccessPolicy.decide("CHATBOT_IMAGES/LEARNER/x.png", admin, List.of()));
        assertEquals(Reason.RESERVED, PrivateMediaAccessPolicy.decide("eval-api/k/x.pdf", admin, List.of()));
    }

    @Test
    void noCallerIsRefused() {
        assertEquals(Reason.NOT_SIGNED_IN, PrivateMediaAccessPolicy.decide(A + "/x/y.png", null, List.of()));
        assertEquals(Reason.NOT_SIGNED_IN, PrivateMediaAccessPolicy.decide(A + "/x/y.png", caller(" ", Map.of(A, Set.of("ADMIN"))), List.of()));
    }
}
