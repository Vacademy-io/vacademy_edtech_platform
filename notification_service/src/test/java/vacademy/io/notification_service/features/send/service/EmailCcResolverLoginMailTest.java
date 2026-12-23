package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vacademy.io.notification_service.features.announcements.repository.InstituteAnnouncementSettingsRepository;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Password and code mails, and announcements, get no copies, whatever an institute has configured. */
class EmailCcResolverLoginMailTest {

    private final InstituteAnnouncementSettingsRepository settings =
            mock(InstituteAnnouncementSettingsRepository.class);

    @ParameterizedTest
    @ValueSource(strings = {"auth-service", "USER_CREDENTIALS", "event:USER_CREDENTIALS", "OTP_SERVICE",
            "announcement-service"})
    void loginMailsAreNeverCopied(String source) {
        assertTrue(new EmailCcResolver(settings, new ObjectMapper()).resolve("inst-1", source).isEmpty());
        verifyNoInteractions(settings);
    }
}
