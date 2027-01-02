package vacademy.io.admin_core_service.features.system_files;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.system_files.controller.SystemFileController;
import vacademy.io.admin_core_service.features.system_files.dto.MyFilesRequestDTO;
import vacademy.io.admin_core_service.features.system_files.service.SystemFileService;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Which roles "my files" looks for: those the request names, of which only staff may name any. */
class MyFilesRolesTest {

    private final SystemFileService files = mock(SystemFileService.class);
    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final AudienceRoleAccessService tokenRoles =
            new AudienceRoleAccessService(mock(InstituteSettingService.class), mock(CounselorPoolRepository.class));
    private final SystemFileController controller =
            new SystemFileController(files, new InstituteStaffCheck(validator, tokenRoles), tokenRoles);

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private List<String> lookedFor(SignedInCaller caller, String... named) {
        validator.knows(caller);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(caller.request()));
        Mockito.clearInvocations(files);
        controller.getMyFiles(new MyFilesRequestDTO(named == null ? null : Arrays.asList(named), null, null), "a", caller.principal());
        ArgumentCaptor<MyFilesRequestDTO> asked = ArgumentCaptor.forClass(MyFilesRequestDTO.class);
        verify(files).getMyFiles(asked.capture(), eq("a"), any());
        return asked.getValue().getUserRoles();
    }

    @Test
    @DisplayName("a learner's own roles count, however they are written; others are left out")
    void learners() {
        SignedInCaller learner = SignedInCaller.of("learner").with("a", "STUDENT").with("b", "ADMIN");
        for (String selected : new String[] {"a", "b", null}) {
            assertEquals(List.of(), lookedFor(learner.selecting(selected), "ADMIN", "TEACHER", "", null), selected);
            assertEquals(List.of("STUDENT"), lookedFor(learner.selecting(selected), "ADMIN", "STUDENT"), selected);
            assertEquals(List.of(" student "), lookedFor(learner.selecting(selected), " student ", "admin"), selected);
        }
    }

    @Test
    @DisplayName("staff may name any role, and a request that names none is as it was")
    void staff() {
        SignedInCaller teacher = SignedInCaller.of("teacher").with("a", "TEACHER").selecting("a");
        assertEquals(List.of("ADMIN", "TEACHER"), lookedFor(teacher, "ADMIN", "TEACHER"));
        SignedInCaller learner = SignedInCaller.of("learner").with("a", "STUDENT").selecting("a");
        assertNull(lookedFor(learner, (String[]) null));
        assertEquals(List.of(), lookedFor(learner));
    }
}
