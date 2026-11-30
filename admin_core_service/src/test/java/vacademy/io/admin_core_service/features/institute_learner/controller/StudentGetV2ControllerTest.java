package vacademy.io.admin_core_service.features.institute_learner.controller;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StudentGetV2ControllerTest {

    @Test
    void aWholeInstituteInOneRequestIsCutToOnePage() {
        assertThat(StudentGetV2Controller.clampPageSize(63108)).isEqualTo(1000);
    }

    @Test
    void normalPageSizesAreUntouched() {
        assertThat(StudentGetV2Controller.clampPageSize(10)).isEqualTo(10);
        assertThat(StudentGetV2Controller.clampPageSize(1000)).isEqualTo(1000);
    }

    @Test
    void aZeroOrNegativePageSizeBecomesOne() {
        assertThat(StudentGetV2Controller.clampPageSize(0)).isEqualTo(1);
        assertThat(StudentGetV2Controller.clampPageSize(-5)).isEqualTo(1);
    }
}
