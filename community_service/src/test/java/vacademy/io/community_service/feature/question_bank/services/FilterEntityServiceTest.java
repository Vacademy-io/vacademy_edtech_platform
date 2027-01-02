package vacademy.io.community_service.feature.question_bank.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import vacademy.io.community_service.feature.filter.entity.QuestionPaper;
import vacademy.io.community_service.feature.filter.repository.EntityTagsRepository;
import vacademy.io.community_service.feature.filter.repository.QuestionPaperRepository;
import vacademy.io.community_service.feature.question_bank.dto.RequestDto;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What {@code /get-entity} answers for each type, with a tagged question, a tagged paper and a tagged PDF stored. */
class FilterEntityServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());
    private static final List<Object[]> STORED = List.of(new Object[]{"question-1", "QUESTION"},
            new Object[]{"paper-1", "QUESTION_PAPER"}, new Object[]{"pdf-1", "PDF"});

    private final EntityTagsRepository tags = mock(EntityTagsRepository.class);
    private final QuestionPaperRepository papers = mock(QuestionPaperRepository.class);
    private final FilterEntityService service = new FilterEntityService(tags, papers);

    @BeforeEach
    void storedEntities() {
        when(tags.findDistinctEntities(any(), any(), any()))
                .thenAnswer(call -> rowsOf(call.getArgument(0), call.getArgument(2)));
        when(tags.findDistinctEntitiesbysearch(any(), any(), any(), any()))
                .thenAnswer(call -> rowsOf(call.getArgument(0), call.getArgument(3)));
        when(papers.findById("paper-1"))
                .thenReturn(Optional.of(QuestionPaper.builder().id("paper-1").title("Paper one").build()));
    }

    /** As the query does it: no type means every type, and a page after the last one is empty. */
    private static Page<Object[]> rowsOf(String type, Pageable page) {
        List<Object[]> all = STORED.stream().filter(row -> type == null || Objects.equals(type, row[1])).toList();
        List<Object[]> onPage = all.stream().skip(page.getOffset()).limit(page.getPageSize()).toList();
        return new PageImpl<>(onPage, page, all.size());
    }

    private JsonNode answer(String type, String search, int page) {
        return JSON.valueToTree(service.getFilteredEntityTags(new RequestDto(type, search, null), page, 10));
    }

    @ParameterizedTest
    @CsvSource(value = {"null,0", "algebra,0", "null,2"}, nullValues = "null")
    void singleQuestionsAreAnsweredLikeATypeNothingIsStoredWith(String search, int page) {
        JsonNode question = answer("QUESTION", search, page);

        assertThat(question).isEqualTo(answer("NO_SUCH_TYPE", search, page));
        assertThat(question.get("content")).isEmpty();
        assertThat(question.get("totalElements").asInt()).isZero();
        assertThat(question.get("pageNo").asInt()).isEqualTo(page);
    }

    @Test
    void aQuestionPaperIsServedWithItsData() {
        JsonNode paper = answer("QUESTION_PAPER", null, 0);

        assertThat(paper.get("totalElements").asInt()).isEqualTo(1);
        assertThat(paper.at("/content/0/entityId").asText()).isEqualTo("paper-1");
        assertThat(paper.at("/content/0/entityData/title").asText()).isEqualTo("Paper one");
        assertThat(answer("QUESTION_PAPER", "algebra", 0)).isEqualTo(paper);
    }

    @Test
    void withoutATypeOnlyTheQuestionPaperCarriesData() {
        Stream<JsonNode> rows = Stream.of(0, 1, 2).map(answer(null, null, 0).get("content")::get);

        assertThat(rows).extracting(row -> row.get("entityType").asText(), row -> row.get("entityData").isNull())
                .containsExactly(tuple("QUESTION", true),
                        tuple("QUESTION_PAPER", false),
                        tuple("PDF", true));
    }
}
