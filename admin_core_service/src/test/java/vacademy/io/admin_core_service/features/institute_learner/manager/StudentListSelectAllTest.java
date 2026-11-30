package vacademy.io.admin_core_service.features.institute_learner.manager;

import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import vacademy.io.admin_core_service.features.institute_learner.dto.StudentV2DTO;
import vacademy.io.admin_core_service.features.institute_learner.dto.projection.StudentListV2Projection;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.MatchingUserIdsResponse;
import vacademy.io.admin_core_service.features.institute_learner.dto.student_list_dto.StudentListFilter;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** "Select all": every matching id in one read, then rows by id, both on the replica. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StudentListSelectAllTest {

    private static final String INSTITUTE = "inst-1";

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
    }

    private static StudentListFilter filter() {
        StudentListFilter filter = new StudentListFilter();
        filter.setInstituteIds(new ArrayList<>(List.of(INSTITUTE)));
        filter.setStatuses(new ArrayList<>(List.of("ACTIVE", "INACTIVE")));
        return filter;
    }

    private static StudentListV2Projection row(String userId) {
        StudentListV2Projection row = mock(StudentListV2Projection.class);
        when(row.getUserId()).thenReturn(userId);
        when(row.getId()).thenReturn("row-" + userId);
        return row;
    }

    private boolean everyTransactionWasReadOnly() {
        ArgumentCaptor<TransactionDefinition> definitions = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, org.mockito.Mockito.atLeastOnce()).getTransaction(definitions.capture());
        return definitions.getAllValues().stream().allMatch(TransactionDefinition::isReadOnly);
    }

    @Test
    void everyMatchingIdComesFromOneReadOnTheReplicaWithNoCount() {
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        when(repository.findPagedCombinedUserIdsForLearnerListNoName(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyBoolean(), pageable.capture()))
                .thenReturn(new PageImpl<>(List.of("u1", "u2", "u3")));

        MatchingUserIdsResponse ids = manager.getMatchingUserIds(null, filter());

        assertThat(ids.getUserIds()).containsExactly("u1", "u2", "u3");
        assertThat(ids.getTotal()).isEqualTo(3);
        assertThat(ids.isUseListPages()).isFalse();
        // One page from offset 0, larger than any institute: Spring Data skips the count query.
        assertThat(pageable.getValue().getOffset()).isZero();
        assertThat(pageable.getValue().getPageSize()).isEqualTo(StudentListManager.MAX_MATCHING_USER_IDS);
        assertThat(everyTransactionWasReadOnly()).isTrue();
    }

    @Test
    void filtersThatListOneRowPerEnrollmentAskTheCallerToPageThroughTheList() {
        StudentListFilter byPayment = filter();
        byPayment.setPaymentStatuses(new ArrayList<>(List.of("FAILED")));

        MatchingUserIdsResponse ids = manager.getMatchingUserIds(null, byPayment);

        assertThat(ids.isUseListPages()).isTrue();
        assertThat(ids.getUserIds()).isEmpty();
        verify(repository, never()).findPagedCombinedUserIdsForLearnerListNoName(any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyBoolean(), any());
    }

    @Test
    void rowsByIdLeaveOutLearnersOutsideTheInstitute() {
        when(repository.findUserIdsVisibleInInstitute(anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(List.of("u3", "u1"));
        List<StudentListV2Projection> rows3and1 = List.of(row("u3"), row("u1"));
        when(repository.getStudentSlimDataForUserIds(anyList(), anyList(), anyList())).thenReturn(rows3and1);

        List<StudentV2DTO> rows = manager.getStudentsByUserIds(null, filter(), List.of("u1", "stranger", "u3"));

        assertThat(rows).extracting(StudentV2DTO::getUserId).containsExactly("u1", "u3");
        verify(repository).getStudentSlimDataForUserIds(eq(List.of("u1", "u3")), eq(List.of(INSTITUTE)), anyList());
        assertThat(everyTransactionWasReadOnly()).isTrue();
    }

    @Test
    void audienceRespondentsCountOnlyWhenTheCallerSeesTheWholeInstitute() {
        when(repository.findUserIdsVisibleInInstitute(anyList(), anyList(), anyList(), anyBoolean())).thenReturn(List.of());

        StudentListFilter wholeInstitute = filter();
        manager.getStudentsByUserIds(null, wholeInstitute, List.of("u1"));
        verify(repository).findUserIdsVisibleInInstitute(List.of("u1"), List.of(INSTITUTE), List.of(), true);

        StudentListFilter oneBatch = filter();
        oneBatch.setPackageSessionIds(new ArrayList<>(List.of("batch-1")));
        manager.getStudentsByUserIds(null, oneBatch, List.of("u1"));
        verify(repository).findUserIdsVisibleInInstitute(List.of("u1"), List.of(INSTITUTE), List.of("batch-1"), false);
    }

    @Test
    void oneCallReturnsAtMostFiveHundredLearners() {
        List<String> many = IntStream.range(0, 600).mapToObj(i -> "u" + i).toList();
        when(repository.findUserIdsVisibleInInstitute(anyList(), anyList(), anyList(), anyBoolean())).thenReturn(List.of());

        manager.getStudentsByUserIds(null, filter(), many);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> asked = ArgumentCaptor.forClass(List.class);
        verify(repository).findUserIdsVisibleInInstitute(asked.capture(), anyList(), anyList(), anyBoolean());
        assertThat(asked.getValue()).hasSize(StudentListManager.MAX_USER_IDS_PER_CALL);
    }

    @Test
    void noRowsAreReadWhenNoneOfTheIdsBelongToTheInstitute() {
        when(repository.findUserIdsVisibleInInstitute(anyList(), anyList(), anyList(), anyBoolean())).thenReturn(List.of());

        assertThat(manager.getStudentsByUserIds(null, filter(), List.of("stranger"))).isEmpty();
        verify(repository, never()).getStudentSlimDataForUserIds(anyList(), anyList(), anyList());
    }
}
