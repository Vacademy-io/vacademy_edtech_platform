package vacademy.io.notification_service.features.announcements.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.announcements.dto.EmailConfigDTO;
import vacademy.io.notification_service.features.notification_log.repository.EmailAddressMappingRepository;
import vacademy.io.notification_service.features.email_verification.dto.SenderVerificationRequest;
import vacademy.io.notification_service.features.email_verification.service.EmailSenderVerificationService;
import vacademy.io.notification_service.features.email_verification.service.SesIdentityService;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A sender that could not be saved is an error, and inbound mail is not routed for it. */
class EmailSenderSaveTest {

    private static final String INST = "inst-1";

    private final InstituteInternalService institutes = mock(InstituteInternalService.class);
    private final EmailAddressMappingRepository mappings = mock(EmailAddressMappingRepository.class);
    private final SesIdentityService ses = mock(SesIdentityService.class);
    private final EmailConfigurationService senders =
            new EmailConfigurationService(institutes, new ObjectMapper(), mappings);
    private final EmailSenderVerificationService verification =
            new EmailSenderVerificationService(ses, institutes, mappings, new ObjectMapper());

    @BeforeEach
    void setUp() {
        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setSetting("{\"setting\":{\"EMAIL_SETTING\":{\"data\":{\"UTILITY_EMAIL\":"
                + "{\"from\":\"old@example.com\"}}}}}");
        when(institutes.getInstituteByInstituteId(INST)).thenReturn(institute);
        when(ses.isEnabled()).thenReturn(true);
    }

    private void saving(boolean works) {
        when(institutes.updateInstituteSettings(eq(INST), any(), any())).thenReturn(works);
    }

    private static EmailConfigDTO sender(String type) {
        EmailConfigDTO dto = new EmailConfigDTO();
        dto.setEmail("new@example.com");
        dto.setType(type);
        return dto;
    }

    private static SenderVerificationRequest toVerify() {
        SenderVerificationRequest request = new SenderVerificationRequest();
        request.setEmail("new@example.com");
        request.setType("UTILITY_EMAIL");
        return request;
    }

    @Test
    void nothingIsRoutedForASenderThatWasNotSaved() {
        saving(false);
        for (var attempt : new org.junit.jupiter.api.function.Executable[]{
                () -> senders.addEmailConfiguration(INST, sender("SALES_EMAIL"), "token"),
                () -> senders.updateEmailConfiguration(INST, "UTILITY_EMAIL", sender("UTILITY_EMAIL"), "token"),
                () -> verification.verifySender(INST, toVerify(), "token")}) {
            String message = assertThrows(RuntimeException.class, attempt).getMessage();
            assertTrue(message.contains("could not be saved"), message);
        }
        verifyNoInteractions(mappings);
    }

    @Test
    void aSavedSenderIsRouted() {
        saving(true);
        senders.addEmailConfiguration(INST, sender("SALES_EMAIL"), "token");
        verify(mappings).upsert(any(), eq("new@example.com"), eq(INST), eq("SALES_EMAIL"));
        assertEquals("PENDING", verification.verifySender(INST, toVerify(), "token").getStatus());
    }
}
