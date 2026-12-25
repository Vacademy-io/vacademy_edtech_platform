package vacademy.io.admin_core_service.features.slide_simulation;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.slide.dto.AddDocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.dto.DocumentSlideDTO;
import vacademy.io.admin_core_service.features.slide.entity.DocumentSlide;
import vacademy.io.admin_core_service.features.slide.enums.SlideStatus;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Instant;

/**
 * The rules that keep a Simulation slide a simulation, wherever its row is written.
 *
 * <p>The kind of a document slide is one column with no draft copy, and the save routes
 * take it from the request. Without these rules a save that names another kind (an old
 * browser tab, a reused id) would turn a live simulation into something else, or the
 * other way round, and anything could be stored as its manifest.
 *
 * <p>Every refusal is a 400. A 409 would be offered to staff as "publish anyway", and the
 * force flags that follow it open none of these rules.
 */
@Component
@RequiredArgsConstructor
public class SimulationSlideGuard {

    static final String IS_SIMULATION = "This slide is a simulation. Reload the page and try again.";
    static final String NOT_SIMULATION = "This slide is not a simulation. Reload the page and try again.";
    static final String ALREADY_EXISTS = "This slide already exists. Reload the page and try again.";
    static final String COMPLETES_ITSELF = "A simulation completes when you finish it.";
    static final String NEEDS_ITS_SIMULATION = "A slide becomes a simulation only in a save that carries the "
            + "simulation.";
    static final String PUBLISH_TO_CHANGE = "This slide is published. It becomes a simulation only when the "
            + "simulation is published.";
    static final String NEEDS_ITS_CONTENT = "A simulation becomes another kind of slide only in a save that "
            + "carries that slide's content.";
    static final String PUBLISH_TO_CHANGE_BACK = "This slide is published. It becomes another kind of slide only "
            + "when that slide's content is published.";
    static final String NOT_A_SIMULATION_VERSION = "This version is not a simulation, so it cannot be restored.";

    private final SlideSimStore store;

    /**
     * Before a save changes a stored document slide. Checks a change of kind, and for a
     * slide that is (or now becomes) a simulation puts the server's own copy of the
     * manifest on the request in place of what was sent.
     *
     * @param stored            the row as it is, before the request's kind is copied onto it
     * @param status            the status this save asks for
     * @param slideStatusBefore the slide's status before this save
     */
    public void beforeUpdate(DocumentSlide stored, DocumentSlideDTO request, String status,
                             String slideStatusBefore) {
        boolean was = SimulationManifest.KIND.equals(stored.getType());
        boolean willBe = SimulationManifest.KIND.equals(
                StringUtils.hasLength(request.getType()) ? request.getType() : stored.getType());
        if (!was && !willBe) return;
        boolean publishing = SlideStatus.PUBLISHED.name().equalsIgnoreCase(status);
        if (was && !willBe) {
            // With the flag this is the way back: the slide becomes another kind, under that kind's rules.
            if (!request.isAllowTypeChange()) throw refused(IS_SIMULATION);
            requireWholeChange(stored, request, publishing, slideStatusBefore, NEEDS_ITS_CONTENT,
                    PUBLISH_TO_CHANGE_BACK);
            return;
        }
        if (!was) {
            if (!request.isAllowTypeChange()) throw refused(NOT_SIMULATION);
            requireWholeChange(stored, request, publishing, slideStatusBefore, NEEDS_ITS_SIMULATION,
                    PUBLISH_TO_CHANGE);
        }

        // What another kind stored is not a manifest: no sign-off record is carried over from it.
        String storedManifest = was ? firstText(stored.getData(), stored.getPublishedData()) : null;
        SimulationManifest.Stamp who = whoIsSaving();
        request.setData(StringUtils.hasText(request.getData())
                ? normalised(request.getData(), storedManifest, who, false) : null);
        if (publishing) {
            // A publish with no content of its own publishes the stored draft.
            String toPublish = StringUtils.hasText(request.getPublishedData()) ? request.getPublishedData()
                    : storedManifest;
            request.setPublishedData(normalised(toPublish, storedManifest, who, true));
        }
        request.setTotalPages(null);
        request.setPublishedDocumentTotalPages(null);
        // The two guards against lost content compare rich text. Here the manifest check has already answered.
        request.setForcePublish(true);
        request.setForceOverwrite(true);
    }

