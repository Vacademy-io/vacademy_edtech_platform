package vacademy.io.admin_core_service.features.learner_invitation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.features.learner_invitation.controller.LearnerInvitationController;
import vacademy.io.admin_core_service.features.learner_invitation.dto.AddLearnerInvitationDTO;
import vacademy.io.admin_core_service.features.learner_invitation.dto.LearnerInvitationDTO;
import vacademy.io.admin_core_service.features.learner_invitation.dto.LearnerInvitationRequestStatusChangeDTO;
import vacademy.io.admin_core_service.features.learner_invitation.dto.LearnerInvitationStatusUpdateDTO;
import vacademy.io.admin_core_service.features.learner_invitation.entity.LearnerInvitation;
import vacademy.io.admin_core_service.features.learner_invitation.entity.LearnerInvitationResponse;
import vacademy.io.admin_core_service.features.learner_invitation.notification.LearnerInvitationNotification;
import vacademy.io.admin_core_service.features.learner_invitation.repository.LearnerInvitationRepository;
import vacademy.io.admin_core_service.features.learner_invitation.repository.LearnerInvitationResponseRepository;
import vacademy.io.admin_core_service.features.learner_invitation.services.LearnerInvitationResponseService;
import vacademy.io.admin_core_service.features.learner_invitation.services.LearnerInvitationService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An invitation and the answers to it are changed and opened by the staff of their institute. */
class InvitationOfAnotherInstituteTest {

    private final LearnerInvitationRepository invitations = mock(LearnerInvitationRepository.class);
    private final LearnerInvitationResponseRepository answers = mock(LearnerInvitationResponseRepository.class);
    private final InstituteStaffCheck staff = mock(InstituteStaffCheck.class);
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final LearnerInvitationService service = new LearnerInvitationService();
    private final LearnerInvitationResponseService answerService = new LearnerInvitationResponseService();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "learnerInvitationRepository", invitations);
        ReflectionTestUtils.setField(service, "staffCheck", staff);
        ReflectionTestUtils.setField(answerService, "learnerInvitationResponseRepository", answers);
        ReflectionTestUtils.setField(answerService, "notification", mock(LearnerInvitationNotification.class));
        ReflectionTestUtils.setField(answerService, "staffCheck", staff);
        Mockito.doThrow(new ForbiddenException("b")).when(staff).requireWorksIn(user, "b");
    }

    private static LearnerInvitation invitation(String institute) {
        return new LearnerInvitation(details("invitation-of-" + institute, institute));
    }

    private static LearnerInvitationDTO details(String id, String institute) {
        return LearnerInvitationDTO.builder().id(id).instituteId(institute).build();
    }

    private static LearnerInvitationResponse answer(String institute) {
        LearnerInvitationResponse answer = new LearnerInvitationResponse();
        ReflectionTestUtils.setField(answer, "instituteId", institute);
        ReflectionTestUtils.setField(answer, "learnerInvitation", invitation(institute));
        return answer;
    }

    @Test
    @DisplayName("one of another institute among the answers, and none is changed")
    void answersOfAnother() {
        LearnerInvitationRequestStatusChangeDTO change = new LearnerInvitationRequestStatusChangeDTO();
        change.setLearnerInvitationResponseIds(List.of("x", "y"));
        change.setStatus("ACCEPTED");
        when(answers.findAllById(any())).thenReturn(List.of(answer("a"), answer("b")));
        assertThrows(ForbiddenException.class, () -> answerService.updateLearnerInvitationResponseStatus(change, user));
        verify(answers, never()).saveAll(any());
    }

    @Test
    @DisplayName("the same for the invitations themselves: their status, their details and opening one")
    void invitationsOfAnother() {
        LearnerInvitationStatusUpdateDTO change = new LearnerInvitationStatusUpdateDTO();
        change.setLearnerInvitationIds(List.of("x"));
        change.setStatus("DELETED");
        LearnerInvitationDTO details = details("x", null);
        details.setName("new name");
        for (String institute : List.of("a", "b")) {
            when(invitations.findAllById(any())).thenReturn(List.of(invitation(institute)));
            when(invitations.findById("x")).thenReturn(Optional.of(invitation(institute)));
            when(invitations.findByIdWithFilteredCustomFields(eq("x"), any())).thenReturn(Optional.of(invitation(institute)));
            if ("a".equals(institute)) {
                assertDoesNotThrow(() -> service.updateLearnerInvitationStatus(change, user));
                assertDoesNotThrow(() -> service.updateLearnerInvitation(details, user));
                assertDoesNotThrow(() -> service.getLearnerInvitationById("x", user));
                Mockito.clearInvocations(invitations);
                continue;
            }
            assertThrows(ForbiddenException.class, () -> service.updateLearnerInvitationStatus(change, user));
            assertThrows(ForbiddenException.class, () -> service.updateLearnerInvitation(details, user));
            assertThrows(ForbiddenException.class, () -> service.getLearnerInvitationById("x", user));
            verify(invitations, never()).saveAll(any());
            verify(invitations, never()).save(any());
        }
    }

    @Test
    @DisplayName("a new invitation is for the institute it names")
    void aNewOne() {
        LearnerInvitationService behind = mock(LearnerInvitationService.class);
        LearnerInvitationController controller = new LearnerInvitationController();
        ReflectionTestUtils.setField(controller, "learnerInvitationService", behind);
        ReflectionTestUtils.setField(controller, "staffCheck", staff);
        AddLearnerInvitationDTO asked = new AddLearnerInvitationDTO();
        LearnerInvitationDTO details = details(null, "b");
        asked.setLearnerInvitation(details);
        assertThrows(ForbiddenException.class, () -> controller.createInvitation(asked, user));
        verify(behind, never()).createLearnerInvitationCode(any(), any());
        details.setInstituteId("a");
        assertDoesNotThrow(() -> controller.createInvitation(asked, user));
        verify(behind).createLearnerInvitationCode(asked, user);
    }
}
