package vacademy.io.admin_core_service.features.institute_learner.controller;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentListFilter;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentsByUserIdsRequest;
import vacademy.io.admin_core_service.features.institute_learner.manager.StudentListManager;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** notification-service reads learner rows for a bulk email it builds: one institute, nothing else from the filter. */
class LearnerRowsInternalControllerTest {

    private final StudentListManager manager = mock(StudentListManager.class);
    private final LearnerRowsInternalController controller = new LearnerRowsInternalController(manager);

    @Test
    void readsTheRowsWithinTheFirstInstituteOnly() {
        when(manager.getStudentsByUserIds(any(), any(), any())).thenReturn(List.of());
        StudentListFilter filter = new StudentListFilter();
        filter.setInstituteIds(new ArrayList<>(List.of("inst-1", "inst-2")));
        filter.setPackageSessionIds(new ArrayList<>(List.of("batch-1")));

        assertThat(controller.rowsByUserIds(new StudentsByUserIdsRequest(filter, List.of("u1"))).getStatusCode().value())
                .isEqualTo(200);

        ArgumentCaptor<StudentListFilter> scope = ArgumentCaptor.forClass(StudentListFilter.class);
        verify(manager).getStudentsByUserIds(isNull(), scope.capture(), eq(List.of("u1")));
        assertThat(scope.getValue().getInstituteIds()).containsExactly("inst-1");
        assertThat(scope.getValue().getPackageSessionIds()).isNullOrEmpty();
    }

    @Test
    void refusesARequestWithoutAnInstitute() {
        assertThat(controller.rowsByUserIds(new StudentsByUserIdsRequest(new StudentListFilter(), List.of("u1")))
                .getStatusCode().value()).isEqualTo(400);
        assertThat(controller.rowsByUserIds(new StudentsByUserIdsRequest(null, List.of("u1")))
                .getStatusCode().value()).isEqualTo(400);
        verify(manager, never()).getStudentsByUserIds(any(), any(), any());
    }
}
