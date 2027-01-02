package vacademy.io.community_service.feature.presentation.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.community_service.feature.presentation.dto.question.AddPresentationDto;
import vacademy.io.community_service.feature.presentation.entity.Presentation;
import vacademy.io.community_service.feature.presentation.manager.PresentationCrudManager;
import vacademy.io.community_service.feature.presentation.repository.PresentationRepository;
import vacademy.io.community_service.feature.presentation.util.AnswerKeySanitizer;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The full deck for staff of its institute, the reduced one for everyone else. */
class GetPresentationAnswerTest {

    private static final String DECK = """
            {"id":"deck-1","added_slides":[
             {"id":"slide-1","source":"question","content":"file-1",
              "added_question":{"id":"q1","explanation_text":{"content":"why"}}},
             {"id":"slide-2","source":"QUESTION","content":"file-2","added_question":{"id":"q2"}},
             {"id":"slide-3","source":"excalidraw","source_id":"file-3","content":"file-3"},
             {"id":"slide-4","content":"file-4"}]}""";

    private final AddEditPresentationController controller = new AddEditPresentationController();

    @BeforeEach
    void oneDeck() throws Exception {
        PresentationRepository decks = mock(PresentationRepository.class);
        when(decks.findById("deck-1")).thenReturn(
                Optional.of(Presentation.builder().id("deck-1").instituteId("INST_1").build()));
        controller.access = new PresentationAccess(decks, "enforce");
        controller.presentationCrudManager = mock(PresentationCrudManager.class);
        when(controller.presentationCrudManager.getPresentation("deck-1")).thenReturn(
                ResponseEntity.ok(AnswerKeySanitizer.MAPPER.readValue(DECK, AddPresentationDto.class)));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String role) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId("u-1");
        dto.setUsername("u-1@example.com");
        dto.setAuthorities(List.of(role));
        CustomUserDetails user = new CustomUserDetails(dto);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private JsonNode slides(String clientId) {
        return AnswerKeySanitizer.MAPPER.valueToTree(controller.getPresentation("deck-1", clientId).getBody())
                .get("added_slides");
    }

    private static void assertReduced(JsonNode slides) {
        assertThat(slides).hasSize(4);
        assertThat(slides.get(0).has("content")).isFalse();
        assertThat(slides.get(0).at("/added_question/id").asText()).isEqualTo("q1");
        assertThat(slides.get(0).get("added_question").has("explanation_text")).isFalse();
        assertThat(slides.get(1).has("content")).isFalse();
        assertThat(slides.get(2).get("content").asText()).isEqualTo("file-3");
        assertThat(slides.get(2).get("source_id").asText()).isEqualTo("file-3");
        assertThat(slides.get(3).get("content").asText()).isEqualTo("file-4");
    }

    @Test
    void staffOfTheInstituteReadTheContentOfEverySlide() {
        signIn("TEACHER");
        JsonNode slides = slides("INST_1");
        assertThat(slides).extracting(slide -> slide.get("content").asText())
                .containsExactly("file-1", "file-2", "file-3", "file-4");
        assertThat(slides.at("/0/added_question/explanation_text/content").asText()).isEqualTo("why");
    }

    @Test
    void everyoneElseReadsItForOtherSlidesOnly() {
        assertReduced(slides(null));
        signIn("STUDENT");
        assertReduced(slides("INST_1"));
        signIn("TEACHER");
        assertReduced(slides("INST_2"));
    }
}
