package vacademy.io.admin_core_service.features.institute.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import vacademy.io.admin_core_service.features.institute.dto.InstituteInfoDTO;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A row the replica does not have yet (an institute created a moment ago) is read from the primary. */
class InstituteServiceReplicaMissTest {

    private final InstituteRepository repository = mock(InstituteRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final InstituteService service = new InstituteService();

    @BeforeEach
    void wire() {
        ReflectionTestUtils.setField(service, "instituteRepository", repository);
        ReflectionTestUtils.setField(service, "transactionManager", transactionManager);
    }

    private static Institute institute() {
        Institute i = new Institute();
        i.setId("inst-1");
        i.setInstituteName("New School");
        return i;
    }

    private List<Boolean> readOnlyFlags() {
        ArgumentCaptor<TransactionDefinition> defs = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, atLeastOnce()).getTransaction(defs.capture());
        return defs.getAllValues().stream().map(TransactionDefinition::isReadOnly).toList();
    }

    @Test
    void theReplicaAnswersWhenItHasTheRow() {
        when(repository.findById("inst-1")).thenReturn(Optional.of(institute()));
        InstituteInfoDTO dto = service.getInstituteById("inst-1");
        assertEquals("New School", dto.getInstituteName());
        assertEquals(List.of(true), readOnlyFlags());
    }

    @Test
    void aMissOnTheReplicaIsReadFromThePrimary() {
        when(repository.findById("inst-1")).thenReturn(Optional.empty(), Optional.of(institute()));
        InstituteInfoDTO dto = service.getInstituteById("inst-1");
        assertEquals("inst-1", dto.getId());
        // first the replica (read-only), then the primary
        assertEquals(List.of(true, false), readOnlyFlags());
    }

    @Test
    void anInstituteThatIsNowhereIsStillNotFound() {
        when(repository.findById("nope")).thenReturn(Optional.empty());
        assertThrows(VacademyException.class, () -> service.getInstituteById("nope"));
        verify(repository, times(2)).findById("nope");
    }
}
