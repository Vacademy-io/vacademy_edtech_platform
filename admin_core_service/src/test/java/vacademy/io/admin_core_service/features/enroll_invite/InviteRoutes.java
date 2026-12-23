package vacademy.io.admin_core_service.features.enroll_invite;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vacademy.io.admin_core_service.core.GeneratedIdTable;
import vacademy.io.admin_core_service.core.LogLines;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.features.admin_activity_logs.aspect.AuditableAspect;
import vacademy.io.admin_core_service.features.admin_activity_logs.async.AsyncAuditDispatcher;
import vacademy.io.admin_core_service.features.admin_activity_logs.config.AuditProperties;
import vacademy.io.admin_core_service.features.admin_activity_logs.entity.AdminActivityLog;
import vacademy.io.admin_core_service.features.admin_activity_logs.repository.AdminActivityLogRepository;
import vacademy.io.admin_core_service.features.admin_activity_logs.service.PayloadRedactor;
import vacademy.io.admin_core_service.features.admin_activity_logs.util.AuditSpelEvaluator;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.commerce.common.CommerceLegacyGuard;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.admin_core_service.features.enroll_invite.controller.EnrollInviteController;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.PackageSessionToPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteSubOrgGuard;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInvitePaymentOptionPlanToReferralOptionService;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInviteToPaymentOptionService;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.packages.service.PackageSessionService;
import vacademy.io.admin_core_service.features.shortlink.service.ShortLinkIntegrationService;
import vacademy.io.admin_core_service.features.shortlink.service.ShortUrlManagementService;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentPlanService;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Test support: the routes of {@link EnrollInviteController} that store an invite, as the service
 * runs them, once for each value of the switch of a rule. Spring builds the controller, the rule,
 * the invite service with its transactions and the activity log advice around the routes. The rows of the
 * invites are kept in memory, and whatever else the invite service asks comes from mocks.
 */
final class InviteRoutes implements AutoCloseable {

