package vacademy.io.admin_core_service.features.institute_api.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.institute_api.dto.ApiKeyVerifyResponse;
import vacademy.io.admin_core_service.features.institute_api.dto.IssueApiKeyRequest;
import vacademy.io.admin_core_service.features.institute_api.entity.InstituteApiKey;
import vacademy.io.admin_core_service.features.institute_api.repository.InstituteApiAccessRepository;
import vacademy.io.admin_core_service.features.institute_api.repository.InstituteApiKeyRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** The self-serve live_classes product (secret Recordings API keys, vak_class_). */
class InstituteApiKeyServiceLiveClassesTest {

    private final InstituteApiKeyRepository keys = mock(InstituteApiKeyRepository.class);
    private final InstituteApiAccessRepository access = mock(InstituteApiAccessRepository.class);
    private final InstituteApiKeyService service =
            new InstituteApiKeyService(keys, access, mock(InstituteApiAuditWriter.class));

    private InstituteApiKeyService.IssuedKey issue(List<String> scopes) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("admin-1");
        dto.setUsername("admin@school.test");
        dto.setAuthorities(List.of("ADMIN"));
        return service.issue("inst-1", IssueApiKeyRequest.builder().name("App").product("live_classes")
                .scopes(scopes).build(), new CustomUserDetails(dto), InstituteApiKey.VIA_DASHBOARD);
    }

    @Test
    void anAdminIssuesOneWithoutPlatformStaffAndItVerifies() {
        InstituteApiKeyService.IssuedKey issued = issue(null);
        assertTrue(issued.plaintext().matches("^vak_class_[0-9a-f]{48}$"), issued.plaintext());
        ArgumentCaptor<InstituteApiKey> saved = ArgumentCaptor.forClass(InstituteApiKey.class);
        verify(keys).save(saved.capture());
        assertArrayEquals(new String[]{"live_classes"}, saved.getValue().getProducts());
        assertArrayEquals(new String[]{"recordings:read"}, saved.getValue().getScopes());
        verifyNoInteractions(access);

        String hash = ApiKeySecrets.sha256Hex(issued.plaintext());
        when(keys.findByKeyHash(hash)).thenReturn(Optional.of(saved.getValue()));
        ApiKeyVerifyResponse v = service.verify(hash, "1.2.3.4").orElseThrow();
        assertEquals("inst-1", v.instituteId());
        assertEquals(List.of("live_classes"), v.products());
    }

    @Test
    void itCannotCarryAnotherProductsScope() {
        assertThrows(VacademyException.class, () -> issue(List.of("calls:write")));
        verify(keys, never()).save(any());
    }

    private static InstituteApiKey any() {
        return org.mockito.ArgumentMatchers.any(InstituteApiKey.class);
    }
}
