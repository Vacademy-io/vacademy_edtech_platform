package vacademy.io.admin_core_service.features.suborg;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportSelector;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.faculty.dto.AddUserAccessDTO;
import vacademy.io.admin_core_service.features.faculty.dto.FacultyBatchSubjectDTO;
import vacademy.io.admin_core_service.features.faculty.service.FacultyService;
import vacademy.io.admin_core_service.features.learner.dto.SubOrgTerminateRequestDTO;
import vacademy.io.admin_core_service.features.learner.service.SubOrgLearnerService;
import vacademy.io.admin_core_service.features.live_session.client.InstituteRoleUserClient;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.suborg.dto.SubOrgSubscriptionStatusDTO;
import vacademy.io.admin_core_service.features.suborg.dto.SubOrgTeamAddRequestDTO;
import vacademy.io.admin_core_service.features.suborg.dto.SubOrgTeamAssignRequestDTO;
import vacademy.io.admin_core_service.features.suborg.dto.SubOrgTeamRemoveRequestDTO;
import vacademy.io.admin_core_service.features.suborg.job.SubOrgTeamAccessExpiryJob;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgAccessScopeService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgRoleAccessService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgStatusService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgSubscriptionService;
import vacademy.io.admin_core_service.features.suborg.service.SubOrgTeamService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Database-backed proof that a sub-org member's role at the parent institute ends and returns
 * with their sub-org access, on every path: removal now, removal on a date (the nightly job),
 * deactivating and activating the sub-org, unlinking a course and ending an enrolment. The real
 * Spring context and real SQL; only auth_service is played by a table in memory.
 *
 * <p>Same harness and launch command as CommerceM1DatabaseProofIT: skipped unless
 * {@code COMMERCE_IT_PG_URL} names a database on this machine.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(SubOrgRoleAccessDatabaseProofIT.CommerceHarness.class)
