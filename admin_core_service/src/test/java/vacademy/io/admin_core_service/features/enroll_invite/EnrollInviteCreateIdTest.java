package vacademy.io.admin_core_service.features.enroll_invite;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.core.GeneratedIdTable;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.commerce.common.CommerceLegacyGuard;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.PackageSessionToPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInviteToPaymentOptionService;
import vacademy.io.admin_core_service.features.packages.service.PackageSessionService;
import vacademy.io.admin_core_service.features.shortlink.service.ShortUrlManagementService;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code POST /v1/enroll-invite} adds an invite. An id in the body is left out: the invite that has
 * it stays as it is, and the new invite gets an id of its own.
 */
class EnrollInviteCreateIdTest {

    private static final CustomUserDetails STAFF =
            SignedInCaller.of("staff-1").with("inst-1", "ADMIN").selecting("inst-1").principal();

    private final GeneratedIdTable<EnrollInvite> invites =
            new GeneratedIdTable<>(EnrollInvite::getId, EnrollInvite::setId);
    private final InstituteCustomFiledService customFields = mock(InstituteCustomFiledService.class);
    private final EnrollInviteService service = new EnrollInviteService();
    private final EnrollInvite stored = new EnrollInvite();
    private LogLines log;

    @BeforeEach
    void setUp() {
        stored.setId("invite-1");
        stored.setInstituteId("inst-2");
        stored.setName("Stored");
        stored.setInviteCode("stored-code");
        invites.holds(stored);
        EnrollInviteRepository repository = mock(EnrollInviteRepository.class);
        when(repository.save(any(EnrollInvite.class))).thenAnswer(call -> invites.save(call.getArgument(0)));
        ShortUrlManagementService shortUrls = mock(ShortUrlManagementService.class);
        when(shortUrls.createShortUrl(any(), any(), any(), any())).thenReturn("https://short.example.com/a");
        ReflectionTestUtils.setField(service, "repository", repository);
        ReflectionTestUtils.setField(service, "shortUrlManagementService", shortUrls);
        ReflectionTestUtils.setField(service, "instituteCustomFiledService", customFields);
        ReflectionTestUtils.setField(service, "commerceLegacyGuard", mock(CommerceLegacyGuard.class));
        ReflectionTestUtils.setField(service, "paymentOptionService", mock(PaymentOptionService.class));
        ReflectionTestUtils.setField(service, "packageSessionService", mock(PackageSessionService.class));
        ReflectionTestUtils.setField(service, "packageSessionEnrollInviteToPaymentOptionService",
                mock(PackageSessionEnrollInviteToPaymentOptionService.class));
        ReflectionTestUtils.setField(service, "workflowTriggerService", mock(WorkflowTriggerService.class));
        log = LogLines.of(EnrollInviteService.class);
    }

    @AfterEach
    void tearDown() {
        log.close();
    }

    private static EnrollInviteDTO invite(String id) {
        EnrollInviteDTO dto = new EnrollInviteDTO();
        dto.setId(id);
        dto.setInstituteId("inst-1");
        dto.setName("New");
        dto.setPackageSessionToPaymentOptions(List.of(PackageSessionToPaymentOptionDTO.builder()
                .packageSessionId("batch-1").paymentOption(PaymentOptionDTO.builder().id("option-1").build()).build()));
        return dto;
    }

    private void assertAdded(String answer) {
        assertEquals("generated-1", answer);
        assertEquals(List.of("invite-1", "generated-1"), invites.ids());
        assertEquals("New", invites.row("generated-1").getName());
        assertEquals("inst-1", invites.row("generated-1").getInstituteId());
        assertEquals("https://short.example.com/a", invites.row("generated-1").getShortUrl());
        assertSame(stored, invites.row("invite-1"));
        assertEquals("Stored", stored.getName());
        assertEquals("inst-2", stored.getInstituteId());
        assertEquals("stored-code", stored.getInviteCode());
        verify(customFields).syncFeatureCustomFields("inst-1", "ENROLL_INVITE", "generated-1", null);
        verifyNoMoreInteractions(customFields);
    }

    @Test
    @DisplayName("an id of a stored invite: that invite stays, a new one is added and one line is written")
    void theIdOfAStoredInvite() {
        assertAdded(service.createEnrollInvite(invite("invite-1"), STAFF));
        assertEquals("staff-1", invites.row("generated-1").getCreatedByUserId());
        assertEquals(List.of("INFO ENROLL_INVITE_CREATE_ID_LEFT_OUT user=staff-1 institute=inst-1"),
                log.with("ID_LEFT_OUT"));
    }

    @Test
    @DisplayName("without a signed-in person the line names none")
    void withoutASignedInPerson() {
        assertAdded(service.createEnrollInvite(invite("invite-of-nobody"), null));
        assertEquals(List.of("INFO ENROLL_INVITE_CREATE_ID_LEFT_OUT user=- institute=inst-1"), log.with("ID_LEFT_OUT"));
    }

    @Test
    @DisplayName("no id, or the blank one the invite form sends: a new invite and no line")
    void noId() {
        assertAdded(service.createEnrollInvite(invite(""), STAFF));
        assertEquals("generated-2", service.createEnrollInvite(invite(null), STAFF));
        assertEquals(List.of(), log.with("ID_LEFT_OUT"));
    }
}
