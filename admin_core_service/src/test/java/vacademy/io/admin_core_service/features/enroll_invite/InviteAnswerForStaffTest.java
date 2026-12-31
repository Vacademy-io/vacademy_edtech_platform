package vacademy.io.admin_core_service.features.enroll_invite;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.enroll_invite.controller.EnrollInviteController;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteFormAdminNotificationService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The addresses that are told about new sign-ups are answered to staff of the invite's institute. */
class InviteAnswerForStaffTest {

    private static final String HERE = "inst-1";
    private static final String STORED = "{\"setting\":{\"NOTIFICATION_SETTING\":{\"emails\":[\"team@example.com\"]},"
            + "\"OTHER\":{\"kept\":true}}}";

    private final EnrollInviteController controller = new EnrollInviteController();
    private final CustomUserDetails staff = mock(CustomUserDetails.class);
    private final CustomUserDetails learner = mock(CustomUserDetails.class);

    @BeforeEach
    void setUp() {
        EnrollInviteService invites = mock(EnrollInviteService.class);
        when(invites.findByEnrollInviteId(anyString(), anyString())).thenAnswer(call -> invite());
        when(invites.findDefaultEnrollInviteByPackageSessionId(anyString(), anyString())).thenAnswer(call -> invite());
        InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
        when(validator.isStaffOfInstitute(staff, HERE)).thenReturn(true);
        InviteFormAdminNotificationService addresses =
                mock(InviteFormAdminNotificationService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(addresses, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(controller, "enrollInviteService", invites);
        ReflectionTestUtils.setField(controller, "instituteAccessValidator", validator);
        ReflectionTestUtils.setField(controller, "inviteFormAdminNotificationService", addresses);
    }

    private static EnrollInviteDTO invite() {
        EnrollInviteDTO invite = new EnrollInviteDTO();
        invite.setName("Batch A");
        invite.setSettingJson(STORED);
        return invite;
    }

    private List<EnrollInviteDTO> answers(CustomUserDetails user) {
        return List.of(controller.getEnrollInvite(user, HERE, "invite-1").getBody(),
                controller.getDefaultEnrollInvite(user, HERE, "batch-1").getBody());
    }

    @Test
    void staffReceiveTheInviteAsItIsStored() {
        answers(staff).forEach(invite -> assertEquals(STORED, invite.getSettingJson()));
    }

    @Test
    void anyoneElseReceivesItWithoutTheAddresses() {
        for (CustomUserDetails user : new CustomUserDetails[]{learner, null}) {
            answers(user).forEach(invite -> {
                assertEquals("Batch A", invite.getName());
                assertFalse(invite.getSettingJson().contains("team@example.com"));
                assertTrue(invite.getSettingJson().contains("kept"));
            });
        }
    }
}
