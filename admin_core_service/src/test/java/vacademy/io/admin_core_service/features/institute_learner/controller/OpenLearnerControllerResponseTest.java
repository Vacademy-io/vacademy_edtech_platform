package vacademy.io.admin_core_service.features.institute_learner.controller;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentDTO;
import vacademy.io.common.auth.dto.UserDTO;

import static org.junit.jupiter.api.Assertions.*;

class OpenLearnerControllerResponseTest {

    private static StudentDTO stored() {
        StudentDTO s = new StudentDTO();
        s.setId("st-1");
        s.setUserId("u1");
        s.setUsername("learner1");
        s.setEmail("a@example.test");
        s.setFullName("Stored Name");
        s.setMobileNumber("9000000000");
        s.setAddressLine("1 Road");
        s.setCity("City");
        s.setPinCode("100001");
        s.setFatherName("F");
        s.setMotherName("M");
        s.setParentsEmail("p@example.test");
        s.setParentsMobileNumber("9111111111");
        s.setParentsToMotherEmail("m@example.test");
        s.setFaceFileId("face-1");
        return s;
    }

    private static UserDTO submitted(String name, String mobile) {
        UserDTO u = new UserDTO();
        u.setEmail("a@example.test");
        u.setFullName(name);
        u.setMobileNumber(mobile);
        return u;
    }

    @Test
    void unreadProfileFieldsAreNeverReturned() {
        StudentDTO out = OpenLearnerController.openResponse(stored(), submitted("Stored Name", "9000000000"),
                "inst-1", new OpenRouteGuard("log"));
        assertNull(out.getAddressLine());
        assertNull(out.getCity());
        assertNull(out.getPinCode());
        assertNull(out.getFatherName());
        assertNull(out.getMotherName());
        assertNull(out.getParentsToMotherEmail());
        assertNull(out.getId());
        assertEquals("u1", out.getUserId());
        assertEquals("learner1", out.getUsername());
    }

    @Test
    void logModeKeepsTheFieldsThePageReads() {
        StudentDTO out = OpenLearnerController.openResponse(stored(), submitted("Other", null),
                "inst-1", new OpenRouteGuard("log"));
        assertEquals("Stored Name", out.getFullName());
        assertEquals("9000000000", out.getMobileNumber());
        assertEquals("face-1", out.getFaceFileId());
        assertEquals("p@example.test", out.getParentsEmail());
    }

    @Test
    void enforceEchoesSubmittedValuesForAnExistingProfile() {
        StudentDTO out = OpenLearnerController.openResponse(stored(), submitted("Typed Name", ""),
                "inst-1", new OpenRouteGuard("enforce"));
        assertEquals("Typed Name", out.getFullName());
        assertNull(out.getMobileNumber());
        assertNull(out.getFaceFileId());
        assertNull(out.getParentsEmail());
        assertNull(out.getParentsMobileNumber());
        assertEquals("u1", out.getUserId());
    }

    @Test
    void enforceLeavesANewLearnersOwnAnswersAlone() {
        StudentDTO fresh = new StudentDTO();
        fresh.setUserId("u2");
        fresh.setEmail("b@example.test");
        fresh.setFullName("New Person");
        fresh.setMobileNumber("9222222222");
        StudentDTO out = OpenLearnerController.openResponse(fresh, submitted("New Person", "9222222222"),
                "inst-1", new OpenRouteGuard("enforce"));
        assertEquals("New Person", out.getFullName());
        assertEquals("9222222222", out.getMobileNumber());
    }
}
