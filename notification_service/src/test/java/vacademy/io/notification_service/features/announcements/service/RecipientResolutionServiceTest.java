package vacademy.io.notification_service.features.announcements.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.notification_service.features.announcements.client.AdminCoreServiceClient;
import vacademy.io.notification_service.features.announcements.dto.CentralizedRecipientResolutionRequest;
import vacademy.io.notification_service.features.announcements.dto.PaginatedUserIdResponse;
import vacademy.io.notification_service.features.announcements.entity.AnnouncementRecipient;
import vacademy.io.notification_service.features.announcements.enums.RecipientType;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRecipientRepository;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRepository;
import vacademy.io.notification_service.features.announcements.service.resolver.RecipientResolver;
import vacademy.io.notification_service.features.announcements.service.resolver.RecipientResolverRegistry;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which recipients go to admin-core, and that skipping it changes nobody's audience. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RecipientResolutionServiceTest {

    @Mock private AnnouncementRecipientRepository recipientRepository;
    @Mock private AnnouncementRepository announcementRepository;
    @Mock private RecipientResolverRegistry resolverRegistry;
    @Mock private AdminCoreServiceClient adminCoreServiceClient;
    @InjectMocks private RecipientResolutionService service;

    @BeforeEach
    void students() {
        RecipientResolver role = mock(RecipientResolver.class);
        when(role.resolve("STUDENT", "inst")).thenReturn(Set.of("u1", "u2", "u3"));
        when(resolverRegistry.getResolver("ROLE")).thenReturn(Optional.of(role));
    }

    @Test
    void unfilteredRoleNeverReachesAdminCore() {
        assertThat(resolve(row(RecipientType.ROLE, "STUDENT"))).containsExactly("u1", "u2", "u3");
        verify(adminCoreServiceClient, never()).resolveRecipientsCentralized(any());
    }

    @Test
    void roleAndBatchAreMergedWithoutDuplicates() {
        adminCoreReturns("u3", "u4");
        assertThat(resolve(row(RecipientType.ROLE, "STUDENT"), row(RecipientType.PACKAGE_SESSION, "ps")))
                .containsExactly("u1", "u2", "u3", "u4");
        assertThat(sentTypes()).containsExactly("PACKAGE_SESSION");
    }

    @Test
    void batchAloneIsUnchanged() {
        adminCoreReturns("u9", "u4");
        assertThat(resolve(row(RecipientType.PACKAGE_SESSION, "ps"))).containsExactly("u9", "u4");
    }

    @Test
    void filteredRoleStillGoesThroughAdminCore() {
        adminCoreReturns("u2");
        AnnouncementRecipient role = row(RecipientType.ROLE, "STUDENT");
        role.setCustomFieldFilters("[{\"customFieldId\":\"cf\",\"fieldValue\":[\"Vet\"],\"operator\":\"equals\"}]");
        assertThat(resolve(role)).containsExactly("u2");
        assertThat(sentTypes()).containsExactly("USER", "USER", "USER");
    }

    @Test
    void topLevelExclusionKeepsThePreviousRoute() {
        adminCoreReturns("u1", "u2", "u3");
        resolve(row(RecipientType.ROLE, "STUDENT"), row(RecipientType.USER, "EXCLUDE:u1"));
        assertThat(sentTypes()).containsExactly("USER", "USER", "USER");
    }

    private List<String> resolve(AnnouncementRecipient... rows) {
        return service.resolveUserIds("inst", "test", List.of(rows));
    }

    private static AnnouncementRecipient row(RecipientType type, String id) {
        AnnouncementRecipient row = new AnnouncementRecipient();
        row.setRecipientType(type);
        row.setRecipientId(id);
        return row;
    }

    private void adminCoreReturns(String... ids) {
        when(adminCoreServiceClient.resolveRecipientsCentralized(any())).thenReturn(
                new PaginatedUserIdResponse(List.of(ids), 0, 5000, ids.length, 1, false, false, true, true));
    }

    private List<String> sentTypes() {
        ArgumentCaptor<CentralizedRecipientResolutionRequest> sent =
                ArgumentCaptor.forClass(CentralizedRecipientResolutionRequest.class);
        verify(adminCoreServiceClient).resolveRecipientsCentralized(sent.capture());
        return sent.getValue().getRecipients().stream()
                .map(CentralizedRecipientResolutionRequest.RecipientWithExclusions::getRecipientType).toList();
    }
}
