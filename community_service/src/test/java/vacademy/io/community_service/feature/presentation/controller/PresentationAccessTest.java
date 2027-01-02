package vacademy.io.community_service.feature.presentation.controller;

import org.junit.jupiter.api.Test;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PresentationAccessTest {

    private static CustomUserDetails user(String... roles) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1@example.com");
        dto.setAuthorities(List.of(roles));
        return new CustomUserDetails(dto);
    }

    @Test
    void staffOfTheSameInstituteMayGoOn() {
        assertNull(PresentationAccess.reason(user("TEACHER"), "INST_1", "INST_1"));
        assertNull(PresentationAccess.reason(user("ADMIN"), null, "INST_1"));
    }

    @Test
    void othersMayNot() {
        assertEquals("not_signed_in", PresentationAccess.reason(null, "INST_1", "INST_1"));
        assertEquals("not_staff", PresentationAccess.reason(user("STUDENT"), "INST_1", "INST_1"));
        assertEquals("not_staff", PresentationAccess.reason(user(), "INST_1", "INST_1"));
        assertEquals("another_institute", PresentationAccess.reason(user("ADMIN"), "INST_2", "INST_1"));
    }
}
