package vacademy.io.admin_core_service.features.institute_learner.manager;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentV2DTO;
import vacademy.io.admin_core_service.features.institute_learner.dto.projection.StudentListV2Projection;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentListFilter;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The list shows one row per learner. When a learner has several enrollments, the row shown must be
 * the one the filters matched: Enroll Requests sends that row's destination batch to Accept.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StudentListRowPickTest {

    private static final String INSTITUTE = "inst-1";
    private static final String LEARNER = "u1";

    @Mock
    private InstituteStudentRepository repository;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private EntityManager entityManager;

    @InjectMocks
    private StudentListManager manager;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(entityManager.unwrap(Session.class)).thenReturn(mock(Session.class));
        when(repository.findUserIdsVisibleInInstitute(anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(List.of(LEARNER));
    }

    private static StudentListFilter filter(List<String> statuses, List<String> batches) {
        StudentListFilter filter = new StudentListFilter();
        filter.setInstituteIds(new ArrayList<>(List.of(INSTITUTE)));
        filter.setStatuses(statuses == null ? null : new ArrayList<>(statuses));
        filter.setPackageSessionIds(batches == null ? null : new ArrayList<>(batches));
        return filter;
    }

    private static StudentListV2Projection row(String id, String status, String batch, String destination) {
        StudentListV2Projection row = mock(StudentListV2Projection.class);
        when(row.getUserId()).thenReturn(LEARNER);
        when(row.getId()).thenReturn(id);
        when(row.getStatus()).thenReturn(status);
        when(row.getPackageSessionId()).thenReturn(batch);
        when(row.getDestinationPackageSessionId()).thenReturn(destination);
        return row;
    }

    /** Rows in the slim query's order: ACTIVE first, then INACTIVE, then the rest. */
    private StudentV2DTO shownRow(StudentListFilter filter, StudentListV2Projection... rows) {
        when(repository.getStudentSlimDataForUserIds(anyList(), anyList(), anyList())).thenReturn(List.of(rows));
        List<StudentV2DTO> shown = manager.getStudentsByUserIds(null, filter, List.of(LEARNER));
        assertThat(shown).hasSize(1);
        return shown.get(0);
    }

    @Test
    void enrollRequestsShowThePendingRowOfALearnerActiveInAnotherCourse() {
        StudentV2DTO shown = shownRow(filter(List.of("INVITED", "PENDING_FOR_APPROVAL"), null),
                row("active-other", "ACTIVE", "other-course", null),
                row("pending", "PENDING_FOR_APPROVAL", "invite-batch", "target-course"));

        assertThat(shown.getId()).isEqualTo("pending");
        assertThat(shown.getDestinationPackageSessionId()).isEqualTo("target-course");
    }

    @Test
    void withoutAStatusOrBatchFilterTheFirstRowStillWins() {
        StudentV2DTO shown = shownRow(filter(null, null),
                row("active-other", "ACTIVE", "other-course", null),
                row("pending", "PENDING_FOR_APPROVAL", "invite-batch", "target-course"));

        assertThat(shown.getId()).isEqualTo("active-other");
    }

    @Test
    void theStudentsListStatusFilterStillShowsTheActiveRow() {
        StudentV2DTO shown = shownRow(filter(List.of("ACTIVE", "INACTIVE"), null),
                row("active", "ACTIVE", "course-a", null),
                row("inactive", "INACTIVE", "course-b", null),
                row("pending", "PENDING_FOR_APPROVAL", "invite-batch", "target-course"));

        assertThat(shown.getId()).isEqualTo("active");
    }

    @Test
    void aBatchFilterAloneStillPicksTheFilteredBatch() {
        StudentV2DTO shown = shownRow(filter(null, List.of("course-b")),
                row("active", "ACTIVE", "course-a", null),
                row("inactive", "INACTIVE", "course-b", null));

        assertThat(shown.getId()).isEqualTo("inactive");
    }

    @Test
    void withBatchAndStatusFiltersTheRowMatchingBothWins() {
        StudentV2DTO shown = shownRow(filter(List.of("PENDING_FOR_APPROVAL"), List.of("invite-batch")),
                row("active-same-batch", "ACTIVE", "invite-batch", null),
                row("pending", "PENDING_FOR_APPROVAL", "invite-batch", "target-course"));

        assertThat(shown.getId()).isEqualTo("pending");
    }

    @Test
    void whenNoRowMatchesBothTheBatchRuleAppliesAsBefore() {
        StudentV2DTO shown = shownRow(filter(List.of("PENDING_FOR_APPROVAL"), List.of("course-b")),
                row("active", "ACTIVE", "course-a", null),
                row("inactive", "INACTIVE", "course-b", null));

        assertThat(shown.getId()).isEqualTo("inactive");
    }
}
