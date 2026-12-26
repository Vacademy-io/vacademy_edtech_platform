package vacademy.io.assessment_service.features.assessment.service.evaluation_ai;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.question_core.entity.Option;
import vacademy.io.assessment_service.features.question_core.entity.Question;
import vacademy.io.assessment_service.features.question_core.repository.OptionRepository;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The grader is told the correct option by its position, so the options must reach it in the
 * paper's order. A fetch-join returned them shuffled and correct letters were marked wrong.
 */
class CopyCheckOptionOrderTest {

    private static Option option(String id, Integer order) {
        Option option = new Option();
        option.setId(id);
        option.setOptionOrder(order);
        return option;
    }

    private static List<String> loaded(OptionRepository repository, Option... fetched) {
        CopyCheckOrchestratorService service = Mockito.mock(CopyCheckOrchestratorService.class,
                Mockito.CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "optionRepository", repository);
        Question question = new Question();
        question.setId("q1");
        question.setOptions(new ArrayList<>(List.of(fetched)));
        List<Option> options = ReflectionTestUtils.invokeMethod(service, "loadOptions", question);
        return options.stream().map(Option::getId).toList();
    }

    @Test
    void savedOrderWins() {
        OptionRepository repository = Mockito.mock(OptionRepository.class);
        assertEquals(List.of("a", "b", "c"),
                loaded(repository, option("c", 2), option("a", 0), option("b", 1)));
        Mockito.verifyNoInteractions(repository);
    }

    @Test
    void optionsSavedWithoutAnOrderComeBackAsTheyWereWritten() {
        OptionRepository repository = Mockito.mock(OptionRepository.class);
        Mockito.when(repository.findIdsInWrittenOrder("q1")).thenReturn(List.of("a", "b", "c"));
        assertEquals(List.of("a", "b", "c"),
                loaded(repository, option("c", null), option("a", null), option("b", null)));
    }
}
