package vacademy.io.admin_core_service.features.enroll_invite;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.dao.DataAccessResourceFailureException;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.Outcome;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.PackageSessionToPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.UpdateEnrollInvitePackageSessionPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.ReferralOptionDTO;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.ELSEWHERE;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.HERE;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.MODES;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.STAFF;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.invite;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.offerNaming;
import static vacademy.io.admin_core_service.features.enroll_invite.InviteRoutes.offersFor;

/**
 * The three invite routes whose body can name a referral option for a payment plan, for each
 * value of security.referral-option.mode: the rule of the referral option routes is asked about
 * the stored options the body names. What is answered, what is stored and which line is written.
 */
class InviteReferralOptionRouteTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String REFUSED = "Only staff of the institute a referral option belongs to can do this";

    /** The stored options: two of this institute, one of another, and four that belong to none. */
    private static final String OWN = "referral-1";
    private static final String OWN_IN_SMALL_LETTERS = "referral-with-its-source-in-small-letters";
    private static final String OF_ELSEWHERE = "referral-elsewhere";
    private static final String OTHER_SOURCE = "referral-of-a-campaign";
    private static final String NO_SOURCE_ID = "referral-without-source-id";
    private static final String EMPTY_SOURCE_ID = "referral-with-an-empty-source-id";
    private static final String UNKNOWN_INSTITUTE = "referral-of-an-unknown-institute";
    private static final String OF_NOBODY = "referral-of-nobody";

    private static final SignedInCaller STAFF_OF_BOTH = STAFF.with(ELSEWHERE, "BRANCH OFFICE");
    private static final SignedInCaller STAFF_ELSEWHERE =
            SignedInCaller.of("other-1").with(ELSEWHERE, "ADMIN").selecting(ELSEWHERE);

    /** The invite every request finds stored, as {@link InviteRoutes#invites()} writes it. */
    private static final String STORED = "invite-1 institute=inst-here sub_org=null name=Stored";

    private static InviteRoutes routes;

    @BeforeAll
    static void start() {
        routes = new InviteRoutes("SECURITY_REFERRAL_OPTION_MODE");
    }

    @AfterAll
    static void stop() {
        routes.close();
    }

    private static void rowsAsEveryRequestFindsThem() {
        routes.startAgain();
        EnrollInvite stored = new EnrollInvite();
        stored.setId("invite-1");
        stored.setInstituteId(HERE);
        stored.setName("Stored");
        routes.holds(stored);
        routes.holdsOption(OWN, "INSTITUTE", HERE);
        routes.holdsOption(OWN_IN_SMALL_LETTERS, "institute", HERE);
        routes.holdsOption(OF_ELSEWHERE, "INSTITUTE", ELSEWHERE);
        routes.holdsOption(OTHER_SOURCE, "CAMPAIGN", HERE);
        routes.holdsOption(NO_SOURCE_ID, "INSTITUTE", null);
        routes.holdsOption(EMPTY_SOURCE_ID, "INSTITUTE", "");
        routes.holdsOption(UNKNOWN_INSTITUTE, "INSTITUTE", "inst-of-nobody");
    }

    /** A route whose body can name a referral option, by the word a line has for it. */
    private enum Route {
        CREATE("invite-create"), UPDATE("invite-update"), PAYMENT_OPTION("invite-payment-option");

        private final String word;

        Route(String word) {
            this.word = word;
        }

        /** The invites after a request the route has served. */
        List<String> invitesWhenServed() {
            return switch (this) {
                case CREATE -> List.of(STORED, "generated-1 institute=inst-here sub_org=null name=New");
                case UPDATE -> List.of("invite-1 institute=inst-here sub_org=null name=Edited");
                case PAYMENT_OPTION -> List.of(STORED);
            };
        }
    }

    /** One request to {@code route} that gives an invite these offers, on the rows every request starts from. */
    private static Outcome send(Route route, String mode, SignedInCaller caller, List<PackageSessionToPaymentOptionDTO> offers) {
        rowsAsEveryRequestFindsThem();
        return sendOnTheseRows(route, mode, caller, offers);
    }

    private static Outcome sendOnTheseRows(Route route, String mode, SignedInCaller caller,
                                           List<PackageSessionToPaymentOptionDTO> offers) {
        EnrollInviteDTO body = invite(HERE, null);
        body.setPackageSessionToPaymentOptions(offers);
        switch (route) {
            case CREATE:
                return routes.create(mode, caller, body);
            case UPDATE:
                body.setId("invite-1");
                body.setName("Edited");
                return routes.update(mode, caller, body);
            default:
                return routes.changePaymentOptions(mode, caller, List.of(offersFor("invite-1", offers)));
        }
    }

    private static String linked(String option, int plan) {
        return option + " for plan-" + plan + " ACTIVE";
    }

    private static String line(Route route, String user, String institute, String reason, String mode) {
        return "INFO REFERRAL_OPTION_WOULD_REFUSE route=" + route.word + " user=" + user + " institute=" + institute
                + " reason=" + reason + " mode=" + mode;
    }

    /** Answered 200 inside the one transaction of the service, with the invite and these links stored. */
    private static void assertServed(Route route, Outcome served, List<String> links, String about) {
        assertEquals(200, served.status(), about);
        assertEquals(route.invitesWhenServed(), served.invites(), about);
        assertEquals(links, served.options().links(), about);
        assertEquals(1, served.transactionsBegun(), about);
    }

    /** Answered 403 in plain words before the service began its transaction; nothing is stored or written to the activity log. */
    private static void assertRefused(Outcome refused, String about) throws Exception {
        assertEquals(403, refused.status(), about);
        assertEquals(REFUSED, JSON.readTree(refused.body()).get("ex").asText(), about);
        assertNothingStored(refused, about);
    }

    private static void assertNothingStored(Outcome answered, String about) {
        assertEquals(List.of(STORED), answered.invites(), about);
        assertEquals(List.of(), answered.options().links(), about);
        assertEquals(0, answered.transactionsBegun(), about);
        assertEquals(List.of(), answered.options().readByTheSave(), about);
        assertEquals(List.of(), answered.activityRows(), about);
    }

    /** On every route every mode serves the request and stores these links, and no line is written. */
    private static void inside(SignedInCaller caller, List<PackageSessionToPaymentOptionDTO> offers, List<String> links) {
        for (Route route : Route.values()) {
            for (String mode : MODES) {
                Outcome served = send(route, mode, caller, offers);
                String about = route + " " + mode + " " + caller;
                assertServed(route, served, links, about);
                assertEquals(List.of(), served.options().lines(), about);
            }
        }
    }

    /**
     * On every route off and log serve the request alike and store these links, and log writes the
     * line; enforce answers 403, stores nothing and writes the line.
     */
    private static void outside(SignedInCaller caller, List<PackageSessionToPaymentOptionDTO> offers, List<String> links,
                                String institute, String reason) throws Exception {
        String user = caller == null ? "-" : caller.userId();
        for (Route route : Route.values()) {
            String about = route + " " + caller;
            Outcome off = send(route, "off", caller, offers);
            assertServed(route, off, links, about);
            assertEquals(List.of(), off.options().lines(), about);
            assertEquals(List.of(), off.options().asked(), about);

            Outcome logged = send(route, "log", caller, offers);
            assertServed(route, logged, links, about);
            assertEquals(off.body(), logged.body(), about);
            assertEquals(off.activityRows().size(), logged.activityRows().size(), about);
            assertEquals(List.of(line(route, user, institute, reason, "log")), logged.options().lines(), about);

            Outcome refused = send(route, "enforce", caller, offers);
            assertRefused(refused, about);
            assertEquals(List.of(line(route, user, institute, reason, "enforce")), refused.options().lines(), about);
        }
    }

    /** What an answer says: its text, or the sentence of an error answer without the time it carries. */
    private static String said(Outcome answered) throws Exception {
        return answered.body().startsWith("{") ? JSON.readTree(answered.body()).get("ex").asText() : answered.body();
    }

    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> allowlist = mockStatic(SuperAdminAuthUtil.class);
        allowlist.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(call -> userId.equals(call.getArgument(0)));
        return allowlist;
    }

    // ── an option of the caller's institute, of another institute, and none ───────────────

    @Test
    @DisplayName("an option of the caller's institute: every route links it in every mode, and no line is written")
    void anOptionOfTheCallersInstitute() {
        inside(STAFF, List.of(offerNaming(OWN)), List.of(linked(OWN, 1)));
        inside(STAFF, List.of(offerNaming(OWN, null, OWN_IN_SMALL_LETTERS)),
                List.of(linked(OWN, 1), linked(OWN_IN_SMALL_LETTERS, 3)));
    }

    @Test
    @DisplayName("an option of another institute: off and log link it, log writes the line, enforce answers 403 and "
            + "stores nothing")
    void anOptionOfAnotherInstitute() throws Exception {
        outside(STAFF, List.of(offerNaming(OF_ELSEWHERE)), List.of(linked(OF_ELSEWHERE, 1)), ELSEWHERE, "not_staff");
        outside(STAFF_ELSEWHERE, List.of(offerNaming(OWN)), List.of(linked(OWN, 1)), HERE, "not_staff");
    }

    @Test
    @DisplayName("the stored option decides: what the body says of its source is not read")
    void theStoredOptionDecides() throws Exception {
        PackageSessionToPaymentOptionDTO offer = offerNaming(OF_ELSEWHERE);
        ReferralOptionDTO said = offer.getPaymentOption().getPaymentPlans().get(0).getReferralOption();
        said.setSource("INSTITUTE");
        said.setSourceId(HERE);
        outside(STAFF, List.of(offer), List.of(linked(OF_ELSEWHERE, 1)), ELSEWHERE, "not_staff");
    }

    @Test
    @DisplayName("one option of another institute among several keeps the whole request; the options are read once, "
            + "each id once")
    void severalOptions() throws Exception {
        List<PackageSessionToPaymentOptionDTO> offers =
                List.of(offerNaming(OWN, OF_ELSEWHERE), offerNaming(OWN_IN_SMALL_LETTERS, OWN));
        List<String> links = List.of(linked(OWN, 1), linked(OF_ELSEWHERE, 2), linked(OWN_IN_SMALL_LETTERS, 1), linked(OWN, 2));
        outside(STAFF, offers, links, ELSEWHERE, "not_staff");
        for (Route route : Route.values()) {
            for (String mode : List.of("log", "enforce")) {
                Outcome answered = send(route, mode, STAFF, offers);
                assertEquals(List.of(List.of(OWN, OF_ELSEWHERE, OWN_IN_SMALL_LETTERS)), answered.options().asked(),
                        route + " " + mode);
                // Whether there is such an institute is asked for the line only.
                assertEquals(List.of(ELSEWHERE), answered.options().institutes(), route + " " + mode);
            }
        }
        inside(STAFF_OF_BOTH, offers, links);
    }

    @Test
    @DisplayName("staff of both institutes may name the options of both, whichever institute is selected")
    void staffOfBothInstitutes() {
        for (SignedInCaller staff : List.of(STAFF_OF_BOTH, STAFF_OF_BOTH.selecting(ELSEWHERE), STAFF_OF_BOTH.selecting(null))) {
            inside(staff, List.of(offerNaming(OWN, OF_ELSEWHERE)), List.of(linked(OWN, 1), linked(OF_ELSEWHERE, 2)));
        }
    }

    @Test
    @DisplayName("who works in the option's institute is decided as on the referral option routes")
    void whoWorksInTheInstitute() throws Exception {
        for (SignedInCaller other : List.of(
                SignedInCaller.of("other-2").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(ELSEWHERE),
                SignedInCaller.of("other-4").with(ELSEWHERE, "ADMIN").with(HERE, "STUDENT").selecting(HERE),
                SignedInCaller.of("other-5").with(ELSEWHERE, "ADMIN").selecting(null))) {
            outside(other, List.of(offerNaming(OWN)), List.of(linked(OWN, 1)), HERE, "not_staff");
        }
        for (SignedInCaller staff : List.of(STAFF.selecting(null),
                SignedInCaller.of("staff-2").with(HERE, "SALES OFFICE").selecting(HERE),
                SignedInCaller.of("staff-3").with(HERE, "STUDENT", "COUNSELLOR").selecting(HERE))) {
            inside(staff, List.of(offerNaming(OWN)), List.of(linked(OWN, 1)));
        }
    }

    @Test
    @DisplayName("a request without a caller is served by off and log, and refused by enforce")
    void aRequestWithoutACaller() throws Exception {
        outside(null, List.of(offerNaming(OWN)), List.of(linked(OWN, 1)), HERE, "not_staff");
    }

    @Test
    @DisplayName("an option of no institute is for a platform super admin")
    void anOptionOfNoInstitute() throws Exception {
        SignedInCaller platform = SignedInCaller.of("platform-1").selecting(HERE);
        for (String id : List.of(OTHER_SOURCE, NO_SOURCE_ID, EMPTY_SOURCE_ID, UNKNOWN_INSTITUTE)) {
            outside(STAFF, List.of(offerNaming(id)), List.of(linked(id, 1)), "-", "institute_unresolved");
            try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-1")) {
                inside(platform, List.of(offerNaming(id, OF_ELSEWHERE)), List.of(linked(id, 1), linked(OF_ELSEWHERE, 2)));
            }
        }
    }

    @Test
    @DisplayName("no option: a body whose plans name none is served alike in every mode, nothing is read and no line "
            + "is written")
    void noOption() {
        PackageSessionToPaymentOptionDTO withoutAnId = offerNaming("x");
        withoutAnId.getPaymentOption().getPaymentPlans().get(0).getReferralOption().setId(null);
        List<List<PackageSessionToPaymentOptionDTO>> bodies = List.of(
                invite(HERE, null).getPackageSessionToPaymentOptions(), // no plans at all
                List.of(offerNaming()),
                List.of(offerNaming((String) null)),
                List.of(offerNaming(""), offerNaming("  ")),
                List.of(withoutAnId));
        for (Route route : Route.values()) {
            for (List<PackageSessionToPaymentOptionDTO> offers : bodies) {
                for (String mode : MODES) {
                    Outcome served = send(route, mode, STAFF_ELSEWHERE, offers);
                    String about = route + " " + mode + " " + bodies.indexOf(offers);
                    assertServed(route, served, List.of(), about);
                    assertEquals(List.of(), served.options().lines(), about);
                    assertEquals(List.of(), served.options().asked(), about);
                    assertEquals(List.of(), served.options().institutes(), about);
                }
            }
        }
    }

    @Test
    @DisplayName("an id of no stored option is nobody's: served alike in every mode, nothing is linked and no line is "
            + "written")
    void anIdOfNoOption() {
        for (Route route : Route.values()) {
            for (String mode : MODES) {
                Outcome served = send(route, mode, STAFF_ELSEWHERE, List.of(offerNaming(OF_NOBODY)));
                String about = route + " " + mode;
                assertServed(route, served, List.of(), about);
                assertEquals(List.of(), served.options().lines(), about);
                assertEquals("off".equals(mode) ? List.of() : List.of(List.of(OF_NOBODY)), served.options().asked(), about);
                assertEquals(List.of(OF_NOBODY), served.options().readByTheSave(), about);
            }
        }
    }

    @Test
    @DisplayName("a body with empty places is answered in log and enforce as with the rule off, and no line is written")
    void aBodyWithEmptyPlaces() throws Exception {
        PackageSessionToPaymentOptionDTO withoutAPaymentOption = offerNaming(OF_ELSEWHERE);
        withoutAPaymentOption.setPaymentOption(null);
        PackageSessionToPaymentOptionDTO withAnEmptyPlan = PackageSessionToPaymentOptionDTO.builder().packageSessionId("batch-1")
                .paymentOption(PaymentOptionDTO.builder().id("option-1")
                        .paymentPlans(Arrays.asList((PaymentPlanDTO) null)).build()).build();
        for (List<PackageSessionToPaymentOptionDTO> offers : List.of(List.of(withoutAPaymentOption), List.of(withAnEmptyPlan))) {
            for (Route route : Route.values()) {
                Outcome off = send(route, "off", STAFF, offers);
                for (String mode : List.of("log", "enforce")) {
                    Outcome answered = send(route, mode, STAFF, offers);
                    String about = route + " " + mode;
                    assertEquals(off.status(), answered.status(), about);
                    assertEquals(said(off), said(answered), about);
                    assertEquals(off.transactionsBegun(), answered.transactionsBegun(), about);
                    assertEquals(List.of(), answered.options().lines(), about);
                    assertEquals(List.of(), answered.options().asked(), about);
                }
            }
        }
        // The route for the payment options of stored invites: no changes, a change without an offer, and no invite.
        UpdateEnrollInvitePackageSessionPaymentOptionDTO withoutChanges = offersFor("invite-1", List.of());
        withoutChanges.setUpdatePaymentOptions(null);
        UpdateEnrollInvitePackageSessionPaymentOptionDTO withoutAnOffer =
                offersFor("invite-1", Arrays.asList((PackageSessionToPaymentOptionDTO) null));
        for (List<UpdateEnrollInvitePackageSessionPaymentOptionDTO> body : Arrays.asList(
                List.of(withoutChanges), List.of(withoutAnOffer),
                Arrays.asList((UpdateEnrollInvitePackageSessionPaymentOptionDTO) null))) {
            rowsAsEveryRequestFindsThem();
            Outcome off = routes.changePaymentOptions("off", STAFF, body);
            for (String mode : List.of("log", "enforce")) {
                rowsAsEveryRequestFindsThem();
                Outcome answered = routes.changePaymentOptions(mode, STAFF, body);
                assertEquals(off.status(), answered.status(), mode);
                assertEquals(said(off), said(answered), mode);
                assertEquals(off.transactionsBegun(), answered.transactionsBegun(), mode);
                assertEquals(List.of(), answered.options().lines(), mode);
                assertEquals(List.of(), answered.options().asked(), mode);
            }
        }
    }

    // ── a read that fails, and where the rule asks ─────────────────────────────────────────

    @Test
    @DisplayName("a read of the rule that fails: log changes no answer and writes its own line, enforce lets nothing "
            + "through")
    void aReadThatFails() {
        List<PackageSessionToPaymentOptionDTO> offers = List.of(offerNaming(OF_ELSEWHERE));
        for (Route route : Route.values()) {
            Outcome off = send(route, "off", STAFF, offers);
            assertServed(route, off, List.of(linked(OF_ELSEWHERE, 1)), route.toString());

            for (boolean readingTheOptions : List.of(true, false)) {
                String error = readingTheOptions ? "DataAccessResourceFailureException" : "IllegalStateException";
                String about = route + " " + error;

                Outcome logged = sendWhileAReadFails(route, "log", offers, readingTheOptions);
                assertServed(route, logged, List.of(linked(OF_ELSEWHERE, 1)), about);
                assertEquals(off.body(), logged.body(), about);
                assertEquals(off.activityRows().size(), logged.activityRows().size(), about);
                assertEquals(List.of("WARN REFERRAL_OPTION_CHECK_FAILED route=" + route.word + " mode=log error=" + error),
                        logged.options().lines(), about);

                Outcome failed = sendWhileAReadFails(route, "enforce", offers, readingTheOptions);
                assertEquals(511, failed.status(), about);
                assertEquals(List.of(), failed.options().lines(), about);
                assertNothingStored(failed, about);
            }
        }
    }

    /** One request while the read of the named options, or else the lookup of an institute, ends with an error. */
    private static Outcome sendWhileAReadFails(Route route, String mode, List<PackageSessionToPaymentOptionDTO> offers,
                                               boolean readingTheOptions) {
        rowsAsEveryRequestFindsThem();
        if (readingTheOptions) {
            routes.optionReadFailsWith(new DataAccessResourceFailureException("down"));
        } else {
            routes.instituteLookupFailsWith(new IllegalStateException("down"));
        }
        return sendOnTheseRows(route, mode, STAFF, offers);
    }

    @Test
    @DisplayName("the rule reads the options before the request has begun a transaction, and they are the ones the "
            + "save reads inside its own")
    void theRuleAsksBeforeATransactionBegins() {
        List<PackageSessionToPaymentOptionDTO> offers =
                List.of(offerNaming(OWN, OF_NOBODY), offerNaming(OWN_IN_SMALL_LETTERS, OWN));
        List<String> links = List.of(linked(OWN, 1), linked(OWN_IN_SMALL_LETTERS, 1), linked(OWN, 2));
        for (Route route : Route.values()) {
            for (String mode : MODES) {
                Outcome served = send(route, mode, STAFF, offers);
                String about = route + " " + mode;
                assertServed(route, served, links, about);
                assertEquals("off".equals(mode) ? List.of() : List.of(List.of(OWN, OF_NOBODY, OWN_IN_SMALL_LETTERS)),
                        served.options().asked(), about);
                assertEquals("off".equals(mode) ? List.of() : List.of(false), served.options().openWhenAsked(), about);
                assertEquals(List.of(OWN, OF_NOBODY, OWN_IN_SMALL_LETTERS, OWN), served.options().readByTheSave(), about);
                assertEquals(List.of(true, true, true, true), served.options().openWhenRead(), about);
                assertEquals(1, served.activityRows().size(), about);
                assertEquals(List.of(), served.options().institutes(), about);
            }
        }
    }

    // ── the create route has two rules ─────────────────────────────────────────────────────

    @Test
    @DisplayName("the create route asks its two rules, and each writes its own line")
    void theTwoRulesOfTheCreateRoute() {
        rowsAsEveryRequestFindsThem();
        EnrollInviteDTO body = invite(HERE, "branch-of-elsewhere");
        body.setPackageSessionToPaymentOptions(List.of(offerNaming(OF_ELSEWHERE)));

        Outcome created = routes.create("log", STAFF, body);
        assertEquals(200, created.status());
        assertEquals(List.of(STORED, "generated-1 institute=inst-here sub_org='branch-of-elsewhere' name=New"), created.invites());
        assertEquals(List.of("WARN INVITE_SUB_ORG_OTHER_INSTITUTE route=create user=staff-1 institute=inst-here invite=- mode=log"),
                created.lines());
        assertEquals(List.of(line(Route.CREATE, "staff-1", ELSEWHERE, "not_staff", "log")), created.options().lines());
    }
}