    static final List<String> MODES = List.of("off", "log", "enforce");
    static final String ROUTE = "/admin-core-service/v1/enroll-invite";
    static final String HERE = "inst-here";
    static final String ELSEWHERE = "inst-elsewhere";
    static final SignedInCaller STAFF = SignedInCaller.of("staff-1").with(HERE, "ADMIN").selecting(HERE);

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * What one request was answered and left behind.
     *
     * @param lines                  what the rule wrote, each line with its level
     * @param invites                {@link #invites()} afterwards
     * @param lookups                how often the rule asked for a sub-organisation
     * @param openAtLookup           for each of those, whether a transaction was open
     * @param begunBeforeLookup      for each of those, how many transactions the request had begun
     * @param openAtStore            for each time an invite was stored, whether a transaction was open
     * @param transactionsBegun      how many transactions the request began: the invite service begins one
     * @param callsToTheInviteStore  every call the request made to the store of the invites
     * @param activityRows           the rows the activity log advice wrote
     */
    record Outcome(int status, String body, List<String> lines, List<String> invites, int lookups,
                   List<Boolean> openAtLookup, List<Integer> begunBeforeLookup, List<Boolean> openAtStore,
                   int transactionsBegun, int callsToTheInviteStore, List<AdminActivityLog> activityRows) {
    }

    /** Counts the transactions a request begins and says whether one is open. */
    static final class Transactions extends AbstractPlatformTransactionManager {

        private final ThreadLocal<Boolean> open = ThreadLocal.withInitial(() -> false);
        private int begun;

        @Override
        protected Object doGetTransaction() {
            return this;
        }

        @Override
        protected boolean isExistingTransaction(Object transaction) {
            return open.get();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            open.set(true);
            begun++;
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }

        @Override
        protected void doCleanupAfterCompletion(Object transaction) {
            open.set(false);
        }
    }

    /**
     * The activity log advice and transactions by annotation, as the service has them. Not a configuration
     * class: only {@link InviteRoutes} registers it.
     */
    @EnableAspectJAutoProxy
    @EnableTransactionManagement
    static class Wiring {

        @Bean
        AuditSpelEvaluator spelEvaluator() {
            return new AuditSpelEvaluator();
        }

        @Bean
        PayloadRedactor payloadRedactor() {
            return new PayloadRedactor();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }

        @Bean
        AuditProperties activityLogProperties() {
            return new AuditProperties();
        }
    }

    private final Map<String, RuleDeployment> deployments = new LinkedHashMap<>();
    private final Map<String, MockMvc> routes = new LinkedHashMap<>();
    private final Transactions transactions = new Transactions();
    private final EnrollInviteRepository inviteStore = mock(EnrollInviteRepository.class);
    private final InstituteSubOrgRepository subOrganisations = mock(InstituteSubOrgRepository.class);
    private final AdminActivityLogRepository activityStore = mock(AdminActivityLogRepository.class);
    private final LogLines log = LogLines.of(InviteSubOrgGuard.class);

    private GeneratedIdTable<EnrollInvite> invites;
    private final Set<String> links = new HashSet<>();
    private RuntimeException lookupFails;
    private final List<Boolean> openAtLookup = new ArrayList<>();
    private final List<Integer> begunBeforeLookup = new ArrayList<>();
    private final List<Boolean> openAtStore = new ArrayList<>();
    private final List<AdminActivityLog> activityRows = new ArrayList<>();

    /** One deployment for each value of {@code switchName}: off, log and enforce. */
    InviteRoutes(String switchName) {
        when(subOrganisations.existsByInstituteIdAndSuborgId(any(), any())).thenAnswer(call -> {
            openAtLookup.add(TransactionSynchronizationManager.isActualTransactionActive());
            begunBeforeLookup.add(transactions.begun);
            if (lookupFails != null) {
                throw lookupFails;
            }
            return links.contains(call.getArgument(0) + " " + call.getArgument(1));
        });
        when(inviteStore.save(any(EnrollInvite.class))).thenAnswer(call -> {
            openAtStore.add(TransactionSynchronizationManager.isActualTransactionActive());
            return invites.save(call.getArgument(0));
        });
        when(inviteStore.findById(any())).thenAnswer(call -> Optional.ofNullable(invites.row(call.getArgument(0))));
        when(activityStore.save(any(AdminActivityLog.class))).thenAnswer(call -> {
            activityRows.add(call.getArgument(0));
            return call.getArgument(0);
        });
        ShortUrlManagementService shortUrls = mock(ShortUrlManagementService.class);
        when(shortUrls.createShortUrl(any(), any(), any(), any())).thenReturn("https://short.example.com/a");
        for (String mode : MODES) {
            RuleDeployment service = RuleDeployment.with(Map.of(switchName, mode))
                    .given(transactions, inviteStore, subOrganisations, activityStore, shortUrls,
                            mock(AsyncAuditDispatcher.class), mock(CommerceLegacyGuard.class),
                            mock(PaymentOptionService.class), mock(PackageSessionEnrollInviteToPaymentOptionService.class),
                            mock(PackageSessionService.class), mock(InstituteCustomFiledService.class),
                            mock(ReferralOptionService.class), mock(PaymentPlanService.class),
                            mock(PackageSessionEnrollInvitePaymentOptionPlanToReferralOptionService.class),
                            mock(ShortLinkIntegrationService.class), mock(FacultySubjectPackageSessionMappingRepository.class),
                            mock(InstituteRepository.class), mock(InstituteSettingService.class),
                            mock(WorkflowTriggerService.class), mock(AuthService.class))
                    .start(Wiring.class, AuditableAspect.class, InviteSubOrgGuard.class, EnrollInviteService.class,
                            EnrollInviteController.class);
            deployments.put(mode, service);
            routes.put(mode, service.routes(EnrollInviteController.class));
        }
        startAgain();
    }

    /** No invite is stored, no institute has a sub-organisation and every lookup answers. */
    void startAgain() {
        invites = new GeneratedIdTable<>(EnrollInvite::getId, EnrollInvite::setId);
        links.clear();
        lookupFails = null;
    }

    /** From now on {@code subOrganisation} is one of {@code institute}. */
    void link(String institute, String subOrganisation) {
        links.add(institute + " " + subOrganisation);
    }

    /** From now on the lookup of a sub-organisation ends with {@code error}. */
    void lookupFailsWith(RuntimeException error) {
        lookupFails = error;
    }

    /** An invite that is there before a request, under the id it carries. */
    void holds(EnrollInvite invite) {
        invites.holds(invite);
    }

    /** Every stored invite, one line each: id, institute, sub-organisation and name. */
    List<String> invites() {
        return invites.ids().stream().map(id -> {
            EnrollInvite row = invites.row(id);
            return id + " institute=" + row.getInstituteId() + " sub_org=" + text(row.getSubOrgId()) + " name="
                    + row.getName();
        }).toList();
    }

    /** A text between quotes, so that an empty one and a missing one read differently. */
    private static String text(String value) {
        return value == null ? "null" : "'" + value + "'";
    }

    /** The body the invite form sends for a new invite of {@code institute}, with this sub-organisation. */
    static EnrollInviteDTO invite(String institute, String subOrganisation) {
        EnrollInviteDTO body = new EnrollInviteDTO();
        body.setId("");
        body.setInstituteId(institute);
        body.setName("New");
        body.setStatus("ACTIVE");
        body.setSubOrgId(subOrganisation);
        body.setPackageSessionToPaymentOptions(List.of(PackageSessionToPaymentOptionDTO.builder()
                .packageSessionId("batch-1").paymentOption(PaymentOptionDTO.builder().id("option-1").build()).build()));
        return body;
    }

    /** {@code POST /v1/enroll-invite} to the deployment in {@code mode}; {@code caller} null for a request without a person. */
    Outcome create(String mode, SignedInCaller caller, EnrollInviteDTO body) {
        return send(mode, caller, HttpMethod.POST, ROUTE, body);
    }

    /** {@code PUT /v1/enroll-invite/enroll-invite} to the deployment in {@code mode}. */
    Outcome update(String mode, SignedInCaller caller, EnrollInviteDTO body) {
        return send(mode, caller, HttpMethod.PUT, ROUTE + "/enroll-invite", body);
    }

    private Outcome send(String mode, SignedInCaller caller, HttpMethod method, String path, Object body) {
        log.clear();
        openAtLookup.clear();
        begunBeforeLookup.clear();
        openAtStore.clear();
        activityRows.clear();
        transactions.begun = 0;
        clearInvocations(inviteStore, subOrganisations);
        try {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, path)
                    .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
            MockHttpServletResponse answer =
                    routes.get(mode).perform(caller == null ? request : caller.send(request)).andReturn().getResponse();
            return new Outcome(answer.getStatus(), answer.getContentAsString(), log.with("INVITE_SUB_ORG_"), invites(),
                    openAtLookup.size(), List.copyOf(openAtLookup), List.copyOf(begunBeforeLookup),
                    List.copyOf(openAtStore), transactions.begun, mockingDetails(inviteStore).getInvocations().size(),
                    List.copyOf(activityRows));
        } catch (Exception e) {
            throw new AssertionError("The request was not answered", e);
        }
    }

    @Override
    public void close() {
        log.close();
        deployments.values().forEach(RuleDeployment::close);
    }
}
