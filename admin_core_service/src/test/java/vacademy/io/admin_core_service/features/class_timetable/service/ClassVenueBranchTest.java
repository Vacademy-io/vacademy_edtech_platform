package vacademy.io.admin_core_service.features.class_timetable.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.class_timetable.dto.ClassTimetableDtos.Venue;
import vacademy.io.admin_core_service.features.class_timetable.repository.ClassTimetableRepository;
import vacademy.io.common.exceptions.VacademyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** A room's branch must be the institute's own: one of its branches, or the institute itself for head office. */
class ClassVenueBranchTest {

    private final ClassTimetableRepository repository = mock(ClassTimetableRepository.class);
    private final ClassVenueService service = new ClassVenueService(repository);

    private static Venue room(String branch) {
        return new Venue(null, branch, "Room 1", null, null, 40, null, null, null, null);
    }

    @Test
    void noBranchHeadOfficeAndOwnBranchAreSaved() {
        when(repository.isActiveBranchOf("jaipur", "inst")).thenReturn(true);
        assertThat(service.save("inst", null, room(null), "u").subOrgId()).isNull();
        assertThat(service.save("inst", null, room("inst"), "u").subOrgId()).isEqualTo("inst");
        assertThat(service.save("inst", null, room("jaipur"), "u").subOrgId()).isEqualTo("jaipur");
        verify(repository, times(3)).saveVenue(eq("inst"), any(), eq("u"));
    }

    @Test
    void anotherInstitutesBranchIsRefused() {
        when(repository.isActiveBranchOf("elsewhere", "inst")).thenReturn(false);
        assertThatThrownBy(() -> service.save("inst", null, room("elsewhere"), "u"))
                .isInstanceOf(VacademyException.class);
        verify(repository, never()).saveVenue(any(), any(), any());
    }
}
