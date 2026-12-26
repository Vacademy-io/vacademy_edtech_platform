package vacademy.io.community_service.feature.session.game;

import vacademy.io.community_service.feature.presentation.dto.question.PresentationSlideDto;
import vacademy.io.community_service.feature.session.dto.admin.LiveSessionDto;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory Game Show state of one session (never persisted). Writers hold the session monitor;
 * {@link #phase} reads without it, so the sets it reads are concurrent and the podium is volatile.
 */
public final class GameShowState {

    /** Results computed once and handed out again on repeat calls and learner reconnects. */
    public record Results(Map<String, Object> presenterPayload, Map<String, Map<String, Object>> learnerPayloads) {
    }

    /** Kept for slides revealed earlier: only "was revealed" is needed once the slide is left. */
    private static final Results REVEALED_EARLIER = new Results(Map.of(), Map.of());

    /** Question slides in the order they were first opened. Guarded by the session monitor. */
    private final Set<String> askedSlideIds = new LinkedHashSet<>();
    /** Slides whose answers the presenter closed (close, reveal or podium). */
    private final Set<String> closedSlideIds = ConcurrentHashMap.newKeySet();
    /** slideId -> results of its reveal. */
    private final Map<String, Results> reveals = new ConcurrentHashMap<>();
    private volatile Results podium;

    /** A question slide becomes current: (re)open it. Call while holding the session monitor. */
    public void open(String slideId) {
        askedSlideIds.add(slideId);
        closedSlideIds.remove(slideId);
        reveals.remove(slideId);
    }

    /**
     * The presenter left the slide: results of earlier reveals are never sent again (only the
     * current slide's are), so drop their payloads and keep the fact. Holds memory to one reveal.
     */
    public void forgetRevealPayloads() {
        reveals.replaceAll((id, results) -> REVEALED_EARLIER);
    }

    /** True when this call closed it. Call while holding the session monitor. */
    public boolean close(String slideId) {
        return closedSlideIds.add(slideId);
    }

    public boolean isClosed(String slideId) {
        return slideId != null && (closedSlideIds.contains(slideId) || reveals.containsKey(slideId));
    }

    /** Asked slides in open order. Call while holding the session monitor. */
    public List<String> askedSlideIds() {
        return new ArrayList<>(askedSlideIds);
    }

    public Results reveal(String slideId) {
        return slideId == null ? null : reveals.get(slideId);
    }

    public void putReveal(String slideId, Results results) {
        reveals.put(slideId, results);
    }

    public Set<String> revealedSlideIds() {
        return Collections.unmodifiableSet(reveals.keySet());
    }

    public Results podium() {
        return podium;
    }

    public void setPodium(Results results) {
        this.podium = results;
    }

    /**
     * INTRO / OPEN / CLOSED / REVEALED for a question on the current slide, PODIUM after the
     * podium, else null (CLASSIC, not live, or a slide without a question).
     */
    public String phase(LiveSessionDto session, long now) {
        if (!GameShowSettings.GAME_SHOW.equals(session.getGameMode())) {
            return null;
        }
        if (podium != null) {
            return GameShowSettings.PHASE_PODIUM;
        }
        if (!"LIVE".equals(session.getSessionStatus())) {
            return null;
        }
        PresentationSlideDto slide = currentQuestionSlide(session);
        if (slide == null) {
            return null;
        }
        if (reveals.containsKey(slide.getId())) {
            return GameShowSettings.PHASE_REVEALED;
        }
        if (closedSlideIds.contains(slide.getId())) {
            return GameShowSettings.PHASE_CLOSED;
        }
        Long openAt = session.getAnswerOpenAt();
        return openAt != null && now < openAt ? GameShowSettings.PHASE_INTRO : GameShowSettings.PHASE_OPEN;
    }

    /** The slide at the current index when it holds a question, else null. */
    public static PresentationSlideDto currentQuestionSlide(LiveSessionDto session) {
        Integer index = session.getCurrentSlideIndex();
        if (index == null || session.getSlides() == null || session.getSlides().getAddedSlides() == null) {
            return null;
        }
        List<PresentationSlideDto> slides = session.getSlides().getAddedSlides();
        if (index < 0 || index >= slides.size()) {
            return null;
        }
        PresentationSlideDto slide = slides.get(index);
        return slide != null && slide.getAddedQuestion() != null ? slide : null;
    }
}
