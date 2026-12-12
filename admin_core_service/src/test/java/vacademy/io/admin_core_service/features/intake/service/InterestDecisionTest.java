package vacademy.io.admin_core_service.features.intake.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.intake.dto.SaveIntakeRequest;
import vacademy.io.admin_core_service.features.intake.entity.LeadListIntake;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterestDecisionTest {

    private static final Set<String> OFFERED = new LinkedHashSet<>(List.of("c5", "c6", "c7"));

    private static LeadListIntake list(boolean asks, int max, String programmeIds) {
        LeadListIntake l = new LeadListIntake();
        l.setIntakeId("next-year");
        l.setAskVisitor(asks);
        l.setMaxChoices(max);
        l.setProgrammeIds(programmeIds);
        return l;
    }

    @Test
    void aListThatDoesNotAskGivesItsOwnProgrammesWhateverTheRequestSays() {
        InterestDecision d = InterestDecision.forList(list(false, 1, "c6"), OFFERED, List.of("c7"));
        assertThat(d.programmeIds()).containsExactly("c6");
        assertThat(d.chosen()).isFalse();
    }

    @Test
    void aListWithOnlyAnIntakeLeavesTheProgrammeUndecided() {
        assertThat(InterestDecision.forList(list(false, 1, null), OFFERED, null).programmeIds()).isEmpty();
    }

    @Test
    void aVisitorKeepsTheirOrderWithinTheLimitAndOnlyWhatTheFormOffers() {
        InterestDecision d = InterestDecision.forList(list(true, 2, null), OFFERED, List.of("other", "c7", "c7", "c5", "c6"));
        assertThat(d.programmeIds()).containsExactly("c7", "c5");
        assertThat(d.chosen()).isTrue();
        assertThat(InterestDecision.forList(list(true, 2, "c5,c6"), OFFERED, List.of("c7")).programmeIds()).isEmpty();
    }

    @Test
    void aFormWithOneProgrammeNeedsNoAnswer() {
        assertThat(InterestDecision.forList(list(true, 1, "c6"), OFFERED, null).programmeIds()).containsExactly("c6");
    }

    @Test
    void aProgrammeTakenOffTheIntakeIsNoLongerGiven() {
        assertThat(InterestDecision.forList(list(false, 1, "gone,c5"), OFFERED, null).programmeIds()).containsExactly("c5");
    }

    @Test
    void anIntakeHasToMakeSense() {
        SaveIntakeRequest.Programme p = new SaveIntakeRequest.Programme("course", "level", 40);
        IntakeService.check(new SaveIntakeRequest("2027-28", null, null, null, null, null, List.of(p), null));
        assertThatThrownBy(() -> IntakeService.check(new SaveIntakeRequest(" ", null, null, null, null, null, List.of(), null)))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> IntakeService.check(new SaveIntakeRequest("x", null, null,
                LocalDate.of(2027, 2, 1), LocalDate.of(2027, 1, 1), null, List.of(), null))).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> IntakeService.check(new SaveIntakeRequest("x", null, null, null, null, null, List.of(p, p), null)))
                .isInstanceOf(InvalidRequestException.class);
    }
}