@org.springframework.test.context.ContextConfiguration(initializers = SubOrgRoleAccessDatabaseProofIT.NoOtherProofConfigs.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SubOrgRoleAccessDatabaseProofIT {

    private static final String COMMERCE_PROOF = "vacademy.io.admin_core_service.features.commerce.CommerceM1DatabaseProofIT";

    /** As in ClassBoardDatabaseProofIT, for every component: keeps other tests' nested fixtures out of this context. */
    static class NoOtherProofConfigs implements
            org.springframework.context.ApplicationContextInitializer<org.springframework.context.ConfigurableApplicationContext> {
        @Override
        public void initialize(org.springframework.context.ConfigurableApplicationContext context) {
            org.springframework.beans.factory.support.BeanDefinitionRegistry registry =
                    (org.springframework.beans.factory.support.BeanDefinitionRegistry) context.getBeanFactory();
            org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider finder =
                    new org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider(false);
            finder.addIncludeFilter(new org.springframework.core.type.filter.AnnotationTypeFilter(
                    org.springframework.stereotype.Component.class));
            for (org.springframework.beans.factory.config.BeanDefinition found : finder.findCandidateComponents("vacademy.io")) {
                String name = found.getBeanClassName();
                int dollar = name == null ? -1 : name.indexOf('$');
                if (dollar < 0) continue;
                String outer = name.substring(0, dollar);
                if (!(outer.endsWith("IT") || outer.endsWith("Test")) || outer.endsWith("SubOrgRoleAccessDatabaseProofIT")) continue;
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
    @Autowired private SubOrgTeamService team;
    @Autowired private SubOrgStatusService status;
    @Autowired private SubOrgSubscriptionService subscriptions;
    @Autowired private SubOrgLearnerService learners;
    @Autowired private SubOrgTeamAccessExpiryJob expiryJob;
    @Autowired private EnrollInviteService invites;
    @Autowired private FacultyService faculty;
    @Autowired private SubOrgRoleAccessService roles;
    @Autowired private SubOrgAccessScopeService scope;
    @Autowired private org.springframework.transaction.support.TransactionTemplate tx;

    @MockBean private AuthService auth;
    @MockBean private InstituteRoleUserClient roleClient;
    @MockBean private WorkflowTriggerService workflowTriggerService;
    @MockBean private DynamicNotificationService dynamicNotificationService;
    @MockBean private AsyncEnrollmentEmailService asyncEnrollmentEmailService;

    private String inst;
    private String branch;
    private String courseA;
    private String courseB;
    private String orgInvite;
    private String partner;
    private CustomUserDetails owner;
    /** user id to the status of their ADMIN role at {@link #inst}. */
    private final Map<String, String> adminRole = new HashMap<>();
    private boolean authDown;

    @BeforeEach
    void seed() {
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE') ON CONFLICT DO NOTHING");
        inst = id();
        branch = id();
        courseA = id();
        courseB = id();
        orgInvite = id();
        partner = "partner-" + id();
        db.update("INSERT INTO institutes (id, name) VALUES (?, 'Head office')", inst);
        db.update("INSERT INTO institutes (id, name) VALUES (?, 'Branch')", branch);
        db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, 'Branch', 'ACTIVE')",
                id(), inst, branch);
        String option = id();
        db.update("INSERT INTO payment_option (id, name, status, type) VALUES (?, 'Free', 'ACTIVE', 'FREE')", option);
        db.update("INSERT INTO enroll_invite (id, name, institute_id, status, currency, tag, sub_org_id, invite_code, setting_json) "
                + "VALUES (?, 'Branch setup', ?, 'ACTIVE', 'INR', 'SUB_ORG', ?, 'CODE', ?)", orgInvite, inst, branch,
                "{\"setting\":{\"SUB_ORG_SETTING\":{\"MEMBER_COUNT\":25}}}");
        for (String course : List.of(courseA, courseB)) {
            String pkg = id();
            db.update("INSERT INTO package (id, status, package_name) VALUES (?, 'ACTIVE', 'Course')", pkg);
            db.update("INSERT INTO package_institute (id, package_id, institute_id) VALUES (?, ?, ?)", id(), pkg, inst);
            db.update("INSERT INTO package_session (id, package_id, level_id, session_id, status) "
                    + "VALUES (?, ?, 'DEFAULT', 'DEFAULT', 'ACTIVE')", course, pkg);
            db.update("INSERT INTO package_session_learner_invitation_to_payment_option (id, enroll_invite_id, "
                    + "package_session_id, payment_option_id, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    id(), orgInvite, course, option);
        }
        owner = principal("owner-" + inst);
        authDown = false;
        adminRole.clear();
        adminRole.put(owner.getUserId(), "ACTIVE");
        adminRole.put(partner, "ACTIVE");
        grant(partner, courseA);
        grant(partner, courseB);

        when(auth.getRoleMembershipsStrict(anyString())).thenAnswer(call -> {
            String held = adminRole.get(call.<String>getArgument(0));
            String since = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).toString();
            return held == null ? List.of() : List.of(Map.of("institute_id", inst, "role_id", "r1",
                    "role_name", "ADMIN", "status", held, "created_at", since));
        });
        when(auth.getActiveUserIdsByRoles(anyString(), anyList())).thenAnswer(call -> adminRole.entrySet().stream()
                .filter(e -> "ACTIVE".equals(e.getValue())).map(Map.Entry::getKey).toList());
        when(auth.updateRoleStatusForRoles(anyString(), anyString(), anyList(), anyString())).thenAnswer(call -> {
            if (authDown) throw new VacademyException("auth is down");
            adminRole.put(call.getArgument(1), call.getArgument(3));
            return 1;
        });
        when(auth.getUsersFromAuthServiceByUserIds(any())).thenAnswer(call -> call.<List<String>>getArgument(0).stream()
                .map(userId -> UserDTO.builder().id(userId).fullName("Person").email(userId + "@example.test").build())
                .toList());
        when(roleClient.findRolesOfUser(anyString(), anyString())).thenAnswer(call ->
                Optional.of("ACTIVE".equals(adminRole.get(call.<String>getArgument(1))) ? Set.of("ADMIN") : Set.of()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", inst);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }

    private static CustomUserDetails principal(String userId) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setRootUser(false);
        dto.setAuthorities(List.of("ADMIN"));
        return new CustomUserDetails(dto);
    }

    private void grant(String userId, String course) {
        faculty.grantUserAccess(AddUserAccessDTO.builder().userId(userId).packageSessionId(course).name("Asha")
                .status("ACTIVE").userType("ROOT_ADMIN").accessType("PACKAGE_SESSION").accessId(course)
                .accessPermission("FULL").linkageType("SUB_ORG").suborgId(branch).build());
    }

    private Map<String, Object> remove(String mode, String until) {
        SubOrgTeamRemoveRequestDTO request = new SubOrgTeamRemoveRequestDTO();
        request.setInstituteId(inst);
        request.setSubOrgId(branch);
        request.setUserId(partner);
        request.setMode(mode);
        request.setAccessTillDate(until);
        return team.removeTeamMember(request, owner);
    }

    private long rows(String rowStatus) {
        return db.queryForObject("SELECT count(*) FROM faculty_subject_package_session_mapping "
                + "WHERE user_id = ? AND suborg_id = ? AND status = ?", Long.class, partner, branch, rowStatus);
    }

    private void assign() {
        SubOrgTeamAssignRequestDTO request = new SubOrgTeamAssignRequestDTO();
        request.setInstituteId(inst);
        request.setSubOrgId(branch);
        request.setUserId(partner);
        team.assignExistingUser(request, owner);
    }

    @Test
    @DisplayName("removing a partner admin ends their ADMIN role; assigning them again gives it back")
    void removeNow() {
        assertEquals(List.of("ADMIN"), remove("HARD", null).get("paused_roles"));
        assertEquals("DISABLED", adminRole.get(partner));
        assertEquals(0, rows("ACTIVE"));

        assign();

        assertEquals("ACTIVE", adminRole.get(partner));
        assertTrue(rows("ACTIVE") >= 2);
    }

    @Test
    @DisplayName("when auth_service is down the removal is undone, so nobody is left with an open ADMIN role")
    void removeWhileAuthIsDown() {
        authDown = true;
        assertThrows(VacademyException.class, () -> remove("HARD", null));
        assertEquals(2, rows("ACTIVE"));
    }

    @Test
    @DisplayName("a removal on a date is carried out by the nightly job, which retries after a failure")
    void removeOnADate() {
        remove("SOFT", LocalDate.now().minusDays(2).toString());
        assertEquals("ACTIVE", adminRole.get(partner));
        assertEquals(2, rows("ACTIVE"));

        authDown = true;
        expiryJob.run();
        assertEquals(2, rows("ACTIVE"), "still limited to the branch until the role can be paused");

        authDown = false;
        expiryJob.runOnce(); // run() holds its scheduler lock for a minute
        assertEquals(0, rows("ACTIVE"));
        assertEquals("DISABLED", adminRole.get(partner));
    }

    @Test
    @DisplayName("assigning somebody again cancels their coming end date and adds no second set of rows")
    void assignCancelsTheEndDate() {
        remove("SOFT", LocalDate.now().plusDays(5).toString());
        long before = rows("ACTIVE");
        assign();
        assertEquals(0L, db.queryForObject("SELECT count(*) FROM faculty_subject_package_session_mapping "
                + "WHERE user_id = ? AND access_till_date IS NOT NULL", Long.class, partner));
        assertEquals(before, db.queryForObject("SELECT count(*) FROM faculty_subject_package_session_mapping "
                + "WHERE user_id = ? AND access_type = 'PACKAGE_SESSION' AND status = 'ACTIVE'", Long.class, partner));
    }

    @Test
    @DisplayName("deactivating the sub-org pauses its admin's role; activating restores it, but not for someone removed before")
    void deactivateAndActivate() {
        String second = "second-" + id();
        adminRole.put(second, "ACTIVE");
        grant(second, courseA);
        remove("HARD", null);

        status.deactivate(branch, inst, owner);
        assertEquals("DISABLED", adminRole.get(second));

        status.activate(branch, inst, owner);
        assertEquals("ACTIVE", adminRole.get(second));
        assertEquals("DISABLED", adminRole.get(partner));
        assertEquals("ACTIVE", adminRole.get(owner.getUserId()));
    }

    @Test
    @DisplayName("unlinking a course ends the role only of those it leaves with nothing")
    void unlinkACourse() {
        String oneCourse = "one-course-" + id();
        adminRole.put(oneCourse, "ACTIVE");
        grant(oneCourse, courseA);

        subscriptions.removeSubOrgPackageSessions(branch, inst, List.of(courseA));

        assertEquals("DISABLED", adminRole.get(oneCourse));
        assertEquals("ACTIVE", adminRole.get(partner));
    }

    @Test
    @DisplayName("ending a sub-org admin's enrolment in a course ends their dashboard access to it")
    void endEnrolment() {
        SubOrgTerminateRequestDTO request = new SubOrgTerminateRequestDTO();
        request.setInstituteId(inst);
        request.setSubOrgId(branch);
        request.setUserIds(List.of(partner));
        request.setPackageSessionId(courseA);
        learners.terminateLearners(request, owner);
        assertEquals(1, rows("ACTIVE"));
        assertEquals("ACTIVE", adminRole.get(partner));

        request.setPackageSessionId(courseB);
        learners.terminateLearners(request, owner);
        assertEquals(0, rows("ACTIVE"));
        assertEquals("DISABLED", adminRole.get(partner));
    }

    @Test
    @DisplayName("a sign-up that fails after the account was made takes its role back, and a second try returns it")
    void failedSignUp() {
        String stranger = "stranger-" + id();
        java.time.LocalDateTime started = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(t -> {
            adminRole.put(stranger, "ACTIVE");
            roles.withdrawRolesIfSignUpFails(inst, branch, stranger, List.of("ADMIN"), started);
            grant(stranger, courseA);
            throw new IllegalStateException("the gateway refused the order");
        }));
        assertEquals("DISABLED", adminRole.get(stranger));
        assertThrows(VacademyException.class, () -> roles.requireNarrowed(inst, stranger));

        tx.executeWithoutResult(t -> {
            roles.withdrawRolesIfSignUpFails(inst, branch, stranger, List.of("ADMIN"), started);
            grant(stranger, courseA);
            roles.accessGranted(branch, List.of(stranger), List.of("ADMIN"), true);
        });
        assertEquals("ACTIVE", adminRole.get(stranger));
        roles.requireNarrowed(inst, stranger);
    }

    @Test
    @DisplayName("a failed sign-up leaves a role the person already had")
    void failedSignUpOfExistingStaff() {
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(t -> {
            roles.withdrawRolesIfSignUpFails(inst, branch, owner.getUserId(), List.of("ADMIN"),
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).plusHours(1));
            throw new IllegalStateException("the gateway refused the order");
        }));
        assertEquals("ACTIVE", adminRole.get(owner.getUserId()));
    }

    @Test
    @DisplayName("the same access granted twice is one row")
    void grantTwice() {
        grant(partner, courseA);
        assertEquals(2, rows("ACTIVE"));
    }

    @Test
    @DisplayName("only the sub-org's own courses can be assigned, and nobody assigns themselves")
    void assignLimits() {
        SubOrgTeamAssignRequestDTO request = new SubOrgTeamAssignRequestDTO();
        request.setInstituteId(inst);
        request.setSubOrgId(branch);
        request.setUserId(partner);
        request.setPackageSessionIds(List.of("someone-elses-batch"));
        assertThrows(VacademyException.class, () -> team.assignExistingUser(request, owner));

        request.setPackageSessionIds(null);
        request.setUserId(owner.getUserId());
        assertThrows(VacademyException.class, () -> team.assignExistingUser(request, owner));

        request.setUserId("stranger");
        assertThrows(VacademyException.class, () -> team.assignExistingUser(request, owner));
    }

    @Test
    @DisplayName("naming the sub-org itself as the institute does not leave the parent's role behind")
    void removeNamingAnotherInstitute() {
        SubOrgTeamRemoveRequestDTO request = new SubOrgTeamRemoveRequestDTO();
        request.setInstituteId(branch);
        request.setSubOrgId(branch);
        request.setUserId(partner);
        request.setMode("HARD");
        team.removeTeamMember(request, principal(partner));
        assertEquals("DISABLED", adminRole.get(partner));
    }

    @Test
    @DisplayName("adding a removed member again gives the paused role back without a new invite")
    void addAgain() {
        remove("HARD", null);
        when(auth.findUserByEmailStrict("asha@example.test"))
                .thenReturn(Optional.of(UserDTO.builder().id(partner).build()));
        SubOrgTeamAddRequestDTO request = new SubOrgTeamAddRequestDTO();
        request.setInstituteId(inst);
        request.setSubOrgId(branch);
        request.setRoleName("ADMIN");
        request.setPackageSessionIds(List.of(courseA));
        SubOrgTeamAddRequestDTO.MemberUser person = new SubOrgTeamAddRequestDTO.MemberUser();
        person.setEmail("asha@example.test");
        person.setFullName("Asha");
        request.setUser(person);

        authDown = true;
        assertThrows(VacademyException.class, () -> team.addTeamMember(request, owner));
        assertEquals(0, rows("ACTIVE"));
        assertEquals("DISABLED", adminRole.get(partner));

        authDown = false;
        team.addTeamMember(request, owner);
        assertEquals("ACTIVE", adminRole.get(partner));
        assertEquals(List.of(courseA), db.queryForList("SELECT access_id FROM faculty_subject_package_session_mapping "
                + "WHERE user_id = ? AND status = 'ACTIVE' AND access_type = 'PACKAGE_SESSION'", String.class, partner));
    }

    @Test
    @DisplayName("a removed partner admin who is assigned again is still kept to their own sub-org")
    void assignedAgainIsStillAMember() {
        remove("HARD", null);
        assign();
        CustomUserDetails withFlag = principal(partner);
        withFlag.setRootUser(true);
        assertEquals(List.of(branch), scope.resolveVisibleSubOrgIds(withFlag, inst));
    }

    @Test
    @DisplayName("whatever fails after the role was paused or given back, role and access end up as before")
    void rollbackKeepsRoleAndAccessTogether() {
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(t -> {
            remove("HARD", null);
            throw new IllegalStateException("a later step failed");
        }));
        assertEquals(2, rows("ACTIVE"));
        assertEquals("ACTIVE", adminRole.get(partner));

        remove("HARD", null);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(t -> {
            assign();
            throw new IllegalStateException("a later step failed");
        }));
        assertEquals(0, rows("ACTIVE"));
        assertEquals("DISABLED", adminRole.get(partner));
    }

    @Test
    @DisplayName("in two sub-orgs, both switched off: switching the first back on returns the role")
    void twoSubOrgs() {
        String other = id();
        db.update("INSERT INTO institutes (id, name) VALUES (?, 'Other branch')", other);
        db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, 'Other', 'ACTIVE')",
                id(), inst, other);
        faculty.grantUserAccess(AddUserAccessDTO.builder().userId(partner).packageSessionId(courseA).name("Asha")
                .status("ACTIVE").userType("ROOT_ADMIN").accessType("PACKAGE_SESSION").accessId(courseA)
                .accessPermission("FULL").linkageType("SUB_ORG").suborgId(other).build());
        status.deactivate(branch, inst, owner);
        assertEquals("ACTIVE", adminRole.get(partner));
        status.deactivate(other, inst, owner);
        assertEquals("DISABLED", adminRole.get(partner));
        status.activate(branch, inst, owner);
        assertEquals("ACTIVE", adminRole.get(partner));
    }

    @Test
    @DisplayName("taking a sub-org's admin off their last batch ends the role too")
    void removedFromBatch() {
        for (String course : List.of(courseA, courseB)) {
            FacultyBatchSubjectDTO.SubjectAssignment gone = new FacultyBatchSubjectDTO.SubjectAssignment();
            FacultyBatchSubjectDTO.BatchSubjectAssignment batch = new FacultyBatchSubjectDTO.BatchSubjectAssignment();
            batch.setBatchId(course);
            batch.setSubjectAssignments(List.of(gone));
            FacultyBatchSubjectDTO update = new FacultyBatchSubjectDTO();
            update.setFacultyId(partner);
            update.setBatchSubjectAssignments(List.of(batch));
            assertEquals("ACTIVE", adminRole.get(partner));
            faculty.updateFacultyAssignmentsToSubjects(update, owner);
        }
        assertEquals("DISABLED", adminRole.get(partner));
    }

    @Test
    @DisplayName("an invite row alone does not keep the role once the last course is unlinked")
    void unlinkWithInviteRow() {
        String member = "member-" + id();
        adminRole.put(member, "ACTIVE");
        grant(member, courseA);
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, status, user_type, name, access_type, "
                + "access_id, linkage_type, suborg_id) VALUES (?, ?, 'ACTIVE', 'ROLE', 'Mina', 'ENROLL_INVITE', ?, 'SUB_ORG', ?)",
                id(), member, orgInvite, branch);
        subscriptions.removeSubOrgPackageSessions(branch, inst, List.of(courseA));
        assertEquals("DISABLED", adminRole.get(member));
    }

    @Test
    @DisplayName("the root flag opens the other sub-orgs to staff who look after one, never to its own admin")
    void rootFlagAndOtherSubOrgs() {
        String other = id();
        db.update("INSERT INTO institutes (id, name) VALUES (?, 'Other branch')", other);
        db.update("INSERT INTO institute_suborg (id, institute_id, suborg_id, name, status) VALUES (?, ?, ?, 'Other', 'ACTIVE')",
                id(), inst, other);
        CustomUserDetails partnerWithFlag = principal(partner);
        partnerWithFlag.setRootUser(true);
        assertEquals(List.of(branch), scope.resolveVisibleSubOrgIds(partnerWithFlag, inst));
        assertThrows(VacademyException.class, () -> scope.assertCanAccessSubOrg(partnerWithFlag, other, inst));

        String staff = "staff-" + id();
        db.update("INSERT INTO faculty_subject_package_session_mapping (id, user_id, status, user_type, access_type, "
                + "access_id, linkage_type, suborg_id) VALUES (?, ?, 'ACTIVE', 'ROLE', 'PACKAGE_SESSION', ?, 'SUB_ORG', ?)",
                id(), staff, courseA, branch);
        CustomUserDetails staffWithFlag = principal(staff);
        staffWithFlag.setRootUser(true);
        assertEquals(null, scope.resolveVisibleSubOrgIds(staffWithFlag, inst));
        scope.assertCanAccessSubOrg(staffWithFlag, other, inst);
    }

    @Test
    @DisplayName("an active sub-org's setup invite cannot be deleted, survives a plan expiry and feeds the detail view")
    void setupInvite() {
        assertThrows(VacademyException.class, () -> invites.deleteEnrollInvites(List.of(orgInvite)));
        subscriptions.deactivateScopedInvites(branch, inst);
        assertEquals("ACTIVE", db.queryForObject("SELECT status FROM enroll_invite WHERE id = ?", String.class, orgInvite));

        SubOrgSubscriptionStatusDTO view = subscriptions.getSubscriptionStatus(branch, inst);
        assertEquals("CODE", view.getInviteCode());
        assertEquals(2, view.getSeatUsages().size());
        assertEquals(25, view.getSeatUsages().get(0).getTotalSeats());
    }
}
