package vacademy.io.admin_core_service.features.learner_tracking.cbe;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.learner_tracking.cbe.dto.CbeAttemptResponse;
import vacademy.io.admin_core_service.features.learner_tracking.cbe.dto.CbeDraftRequest;
import vacademy.io.admin_core_service.features.slide.entity.Slide;
import vacademy.io.admin_core_service.features.slide.repository.SlideRepository;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CbeSlideDraftServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "learner-1";
    private static final String SLIDE = "slide-1";

    private final CbeSlideDraftRepository drafts = mock(CbeSlideDraftRepository.class);
    private final SlideRepository slides = mock(SlideRepository.class);
    private final CbeSlideDraftService service = new CbeSlideDraftService(drafts, slides, MAPPER);
    private Slide slide;

    @BeforeEach
    void setUp() {
        slide = new Slide();
        slide.setId(SLIDE);
        slide.setSourceType("QUESTION");
        slide.setStatus("PUBLISHED");
        when(slides.findById(SLIDE)).thenReturn(Optional.of(slide));
        when(drafts.upsert(anyString(), anyString(), anyString(), anyLong())).thenReturn(1);
    }

    private static CustomUserDetails learner() {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(USER);
        dto.setUsername(USER);
        dto.setRootUser(true);
        dto.setAuthorities(List.of("STUDENT"));
        return new CustomUserDetails(dto);
    }

    private static CbeDraftRequest request(String answerJson) throws Exception {
        CbeDraftRequest request = new CbeDraftRequest();
        request.setSlideId(SLIDE);
        request.setAnswer(answerJson == null ? null : MAPPER.readTree(answerJson));
        request.setSavedAtMillis(1_700_000_000_000L);
        return request;
    }

    @Test
    @DisplayName("saves the answer for the token holder with the browser time")
    void saves() throws Exception {
        String answer = "{\"parts\":{\"p_a\":{\"kind\":\"SPREADSHEET\",\"sheet\":{\"sheets\":[]}}}}";

        assertThat(service.save(request(answer), learner())).isTrue();

        verify(drafts).upsert(eq(USER), eq(SLIDE), eq(answer), eq(1_700_000_000_000L));
    }

    @Test
    @DisplayName("clear deletes the row of this learner and slide")
    void clears() {
        service.clear(USER, SLIDE);
        verify(drafts).delete(USER, SLIDE);
    }

    @Test
    @DisplayName("refuses a missing user, a missing answer or time, and an oversized answer")
    void refusesBadRequests() throws Exception {
        assertThatThrownBy(() -> service.save(request("{\"parts\":{}}"), null)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.save(request(null), learner())).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.save(request("{\"parts\":[]}"), learner()))
                .isInstanceOf(InvalidRequestException.class);
        CbeDraftRequest noTime = request("{\"parts\":{}}");
        noTime.setSavedAtMillis(null);
        assertThatThrownBy(() -> service.save(noTime, learner())).isInstanceOf(InvalidRequestException.class);
        String huge = "{\"parts\":{\"p\":{\"kind\":\"DOCUMENT\",\"html\":\"" + "x".repeat(CbeSlideDraftService.MAX_DRAFT_CHARS)
                + "\"}}}";
        assertThatThrownBy(() -> service.save(request(huge), learner())).isInstanceOf(InvalidRequestException.class);
        verify(drafts, never()).upsert(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("only live question slides take a draft")
    void onlyLiveQuestionSlides() throws Exception {
        slide.setStatus("DRAFT");
        assertThatThrownBy(() -> service.save(request("{\"parts\":{}}"), learner()))
                .isInstanceOf(ResourceNotFoundException.class);
        slide.setStatus("PUBLISHED");
        slide.setSourceType("VIDEO");
        assertThatThrownBy(() -> service.save(request("{\"parts\":{}}"), learner()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(drafts, never()).upsert(any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("reads the current draft back; a read failure never breaks my-attempts")
    void current() {
        CbeSlideDraftRepository.DraftRow row = new CbeSlideDraftRepository.DraftRow() {
            @Override
            public String getAnswerJson() {
                return "{\"parts\":{\"p_a\":{\"kind\":\"DOCUMENT\",\"html\":\"<p>wip</p>\"}}}";
            }

            @Override
            public Long getClientSavedAt() {
                return 42L;
            }
        };
        when(drafts.findCurrent(USER, SLIDE)).thenReturn(Optional.of(row));

        CbeAttemptResponse.Draft draft = service.current(USER, SLIDE);
        assertThat(draft.getSavedAtMillis()).isEqualTo(42L);
        assertThat(draft.getAnswer().at("/parts/p_a/html").asText()).isEqualTo("<p>wip</p>");

        when(drafts.findCurrent(USER, SLIDE)).thenThrow(new IllegalStateException("db down"));
        assertThat(service.current(USER, SLIDE)).isNull();
    }
}
