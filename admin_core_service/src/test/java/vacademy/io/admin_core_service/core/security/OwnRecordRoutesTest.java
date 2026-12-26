package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.stereotype.Controller;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Every id a changing request can carry is either known to {@link OwnRecordIds} or named here with the
 * reason it is left out. A new route or a new field ends up in one of the two.
 */
class OwnRecordRoutesTest {

    private static final String BASE = "/admin-core-service";

    /** Name of an id, or class and name -> why it is not looked at. */
    private static final Map<String, String> LEFT_OUT = new TreeMap<>();

    private static void leftOut(String reason, String... names) {
        for (String name : names) {
            LEFT_OUT.put(name, reason);
        }
    }

    static {
        leftOut("the sub-organisation of a new invite: looked up among those of the invite's institute by its route, switch "
                + "security.invite-sub-org.mode; an update leaves the one the invite has", "EnrollInviteDTO.subOrgId");
        leftOut("not read: an invite is answered with the name and logo of its sub-organisation", "SubOrgInfoDTO.id");
        leftOut("a person: adding people has a rule of its own", "UserDTO.id", "createdByUserId", "facultyUserIds", "counselorId",
                "vendorUserId", "linkedParentId");
        leftOut("a person asked to a class, or taken off its list", "participantUserIds", "userIds", "removeUserIds",
                "individualUserIds", "deletedIndividualUserIds", "instructorUserIds");
        leftOut("a file", "fileId", "thumbnailFileId", "thumbnailId", "profilePicFileId", "courseBannerMediaId", "courseMediaId",
                "coursePreviewImageMediaId", "imageFileId", "logoFileId", "letterheadFileId", "coverFileId", "audioFileId",
                "publishedAudioFileId", "originalFileId", "mediaId", "previewId", "commaSeparatedMediaIds", "verificationDocumentFileId",
                "backgroundScoreFileId");
        leftOut("a name used by another company's service", "vendorId", "gtmContainerId", "clientId", "externalAvatarId", "voiceId");
        leftOut("only kept with the row that is saved", "aiGenVideoId", "aiRunId", "CourseCatalogueRequest.sourceId",
                "CreatePresentationDto.sourceId", "bookingTypeId", "LiveSessionStep1RequestDTO.sourceId",
                "CreateBookingRequestDTO.sourceId", "FeedbackQuestionDTO.id");
        leftOut("a room: looked up among those of the class's institute by its service", "venueId");
        leftOut("a filter: which dates of these people are free", "CheckAvailabilityRequest.sourceId",
                "CheckAvailabilityRequest.excludeSessionId");
        leftOut("a question or an option of a quiz, question or assignment slide: looked up among the slide's own rows by its "
                + "service, switch security.slide-part-ids.mode", "OptionDTO.id", "AssignmentSlideQuestionDTO.id",
                "AssignmentSlideQuestionOptionDTO.id", "QuizSlideQuestionDTO.id", "QuizSlideQuestionOptionDTO.id");
        leftOut("a text inside a slide: where a question or assignment slide looks a text up by it, among the slide's own "
                + "texts, switch security.slide-part-ids.mode; every other save writes a new text or the one its row has",
                "RichTextDataDTO.id");
        leftOut("not read: an option is saved under the question it is sent in", "assignmentSlideQuestionId", "quizSlideQuestionId");
        leftOut("a question or an option of a video slide: looked up among the slide's own rows by its service, any other "
                + "is stored under a new id", "VideoSlideQuestionDTO.id", "VideoSlideQuestionOptionDTO.id");
        leftOut("answer only", "guestId", "SlideDTO.sourceId", "BookingTypeDTO.id", "DripConditionItemDTO.id");
        leftOut("a line of the institute's own settings; the field it is for is looked at", "CustomFieldDto.id");
        leftOut("a row of our own table, looked up together with the institute", "providerAccountId");
        leftOut("its route asks for the institute it belongs to", "zoomAccountId", "postId", "catalogueId", "linkId",
                "BrandKitDTO.id", "StudioAvatarDTO.id", "/vimotion/v1/avatars/{id}", "/vimotion/v1/brand-kits/{id}",
                "/vimotion/v1/brand-kits/{id}/set-default");
        leftOut("its route looks it up inside the record named with it", "historyId", "recordingId", "parentId", "SubjectNode.id",
                "ModuleNode.id", "ChapterNode.id", "SubgroupDTO.id");
        leftOut("a filter of a list for one institute", "SessionSearchRequest.batchIds", "SessionSearchRequest.bookingTypeIds",
                "SessionSearchRequest.instructorUserIds", "SessionSearchRequest.scheduleIds", "SessionSearchRequest.sessionIds",
                "SessionSearchRequest.sourceId", "SessionSearchRequest.userIds");
        leftOut("ReferralOptionController has a rule of its own, switch security.referral-option.mode; an invite route asks "
                + "that rule about the stored option a payment plan of its body names; in any other body it is not read",
                "ReferralOptionDTO.id");
        leftOut("ReferralOptionController has a rule of its own; in any other body it is not read", "ReferralOptionDTO.sourceId");
        leftOut("of the assessment service; ASSESSMENT_IN_SLIDES on the route that removes its slides", "assessmentId");
    }

