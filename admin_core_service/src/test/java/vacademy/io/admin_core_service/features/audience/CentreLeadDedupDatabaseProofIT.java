package vacademy.io.admin_core_service.features.audience;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportSelector;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.service.LeadDedupSettingService;
import vacademy.io.admin_core_service.features.audience.service.LeadDeduplicationService;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Database-backed proof of the "same centre" duplicate scope: the setting is saved as the admin
 * page saves it, and every check and lookup runs its real query. Also proves that the lookups of
 * the three older scopes, which now share one WHERE fragment with it, still pick the same leads.
 * Same harness and launch command as CentreReportsDatabaseProofIT; skipped unless
 * {@code COMMERCE_IT_PG_URL} is set.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(CentreLeadDedupDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = CentreLeadDedupDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CentreLeadDedupDatabaseProofIT {

    private static final String COMMERCE_PROOF = "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT";

    /** As in ClassBoardDatabaseProofIT: keeps the nested configurations and controllers of other tests out of this context. */
    static class NoOtherProofConfigs implements
            org.springframework.context.ApplicationContextInitializer<org.springframework.context.ConfigurableApplicationContext> {
        @Override
        public void initialize(org.springframework.context.ConfigurableApplicationContext context) {
            org.springframework.beans.factory.support.BeanDefinitionRegistry registry =
                    (org.springframework.beans.factory.support.BeanDefinitionRegistry) context.getBeanFactory();
            org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider finder =
                    new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
            // Component, not only Configuration: a test's nested controller is scanned in as well.
            finder.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
                    org.springframework.stereotype.Component.class));
            for (org.springframework.beans.factory.config.BeanDefinition found : finder.findCandidateComponents("vacademy.io")) {
                String name = found.getBeanClassName();
                int dollar = name == null ? -1 : name.indexOf('$');
                if (dollar < 0) continue;
                String outer = name.substring(0, dollar);
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("CentreLeadDedupDatabaseProofIT")) continue;
                String beanName = org.springframework.context.annotation.AnnotationBeanNameGenerator.INSTANCE
                        .generateBeanName(found, registry);
                if (!registry.containsBeanDefinition(beanName)) {
                    org.springframework.beans.factory.support.GenericBeanDefinition taken =
                            new org.springframework.beans.factory.support.GenericBeanDefinition();
                    taken.setBeanClassName(name);
                    taken.setFactoryMethodName("neverCreated");
                    taken.setAbstract(true);
                    taken.setLazyInit(true);
                    registry.registerBeanDefinition(beanName, taken);
                }
            }
        }
    }

    static class CommerceHarness implements ImportSelector {
        @Override
        public String[] selectImports(AnnotationMetadata metadata) {
            return new String[] { COMMERCE_PROOF + "$LocalOnly" };
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        Method m = Class.forName(COMMERCE_PROOF).getDeclaredMethod("database", DynamicPropertyRegistry.class);
        m.setAccessible(true);
        m.invoke(null, registry);
    }

    @Autowired private JdbcTemplate db;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private LeadDeduplicationService dedup;
    @Autowired private LeadDedupSettingService dedupSettings;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String inst = id();
    private final String centreA = id();
    private final String centreB = id();
    private final String batch = id();

    /** Two lists of centre A, one of centre B, two with no centre. */
    private String listA, listA2, listB, open1, open2;

    private static String id() {
        return UUID.randomUUID().toString();
    }

    @BeforeAll
    void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", inst, "Dedup Proof " + run);
        for (String centre : List.of(centreA, centreB)) {
            String name = centre.equals(centreA) ? "Alpha" : "Beta";
            db.update("INSERT INTO institutes (id, name) VALUES (?, ?)", centre, name);
            db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    id(), inst, centre, name);
        }
        String pkg = id();
        db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', 'Physics')", pkg);
        db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", id(), pkg, inst);
        db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status, name) VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE', 'A')", batch, pkg);
        staff("couA", centreA);
        staff("couB", centreB);
        staff("roams", centreA);
        staff("roams", centreB);

        listA = list("Walk-ins A", centreA);
        listA2 = list("Scholarship test A", centreA);
        listB = list("Walk-ins B", centreB);
        open1 = list("Website", null);
        open2 = list("Ads", null);

        lead("a-own", listA, "9000000001", "couA");
        lead("b-own", listB, "9000000002", "couB");
        lead("web-with-a", open1, "9000000003", "couA");
        lead("web-unowned", open1, "9000000004", null);
        lead("web-roams", open1, "9000000005", "roams");
        lead("web-with-b", open1, "9000000006", "couB");
        lead("a-list-b-owner", listA, "9000000007", "couB");
        // Owned through the enquiry's linked counsellor only, as an enquiry-desk lead is.
        String enquiry = id();
        db.update("INSERT INTO audience_response (id, audience_id, user_id, source_type, audience_status, tat_reminder_count, "
                        + "submitted_at, created_at, parent_mobile, parent_email, enquiry_id) "
                        + "VALUES (?, ?, ?, 'WEBSITE', 'ACTIVE', 0, now(), now(), '+91 90000 00008', ?, ?)",
                "web-linked-a-" + run, open1, "web-linked-a-" + run, "web-linked-a@" + run + ".test", enquiry);
        db.update("INSERT INTO linked_users (source, source_id, user_id) VALUES ('ENQUIRY', ?, ?)", enquiry, "couA-" + run);
    }

    private void staff(String user, String centre) {
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, package_session_id, name, status, "
                        + "user_type, access_type, access_id, linkage_type, suborg_id) "
                        + "VALUES (?, ?, ?, 'Staff', 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), user + "-" + run, batch, batch, centre);
    }

    private String list(String name, String centre) {
        String list = id();
        db.update("INSERT INTO audience (id, institute_id, campaign_name, campaign_type, status, sub_org_id) VALUES (?, ?, ?, 'WEBSITE', 'ACTIVE', ?)",
                list, inst, name + " " + run, centre);
        return list;
    }

    /** A lead whose response id and user id are both {@code name-run}, phone as a parent would type it. */
    private void lead(String name, String list, String phone, String owner) {
        String key = name + "-" + run;
        db.update("INSERT INTO audience_response (id, audience_id, user_id, source_type, audience_status, tat_reminder_count, "
                        + "submitted_at, created_at, parent_mobile, parent_email) "
                        + "VALUES (?, ?, ?, 'WEBSITE', 'ACTIVE', 0, now(), now(), ?, ?)",
                key, list, key, "+91 " + phone.substring(0, 5) + " " + phone.substring(5), name + "@" + run + ".test");
        db.update("INSERT INTO user_lead_profile (id, user_id, institute_id, best_score, conversion_status, assigned_counselor_id, "
                        + "campaign_count, total_timeline_events, demo_login_count, demo_attendance_count, last_calculated_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, 10, 'LEAD', ?, 1, 0, 0, 0, now(), now(), now())",
                id(), key, inst, owner == null ? null : owner + "-" + run);
    }

    /** Saves the setting the way the admin page does, then drops the five-minute cache. */
    @SuppressWarnings("unchecked")
    private void save(String scope, String field, String action, boolean matchNoCentreLeads,
            boolean noCentreMatchesAll, String... selectedLists) throws Exception {
        Map<String, Object> dedupJson = new LinkedHashMap<>();
        dedupJson.put("enabled", true);
        dedupJson.put("field", field);
        dedupJson.put("scope", scope);
        dedupJson.put("audienceIds", List.of(selectedLists));
        dedupJson.put("action", action);
        dedupJson.put("centre", Map.of("matchNoCentreLeads", matchNoCentreLeads, "noCentreMatchesAll", noCentreMatchesAll));
        dedupJson.put("repeatLead", Map.of("counsellorMode", "SAME_AS_PREVIOUS", "samePersonByPhone", true,
                "blockOwnedManualAdd", true, "blockOpenLeadManualAdd", true));
        db.update("UPDATE institutes SET setting_json = ? WHERE id = ?", objectMapper.writeValueAsString(
                Map.of("setting", Map.of("LEAD_SETTING", Map.of("key", "LEAD_SETTING", "data", Map.of("dedup", dedupJson))))),
                inst);
        ((com.github.benmanes.caffeine.cache.Cache<String, ?>) ReflectionTestUtils.getField(dedupSettings, "byInstituteId"))
                .invalidateAll();
    }

    private static final List<String> PHONES = List.of("9000000001", "9000000002", "9000000003", "9000000004",
            "9000000005", "9000000006", "9000000007", "9000000008");

    /** Which of the eight seeded phones a new enquiry into {@code list} would repeat, as "1,3,7". */
    private String repeats(String list) {
        StringBuilder found = new StringBuilder();
        for (String phone : PHONES) {
            if (dedup.checkDuplicate(inst, list, null, phone).isPresent()) {
                found.append(found.length() == 0 ? "" : ",").append(phone.substring(9));
            }
        }
        return found.toString();
    }

    private Optional<String> primary(String list, String phone) {
        return dedup.findPrimaryLead(inst, list, null, phone, "new-enquiry")
                .map(AudienceResponseRepository.PrimaryLeadRow::getResponseId)
                .map(id -> id.replace("-" + run, ""));
    }

    // ------------------------------------------------------------------ the centre scope

    @Test
    void aCentreIsCheckedAgainstItsOwnLeadsOnly() throws Exception {
        save("CENTRE", "PHONE", "REJECT", false, false);
        // Centre A: its own lists (1, 7: the list's centre wins over the counsellor's) and the
        // website leads its counsellors hold (3, and 8 through the enquiry's linked counsellor).
        assertEquals("1,3,7,8", repeats(listA2));
        // Centre B: its own list (2) and the website lead its counsellor holds (6).
        assertEquals("2,6", repeats(listB));
        // No centre: unowned (4) and a counsellor of two centres (5); the Website list itself
        // always counts in full for an enquiry into it.
        assertEquals("4,5", repeats(open2));
        assertEquals("3,4,5,6,8", repeats(open1));
        assertEquals("A lead with this phone number already exists in this centre.",
                dedup.checkDuplicate(inst, listA2, null, "9000000001").orElseThrow().rejectionMessage());
    }

    @Test
    void aCentreAlsoRepeatsLeadsOfNoCentreWhenSwitchedOn() throws Exception {
        save("CENTRE", "PHONE", "REJECT", true, false);
        assertEquals("1,3,4,5,7,8", repeats(listA2));
        assertEquals("2,4,5,6", repeats(listB));
        assertEquals("4,5", repeats(open2), "a list with no centre is not widened by this switch");
    }

    @Test
    void aListWithNoCentreIsCheckedAgainstEveryCentreWhenSwitchedOn() throws Exception {
        save("CENTRE", "PHONE", "REJECT", false, true);
        assertEquals("1,2,3,4,5,6,7,8", repeats(open2));
        assertEquals("1,3,7,8", repeats(listA2), "a centre's list is not widened by this switch");
    }

    @Test
    void emailMatchingFollowsTheSameCentreRule() throws Exception {
        save("CENTRE", "EMAIL", "ALLOW_REASSIGN", false, false);
        assertEquals(true, dedup.checkDuplicate(inst, listA2, "A-OWN@" + run + ".test", null).isPresent());
        assertEquals(false, dedup.checkDuplicate(inst, listA2, "b-own@" + run + ".test", null).isPresent());
        assertEquals(Optional.of("a-own-" + run), dedup.findPrimaryLead(inst, listA2, "a-own@" + run + ".test", null, "new")
                .map(AudienceResponseRepository.PrimaryLeadRow::getResponseId));
        assertEquals(Optional.empty(), dedup.findPrimaryLead(inst, listA2, "b-own@" + run + ".test", null, "new"));
        assertEquals(Optional.of("couA-" + run),
                dedup.findPreviousCounsellorId(inst, listA2, "web-with-a@" + run + ".test", null, "new"));
        assertEquals(Optional.empty(),
                dedup.findPreviousCounsellorId(inst, listA2, "web-with-b@" + run + ".test", null, "new"));
        assertEquals(true, dedup.findOpenLeadForManualAdd(inst, listA2, "a-own@" + run + ".test", null).isPresent());
        assertEquals(false, dedup.findOpenLeadForManualAdd(inst, listA2, "b-own@" + run + ".test", null).isPresent());
    }

    @Test
    void aRepeatStaysWithItsCentresLeadAndCounsellor() throws Exception {
        save("CENTRE", "PHONE", "ALLOW_REASSIGN", false, false);
        // The lead a repeat joins, and the counsellor it goes back to, are the centre's own.
        assertEquals(Optional.of("a-own"), primary(listA2, "9000000001"));
        assertEquals(Optional.of("web-with-a"), primary(listA2, "9000000003"));
        assertEquals(Optional.empty(), primary(listA2, "9000000002"), "centre B's lead is not centre A's repeat");
        assertEquals(Optional.empty(), primary(listB, "9000000001"));
        assertEquals(Optional.of("couA-" + run), dedup.findPreviousCounsellorId(inst, listA2, null, "9000000001", "new"));
        assertEquals(Optional.empty(), dedup.findPreviousCounsellorId(inst, listA2, null, "9000000002", "new"));
        // Same person, manual-add blocks: all inside the centre.
        assertEquals(Optional.of("a-own-" + run), dedup.findExistingLeadUserIdByPhone(inst, listA2, "9000000001"));
        assertEquals(Optional.empty(), dedup.findExistingLeadUserIdByPhone(inst, listA2, "9000000002"));
        assertEquals(Optional.of("couA-" + run), dedup.findCurrentOwnerByPhone(inst, listA2, "9000000001")
                .map(AudienceResponseRepository.LeadOwnerRow::getCounsellorId));
        assertEquals(Optional.empty(), dedup.findCurrentOwnerByPhone(inst, listA2, "9000000002"));
        assertEquals(true, dedup.findOpenLeadForManualAdd(inst, listA2, null, "9000000001").isPresent());
        assertEquals(false, dedup.findOpenLeadForManualAdd(inst, listA2, null, "9000000002").isPresent());
        // Moving or editing a lead does not collide with itself.
        assertEquals(false, dedup.checkDuplicate(inst, listA2, null, "9000000001", "a-own-" + run).isPresent());
    }

    // ------------------------------------------------------------------ the older scopes, unchanged

    @Test
    void theOlderScopesPickTheSameLeadsAsBefore() throws Exception {
        save("INSTITUTE", "PHONE", "ALLOW_REASSIGN", true, true);
        assertEquals("1,2,3,4,5,6,7,8", repeats(listA2));
        assertEquals(Optional.of("b-own"), primary(listA2, "9000000002"));
        assertEquals(Optional.of("couB-" + run), dedup.findPreviousCounsellorId(inst, listA2, null, "9000000002", "new"));
        assertEquals(Optional.of("b-own-" + run), dedup.findExistingLeadUserIdByPhone(inst, listA2, "9000000002"));
        assertEquals(true, dedup.findCurrentOwnerByPhone(inst, listA2, "9000000002").isPresent());
        assertEquals(true, dedup.findOpenLeadForManualAdd(inst, listA2, null, "9000000002").isPresent());

        save("CAMPAIGN", "PHONE", "ALLOW_REASSIGN", true, true);
        assertEquals("", repeats(listA2));
        assertEquals("1,7", repeats(listA));
        assertEquals(Optional.empty(), primary(listA2, "9000000001"));
        assertEquals(Optional.of("a-own"), primary(listA, "9000000001"));
        assertEquals(Optional.empty(), dedup.findPreviousCounsellorId(inst, listA2, null, "9000000001", "new"));
        assertEquals(Optional.empty(), dedup.findExistingLeadUserIdByPhone(inst, listA2, "9000000001"));
        assertEquals(false, dedup.findOpenLeadForManualAdd(inst, listA2, null, "9000000001").isPresent());

        save("SELECTED", "PHONE", "ALLOW_REASSIGN", true, true, listB, open1);
        assertEquals("2,3,4,5,6,8", repeats(listA2));
        assertEquals(Optional.of("b-own"), primary(listA2, "9000000002"));
        assertEquals(Optional.empty(), primary(listA2, "9000000001"));
        assertEquals(Optional.of("couB-" + run), dedup.findPreviousCounsellorId(inst, listA2, null, "9000000002", "new"));
        assertEquals(false, dedup.findCurrentOwnerByPhone(inst, listA2, "9000000001").isPresent());

        save("INSTITUTE", "EMAIL", "ALLOW_REASSIGN", false, false);
        assertEquals(Optional.of("b-own-" + run), dedup.findPrimaryLead(inst, listA2, "b-own@" + run + ".test", null, "new")
                .map(AudienceResponseRepository.PrimaryLeadRow::getResponseId));
        assertEquals(Optional.of("couB-" + run),
                dedup.findPreviousCounsellorId(inst, listA2, "b-own@" + run + ".test", null, "new"));
        assertEquals(true, dedup.findOpenLeadForManualAdd(inst, listA2, "b-own@" + run + ".test", null).isPresent());
    }
}