    /**
     * A slide changes kind only on purpose (no app sends the flag), in either direction, and
     * never in a way learners could see half done. The kind is one column with no draft
     * copy: it changes at once for the draft and the published copy together. So the save
     * that changes it must carry the content of the new kind, and on a slide learners can
     * see it must be a publish that carries it.
     *
     * @param needsContent   the refusal when the save does not carry the new kind's content
     * @param publishToChange the refusal when a slide learners can see is not being published
     */
    private void requireWholeChange(DocumentSlide stored, DocumentSlideDTO request, boolean publishing,
                                    String slideStatusBefore, String needsContent, String publishToChange) {
        if (publishing) {
            if (!StringUtils.hasText(request.getPublishedData())) throw refused(needsContent);
            return;
        }
        boolean published = StringUtils.hasText(stored.getPublishedData()) || isLive(slideStatusBefore)
                || store.documentIsLive(stored.getId());
        if (published) throw refused(publishToChange);
        if (!StringUtils.hasText(request.getData())) throw refused(needsContent);
    }

    /** A page count would let page views complete the slide, so a simulation never has one. */
    public void beforeSave(DocumentSlide row) {
        if (!SimulationManifest.KIND.equals(row.getType())) return;
        row.setTotalPages(null);
        row.setPublishedDocumentTotalPages(null);
    }

    /**
     * Before the "new slide" route writes its rows. That route builds them from the ids in
     * the request, so ids that are already in use would be overwritten, kind included: it
     * is refused whenever a simulation is on either side. A simulation that is truly new
     * gets its manifest checked like any other save.
     */
    public void beforeAdd(AddDocumentSlideDTO request) {
        DocumentSlideDTO document = request.getDocumentSlide();
        if (document == null) return;
        boolean simulation = SimulationManifest.KIND.equals(document.getType());
        String storedDocument = StringUtils.hasText(document.getId())
                ? store.documentKind(document.getId()).orElse(null) : null;
        String storedSlide = StringUtils.hasText(request.getId())
                ? store.documentKindOfSlide(request.getId()).orElse(null) : null;
        if (overwrites(simulation, storedDocument) || overwrites(simulation, storedSlide)) {
            throw refused(ALREADY_EXISTS);
        }
        if (!simulation) return;
        // Any status but DRAFT publishes the content at once.
        boolean draft = SlideStatus.DRAFT.name().equals(request.getStatus());
        document.setData(normalised(document.getData(), null, whoIsSaving(), !draft));
        document.setTotalPages(null);
        document.setPublishedDocumentTotalPages(null);
    }

    /** @param storedKind the kind of the row already there; null when there is none */
    private static boolean overwrites(boolean simulation, String storedKind) {
        return storedKind != null && (simulation || SimulationManifest.KIND.equals(storedKind));
    }

    /**
     * What a restore from history may write as the draft. For a simulation that is the
     * server's own copy of the old manifest; an old value that is not a manifest (the page
     * the slide held before it became a simulation) is refused. A sign-off record is never
     * brought back from history: it stays only while it is the one the slide holds now.
     */
    public String restoredDraft(DocumentSlide stored, String value) {
        if (!SimulationManifest.KIND.equals(stored.getType())) return value;
        SimulationManifest.Normalised draft = SimulationManifest.normalise(value,
                firstText(stored.getData(), stored.getPublishedData()), null, false);
        if (!draft.ok()) throw refused(NOT_A_SIMULATION_VERSION);
        return draft.json();
    }

    /**
     * A learner cannot mark a simulation complete by hand: it completes when its parts are
     * played to the end. The slide is looked up, because the kind a request names proves nothing.
     */
    public void refuseHandCompletion(String slideId) {
        if (StringUtils.hasText(slideId)
                && store.slideKind(slideId).filter(SlideSimStore.SlideKind::simulation).isPresent()) {
            throw refused(COMPLETES_ITSELF);
        }
    }

    private static boolean isLive(String slideStatus) {
        return SlideStatus.PUBLISHED.name().equalsIgnoreCase(slideStatus)
                || SlideStatus.UNSYNC.name().equalsIgnoreCase(slideStatus);
    }

    private static String firstText(String first, String second) {
        return StringUtils.hasText(first) ? first : second;
    }

    private static String normalised(String incoming, String stored, SimulationManifest.Stamp who,
                                     boolean forPublish) {
        SimulationManifest.Normalised result = SimulationManifest.normalise(incoming, stored, who, forPublish);
        if (!result.ok()) throw refused(result.problem());
        return result.json();
    }

    /** The signed-in person, for the stamp on a sign-off; null when the save has none. */
    private static SimulationManifest.Stamp whoIsSaving() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof CustomUserDetails user) {
            return new SimulationManifest.Stamp(user.getUserId(), user.getFullName(), Instant.now());
        }
        return null;
    }

    private static VacademyException refused(String why) {
        return new VacademyException(HttpStatus.BAD_REQUEST, why);
    }
}
