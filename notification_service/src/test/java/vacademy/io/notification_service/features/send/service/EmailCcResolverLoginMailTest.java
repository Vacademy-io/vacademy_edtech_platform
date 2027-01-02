package vacademy.io.notification_service.features.send.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vacademy.io.notification_service.features.announcements.entity.InstituteAnnouncementSettings;
import vacademy.io.notification_service.features.announcements.repository.InstituteAnnouncementSettingsRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Password and code mails, and announcements, get no copies, whatever an institute has configured. */
class EmailCcResolverLoginMailTest {

    private static final String INSTITUTE = "inst-1";
    private static final String COPY_TO = "office@example.com";

    private final InstituteAnnouncementSettingsRepository settings =
            mock(InstituteAnnouncementSettingsRepository.class);
    private final EmailCcResolver resolver = new EmailCcResolver(settings, new ObjectMapper());

    /** The institute has copies switched on, for the mail this source names. */
    private void copiesAreOnFor(String source) {
        InstituteAnnouncementSettings row = new InstituteAnnouncementSettings();
        row.setInstituteId(INSTITUTE);
        row.setSettings(Map.of("emailCc", Map.of(
                "enabled", true,
                "triggers", Map.of(source.replace("event:", ""), Map.of("enabled", true, "cc", List.of(COPY_TO))))));
        when(settings.findByInstituteId(INSTITUTE)).thenReturn(Optional.of(row));
    }

    @ParameterizedTest
    @ValueSource(strings = {"auth-service", "USER_CREDENTIALS", "event:USER_CREDENTIALS", "OTP_SERVICE",
            "LEARNER_CREDENTIALS_SHARED", "event:LEARNER_CREDENTIALS_SHARED",
            "GUARDIAN_ACCOUNT_CREATED", "event:GUARDIAN_ACCOUNT_CREATED", "announcement-service"})
    void loginMailsAreNeverCopied(String source) {
        copiesAreOnFor(source);

        assertTrue(resolver.resolve(INSTITUTE, source).isEmpty());
        verifyNoInteractions(settings);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TEAM_INVITE", "event:LEARNER_ENROLL"})
    void anyOtherMailIsCopiedWithTheSameSettings(String source) {
        copiesAreOnFor(source);

        assertEquals(List.of(COPY_TO), resolver.resolve(INSTITUTE, source).cc());
    }
}
