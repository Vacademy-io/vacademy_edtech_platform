package vacademy.io.auth_service.feature.login_link.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.auth_service.feature.login_link.entity.LearnerLoginCode;
import vacademy.io.auth_service.feature.login_link.repository.InstituteLoginLinkPolicyRepository;
import vacademy.io.auth_service.feature.login_link.repository.LearnerLoginCodeRepository;
import vacademy.io.auth_service.feature.user.service.InstitutePeople;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Codes for many recipients at once: learners of the institute only, each with their own. */
class LoginCodeMintManyTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    private final LearnerLoginCodeRepository rows = mock(LearnerLoginCodeRepository.class);
    private final LoginCodeService service = new LoginCodeService(rows, mock(InstituteLoginLinkPolicyRepository.class),
            mock(UserRepository.class), mock(UserRoleRepository.class), InstitutePeople.accessGuardOff());

    @Test
    @SuppressWarnings("unchecked")
    void everyLearnerGetsTheirOwnCodeAndOthersNone() {
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        when(rows.findLearnerIds(List.of("u-1", "u-2", "teacher"), "inst")).thenReturn(List.of("u-1", "u-2"));
        Map<String, String> codes = service.mintMany("inst", List.of("u-1", "u-2", "u-1", "", "teacher"), 30, "admin_core_service");

        assertEquals(List.of("u-1", "u-2"), List.copyOf(codes.keySet()));
        assertNotEquals(codes.get("u-1"), codes.get("u-2"));
        ArgumentCaptor<List<LearnerLoginCode>> saved = ArgumentCaptor.forClass(List.class);
        verify(rows).saveAll(saved.capture());
        for (LearnerLoginCode row : saved.getValue()) {
            assertEquals(LoginCodeService.sha256Hex(codes.get(row.getUserId())), row.getCodeHash());
            assertEquals(NOW.plus(Duration.ofDays(30)), row.getExpiresAt());
            assertEquals("inst", row.getInstituteId());
        }
    }

    @Test
    void badRequestsAreRefusedAndAnEmptyOneAsksNothing() {
        assertEquals(Map.of(), service.mintMany("inst", List.of(), null, "x"));
        assertThrows(VacademyException.class, () -> service.mintMany(" ", List.of("u-1"), null, "x"));
        assertThrows(VacademyException.class, () -> service.mintMany("inst", List.of("u-1"), 31, "x"));
        assertThrows(VacademyException.class,
                () -> service.mintMany("inst", java.util.stream.IntStream.rangeClosed(0, 1000).mapToObj(String::valueOf).toList(), 7, "x"));
        verifyNoInteractions(rows);
    }

    @Test
    @SuppressWarnings("unchecked")
    void byUsernameCodesAreKeyedAsAskedAndOnlyForLearners() {
        service.setClock(Clock.fixed(NOW, ZoneOffset.UTC));
        when(rows.findLearnersByUsernames(List.of("asha", "stranger"), "inst"))
                .thenReturn(List.<Object[]>of(new Object[]{"u-1", "asha"}));

        Map<String, String> codes = service.mintManyByUsername("inst", List.of("Asha", "stranger", " Asha "), 30,
                "notification_service");

        assertEquals(List.of("Asha"), List.copyOf(codes.keySet()));
        ArgumentCaptor<List<LearnerLoginCode>> saved = ArgumentCaptor.forClass(List.class);
        verify(rows).saveAll(saved.capture());
        assertEquals(1, saved.getValue().size());
        assertEquals("u-1", saved.getValue().get(0).getUserId());
        assertEquals(LoginCodeService.sha256Hex(codes.get("Asha")), saved.getValue().get(0).getCodeHash());
    }
}