    /** Bodies that are a bare list and are not looked at here. */
    private static final Set<String> LISTS_ASKED_ELSEWHERE = Set.of(
            "/course/v1/delete-courses", "/v1/payment-option", "/level/v1/delete-level", "/sessions/v1/delete-sessions",
            "/v1/product-page/{productPageId}/custom-fields/order");

    private static final AntPathMatcher PATHS = new AntPathMatcher();
    private static final CallerRouteRules RULES = new CallerRouteRules(mock(InstituteAccessValidator.class),
            mock(RecordInstituteResolver.class), mock(GuardianAccessGuard.class), "enforce");

    /** Unknown id -> the routes that carry it. */
    private static final Map<String, Set<String>> UNKNOWN = new TreeMap<>();
    private static final Set<String> USED = new HashSet<>();
    private static final Set<String> CHANGING = new TreeSet<>();
    private static final Set<String> LISTS = new TreeSet<>();

    @BeforeAll
    static void readTheControllers() throws Exception {
        ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AnnotationTypeFilter(Controller.class));
        for (BeanDefinition found : scan.findCandidateComponents("vacademy.io.admin_core_service")) {
            Class<?> controller = Class.forName(found.getBeanClassName(), false, OwnRecordRoutesTest.class.getClassLoader());
            RequestMapping type = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null || mapping.method().length == 0) {
                    continue;
                }
                for (String prefix : paths(type)) {
                    for (String path : paths(mapping)) {
                        String whole = ("/" + prefix + "/" + path).replaceAll("/+", "/").replaceAll("/$", "");
                        if (whole.startsWith(BASE) && RULES.isChange(mapping.method()[0].name(), whole.substring(BASE.length()))) {
                            CHANGING.add(whole.substring(BASE.length()));
                            read(whole.substring(BASE.length()), method);
                        }
                    }
                }
            }
        }
    }

    private static List<String> paths(RequestMapping mapping) {
        return mapping == null || mapping.path().length == 0 ? List.of("") : Arrays.asList(mapping.path());
    }

    private static void read(String route, Method method) {
        for (Parameter parameter : method.getParameters()) {
            RequestParam param = AnnotatedElementUtils.findMergedAnnotation(parameter, RequestParam.class);
            PathVariable part = AnnotatedElementUtils.findMergedAnnotation(parameter, PathVariable.class);
            // A text parameter without an annotation is read from the address too.
            boolean plain = parameter.getAnnotations().length == 0 && OwnRecordIds.isText(parameter.getType());
            if (param != null || part != null || plain) {
                String given = param != null ? param.name() : part != null ? part.name() : "";
                inAddress(route, StringUtils.hasText(given) ? given : parameter.getName());
            }
            if (parameter.isAnnotationPresent(RequestBody.class)) {
                ResolvableType body = ResolvableType.forType(parameter.getParameterizedType());
                Class<?> of = body.isArray() ? body.getComponentType().resolve() : body.asCollection().getGeneric(0).resolve();
                if (of == String.class) {
                    LISTS.add(route);
                }
                inBody(route, body, new HashSet<>());
            }
        }
    }

    private static boolean isId(String name) {
        return name.equals("id") || name.matches(".*[a-z](Id|Ids|_id|_ids)");
    }

    private static void inAddress(String route, String name) {
        boolean known = OwnRecordIds.NAMES.containsKey(name)
                || OwnRecordIds.ROUTES.entrySet().stream().anyMatch(id -> PATHS.match(id.getKey(), route) && id.getValue().getKey().equals(name))
                || OwnRecordIds.PAIRS_IN_ADDRESS.entrySet().stream().anyMatch(id -> PATHS.match(id.getKey(), route) && id.getValue().id().equals(name));
        note(known, route, name, "id".equals(name) ? route : name);
    }

    private static void inBody(String route, ResolvableType type, Set<Class<?>> above) {
        Class<?> of = type.resolve();
        if (of == null || OwnRecordIds.isText(of)) {
            return;
        }
        if (type.isArray()) {
            inBody(route, type.getComponentType(), above);
            return;
        }
        for (ResolvableType part : type.getGenerics()) {
            inBody(route, part, above);
        }
        if (!above.add(of)) {
            return;
        }
        OwnRecordIds.properties(of).forEach((name, read) -> {
            boolean known = "id".equals(name) ? OwnRecordIds.CLASSES.containsKey(of) : OwnRecordIds.NAMES.containsKey(name)
                    || "parentId".equals(name) && OwnRecordIds.PARENTS.containsKey(of)
                    || OwnRecordIds.PAIRS.containsKey(of) && OwnRecordIds.PAIRS.get(of).id().equals(name);
            if (!note(known, route, name, of.getSimpleName() + "." + name)) {
                inBody(route, ResolvableType.forMethodReturnType(read), above);
            }
        });
    }

    /** True when the name is one of an id. */
    private static boolean note(boolean known, String route, String name, String full) {
        if (!isId(name)) {
            return false;
        }
        String reason = LEFT_OUT.containsKey(full) ? full : LEFT_OUT.containsKey(name) ? name : null;
        if (!known && reason == null) {
            UNKNOWN.computeIfAbsent(full, k -> new TreeSet<>()).add(route);
        } else if (reason != null) {
            USED.add(reason);
        }
        return true;
    }

    @Test
    @DisplayName("every id in the address and in the body of a changing request is known, or left out for a reason")
    void everyIdIsKnown() {
        assertTrue(CHANGING.size() > 100, "the controllers were read: " + CHANGING.size());
        assertEquals(Map.of(), UNKNOWN);
    }

    @Test
    @DisplayName("every body that is a bare list is known by its route, or asked for in its service")
    void everyListIsKnown() {
        Set<String> all = new TreeSet<>(OwnRecordIds.LISTS.keySet());
        all.addAll(LISTS_ASKED_ELSEWHERE);
        assertEquals(all, LISTS);
    }

    @Test
    @DisplayName("nothing is named here, or in the tables for one route, that no request carries")
    void nothingIsLeftOver() {
        Set<String> unused = new TreeSet<>(LEFT_OUT.keySet());
        unused.removeAll(USED);
        assertEquals(Set.of(), unused);
        for (String route : OwnRecordIds.ROUTES.keySet()) {
            assertTrue(CHANGING.contains(route), route);
        }
        for (String area : OwnRecordIds.PAIRS_IN_ADDRESS.keySet()) {
            assertTrue(CHANGING.stream().anyMatch(route -> PATHS.match(area, route)), area);
        }
    }
}
