package vacademy.io.admin_core_service.features.applications.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.applications.dto.MeritRowDTO;
import vacademy.io.admin_core_service.features.applications.dto.MeritRowDTO.Mark;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MeritOrderTest {

    private static MeritRowDTO row(String run, long number) {
        return new MeritRowDTO(null, null, "a-" + run, number, run, "u", null, 1, "PENDING", null, false, null, true, List.of());
    }

    @Test
    void bestAverageFirstEqualMarksShareARankAndNoMarkComesLastWithoutOne() {
        List<MeritRowDTO> out = MeritOrder.rank(List.of(row("none", 1), row("low", 2), row("tieB", 4), row("tieA", 3)), Map.of(
                "low", List.of(new Mark("Exam", 90), new Mark("Interview", 10)),
                "tieA", List.of(new Mark("Exam", 80)),
                "tieB", List.of(new Mark("Exam", 70), new Mark("Interview", 90))));
        assertThat(out).extracting(MeritRowDTO::onboardingInstanceId).containsExactly("tieA", "tieB", "low", "none");
        assertThat(out).extracting(MeritRowDTO::rank).containsExactly(1, 1, 3, null);
        assertThat(out).extracting(MeritRowDTO::score).containsExactly(80.0, 80.0, 50.0, null);
    }

    @Test
    void examsCountAsTheirPercentAndInterviewsAgainstTheirHighestScore() {
        assertThat(MeritOrder.percent("EXAM", "{}", "{\"percent\":62.5}")).isEqualTo(62.5);
        assertThat(MeritOrder.percent("EXAM", null, "{\"marks\":3}")).isNull();
        assertThat(MeritOrder.percent("INTERVIEW", "{\"max_score\":20}", "{\"score\":15}")).isEqualTo(75.0);
        assertThat(MeritOrder.percent("INTERVIEW", "{}", "{\"score\":15}")).isNull();
        assertThat(MeritOrder.percent("INTERVIEW", "{\"max_score\":20}", "not json")).isNull();
    }
}
