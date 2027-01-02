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
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleDeployment;
import vacademy.io.admin_core_service.core.security.SignedInCaller;
import vacademy.io.admin_core_service.core.security.ValidatorWithRoleLookup;
import vacademy.io.admin_core_service.features.admin_activity_logs.aspect.AuditableAspect;
import vacademy.io.admin_core_service.features.admin_activity_logs.async.AsyncAuditDispatcher;
import vacademy.io.admin_core_service.features.admin_activity_logs.config.AuditProperties;
import vacademy.io.admin_core_service.features.admin_activity_logs.entity.AdminActivityLog;
import vacademy.io.admin_core_service.features.admin_activity_logs.repository.AdminActivityLogRepository;
import vacademy.io.admin_core_service.features.admin_activity_logs.service.PayloadRedactor;
import vacademy.io.admin_core_service.features.admin_activity_logs.util.AuditSpelEvaluator;
import vacademy.io.admin_core_service.features.audience.service.AudienceRoleAccessService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.commerce.common.CommerceLegacyGuard;
import vacademy.io.admin_core_service.features.common.service.InstituteCustomFiledService;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.enroll_invite.controller.EnrollInviteController;
import vacademy.io.admin_core_service.features.enroll_invite.dto.EnrollInviteDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.PackageSessionToPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.dto.UpdateEnrollInvitePackageSessionPaymentOptionDTO;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.entity.PackageSessionEnrollInvitePaymentOptionPlanToReferralOption;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.repository.PackageSessionEnrollInvitePaymentOptionPlanToReferralOptionRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteFormAdminNotificationService;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteReferralOptions;
import vacademy.io.admin_core_service.features.enroll_invite.service.InviteSubOrgGuard;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInvitePaymentOptionPlanToReferralOptionService;
import vacademy.io.admin_core_service.features.enroll_invite.service.PackageSessionEnrollInviteToPaymentOptionService;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.InstituteSubOrgRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.packages.service.PackageSessionService;
import vacademy.io.admin_core_service.features.shortlink.service.ShortLinkIntegrationService;
import vacademy.io.admin_core_service.features.shortlink.service.ShortUrlManagementService;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentPlanDTO;
import vacademy.io.admin_core_service.features.user_subscription.dto.ReferralOptionDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralOption;
import vacademy.io.admin_core_service.features.user_subscription.repository.CouponCodeRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.ReferralOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentPlanService;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionInstituteGuard;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

/**
 * Test support: the routes of {@link EnrollInviteController} that store an invite, as the service
 * runs them, once for each value of the switch of a rule. Spring builds the controller, the rules
 * asked there with the real institute check and the real reader of the caller's token, the invite
 * service with its transactions and the activity log advice around the routes. The rows of the invites,
 * of the referral options and of what links an option to a payment plan are kept in memory, and
 * whatever else the invite service asks comes from mocks.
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
     * @param lines                  what the sub-organisation rule wrote, each line with its level
     * @param invites                {@link #invites()} afterwards
     * @param lookups                how often the rule asked for a sub-organisation
     * @param openAtLookup           for each of those, whether a transaction was open
     * @param begunBeforeLookup      for each of those, how many transactions the request had begun
     * @param openAtStore            for each time an invite was stored, whether a transaction was open
     * @param transactionsBegun      how many transactions the request began: the invite service begins one
     * @param callsToTheInviteStore  every call the request made to the store of the invites
     * @param activityRows           the rows the activity log advice wrote
     * @param options                what the request did with referral options
     */
    record Outcome(int status, String body, List<String> lines, List<String> invites, int lookups,
                   List<Boolean> openAtLookup, List<Integer> begunBeforeLookup, List<Boolean> openAtStore,
                   int transactionsBegun, int callsToTheInviteStore, List<AdminActivityLog> activityRows, Options options) {
    }

    /**
     * What one request did with referral options.
     *
     * @param lines          what the referral option rule wrote, each line with its level
     * @param links          every link of an option to a payment plan the request stored: {@code option for plan status}
     * @param asked          the ids of each read the rule made of the options a body names
     * @param openWhenAsked  for each of those, whether a transaction was open
     * @param readByTheSave  the ids the save read, one by one
     * @param openWhenRead   for each of those, whether a transaction was open
     * @param institutes     the institutes the rule asked for, to know whether there is one
     */
    record Options(List<String> lines, List<String> links, List<List<String>> asked, List<Boolean> openWhenAsked,
                   List<String> readByTheSave, List<Boolean> openWhenRead, List<String> institutes) {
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
    private final ReferralOptionRepository optionStore = mock(ReferralOptionRepository.class);
    private final InstituteRepository institutes = mock(InstituteRepository.class);
    private final PackageSessionEnrollInvitePaymentOptionPlanToReferralOptionRepository linkStore =
            mock(PackageSessionEnrollInvitePaymentOptionPlanToReferralOptionRepository.class);
    private final ValidatorWithRoleLookup validator = new ValidatorWithRoleLookup();
    private final LogLines log = LogLines.of(InviteSubOrgGuard.class);
    private final LogLines optionLog = LogLines.of(ReferralOptionInstituteGuard.class);

    private GeneratedIdTable<EnrollInvite> invites;
    private final Set<String> links = new HashSet<>();
    private RuntimeException lookupFails;
    private final List<Boolean> openAtLookup = new ArrayList<>();
    private final List<Integer> begunBeforeLookup = new ArrayList<>();
    private final List<Boolean> openAtStore = new ArrayList<>();
    private final List<AdminActivityLog> activityRows = new ArrayList<>();

    private final Map<String, ReferralOption> options = new LinkedHashMap<>();
    private RuntimeException optionReadFails;
    private RuntimeException instituteLookupFails;
    private final List<String> optionLinks = new ArrayList<>();
    private final List<List<String>> optionsAsked = new ArrayList<>();
    private final List<Boolean> openWhenAsked = new ArrayList<>();
    private final List<String> optionsReadByTheSave = new ArrayList<>();
    private final List<Boolean> openWhenRead = new ArrayList<>();
    private final List<String> institutesAsked = new ArrayList<>();

    /** One deployment for each value of {@code switchName}: off, log and enforce. Every other switch has its default. */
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
        when(optionStore.findByIdIn(any())).thenAnswer(call -> {
            Collection<String> ids = call.getArgument(0);
            optionsAsked.add(List.copyOf(ids));
            openWhenAsked.add(TransactionSynchronizationManager.isActualTransactionActive());
            if (optionReadFails != null) {
                throw optionReadFails;
            }
            return ids.stream().map(options::get).filter(Objects::nonNull).toList();
        });
        when(optionStore.findById(any())).thenAnswer(call -> {
            optionsReadByTheSave.add(call.getArgument(0));
            openWhenRead.add(TransactionSynchronizationManager.isActualTransactionActive());
            return Optional.ofNullable(options.get(call.<String>getArgument(0)));
        });
        when(institutes.existsById(any())).thenAnswer(call -> {
            institutesAsked.add(call.getArgument(0));
            if (instituteLookupFails != null) {
                throw instituteLookupFails;
            }
            return List.of(HERE, ELSEWHERE).contains(call.<String>getArgument(0));
        });
        when(linkStore.save(any())).thenAnswer(call -> {
            PackageSessionEnrollInvitePaymentOptionPlanToReferralOption link = call.getArgument(0);
            optionLinks.add(link.getReferralOption().getId() + " for " + link.getPaymentPlan().getId() + " " + link.getStatus());
            return link;
        });
        // Every payment plan whose id starts with plan- is a stored one.
        PaymentPlanService plans = mock(PaymentPlanService.class);
        when(plans.findById(any())).thenAnswer(call -> {
            String id = call.getArgument(0);
            if (id == null || !id.startsWith("plan-")) {
                return Optional.empty();
            }
            PaymentPlan plan = new PaymentPlan();
            plan.setId(id);
            return Optional.of(plan);
        });
        ShortUrlManagementService shortUrls = mock(ShortUrlManagementService.class);
        when(shortUrls.createShortUrl(any(), any(), any(), any())).thenReturn("https://short.example.com/a");
        for (String mode : MODES) {
            RuleDeployment service = RuleDeployment.with(Map.of(switchName, mode))
                    .given(transactions, inviteStore, subOrganisations, activityStore, shortUrls, optionStore, institutes,
                            linkStore, plans, validator,
                            mock(AsyncAuditDispatcher.class), mock(CommerceLegacyGuard.class),
                            mock(PaymentOptionService.class), mock(PackageSessionEnrollInviteToPaymentOptionService.class),
                            mock(PackageSessionService.class), mock(InstituteCustomFiledService.class),
                            mock(ShortLinkIntegrationService.class), mock(FacultySubjectPackageSessionMappingRepository.class),
                            mock(InstituteSettingService.class), mock(WorkflowTriggerService.class), mock(AuthService.class),
                            mock(CouponCodeRepository.class), mock(StudentSessionInstituteGroupMappingRepository.class),
                            mock(CounselorPoolRepository.class), mock(InviteFormAdminNotificationService.class))
                    .start(Wiring.class, AuditableAspect.class, InviteSubOrgGuard.class, AudienceRoleAccessService.class,
                            InstituteStaffCheck.class, ReferralOptionInstituteGuard.class, ReferralOptionService.class,
                            PackageSessionEnrollInvitePaymentOptionPlanToReferralOptionService.class,
                            InviteReferralOptions.class, EnrollInviteService.class, EnrollInviteController.class);
            deployments.put(mode, service);
            routes.put(mode, service.routes(EnrollInviteController.class));
        }
        startAgain();
    }

    /**
     * No invite and no referral option is stored, no institute has a sub-organisation and every
     * lookup answers.
     */
    void startAgain() {
        invites = new GeneratedIdTable<>(EnrollInvite::getId, EnrollInvite::setId);
        links.clear();
        lookupFails = null;
        options.clear();
        optionReadFails = null;
        instituteLookupFails = null;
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

    /** A referral option that is there before a request. */
    void holdsOption(String id, String source, String sourceId) {
        ReferralOption option = new ReferralOption();
        option.setId(id);
        option.setName("Stored");
        option.setSource(source);
        option.setSourceId(sourceId);
        option.setStatus("ACTIVE");
        options.put(id, option);
    }

    /** From now on the rule's read of the options a body names ends with {@code error}. */
    void optionReadFailsWith(RuntimeException error) {
        optionReadFails = error;
    }

    /** From now on asking whether an institute exists ends with {@code error}. */
    void instituteLookupFailsWith(RuntimeException error) {
        instituteLookupFails = error;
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

    /**
     * A batch offered with a payment option whose plans plan-1, plan-2, ... name these referral
     * options by id, in this order; a null is a plan without one.
     */
    static PackageSessionToPaymentOptionDTO offerNaming(String... referralOptions) {
        List<PaymentPlanDTO> plans = new ArrayList<>();
        for (int i = 0; i < referralOptions.length; i++) {
            plans.add(PaymentPlanDTO.builder().id("plan-" + (i + 1)).name("Plan")
                    .referralOption(referralOptions[i] == null ? null
                            : ReferralOptionDTO.builder().id(referralOptions[i]).build())
                    .build());
        }
        return PackageSessionToPaymentOptionDTO.builder().packageSessionId("batch-1")
                .paymentOption(PaymentOptionDTO.builder().id("option-1").paymentPlans(plans).build()).build();
    }

    /** The body that gives the stored invite {@code invite} these offers in place of none. */
    static UpdateEnrollInvitePackageSessionPaymentOptionDTO offersFor(String invite, List<PackageSessionToPaymentOptionDTO> offers) {
        UpdateEnrollInvitePackageSessionPaymentOptionDTO body = new UpdateEnrollInvitePackageSessionPaymentOptionDTO();
        body.setEnrollInviteId(invite);
        List<UpdateEnrollInvitePackageSessionPaymentOptionDTO.UpdatePaymentOptionDTO> changes = new ArrayList<>();
        for (PackageSessionToPaymentOptionDTO offer : offers) {
            UpdateEnrollInvitePackageSessionPaymentOptionDTO.UpdatePaymentOptionDTO change =
                    new UpdateEnrollInvitePackageSessionPaymentOptionDTO.UpdatePaymentOptionDTO();
            change.setNewPackageSessionPaymentOption(offer);
            changes.add(change);
        }
        body.setUpdatePaymentOptions(changes);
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

    /** {@code PUT /v1/enroll-invite/enroll-invite-payment-option} to the deployment in {@code mode}. */
    Outcome changePaymentOptions(String mode, SignedInCaller caller, List<UpdateEnrollInvitePackageSessionPaymentOptionDTO> body) {
        return send(mode, caller, HttpMethod.PUT, ROUTE + "/enroll-invite-payment-option", body);
    }

    private Outcome send(String mode, SignedInCaller caller, HttpMethod method, String path, Object body) {
        log.clear();
        optionLog.clear();
        openAtLookup.clear();
        begunBeforeLookup.clear();
        openAtStore.clear();
        activityRows.clear();
        optionLinks.clear();
        optionsAsked.clear();
        openWhenAsked.clear();
        optionsReadByTheSave.clear();
        openWhenRead.clear();
        institutesAsked.clear();
        transactions.begun = 0;
        clearInvocations(inviteStore, subOrganisations);
        if (caller != null) {
            validator.knows(caller);
        }
        try {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, path)
                    .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
            MockHttpServletResponse answer =
                    routes.get(mode).perform(caller == null ? request : caller.send(request)).andReturn().getResponse();
            return new Outcome(answer.getStatus(), answer.getContentAsString(), log.with("INVITE_SUB_ORG_"), invites(),
                    openAtLookup.size(), List.copyOf(openAtLookup), List.copyOf(begunBeforeLookup),
                    List.copyOf(openAtStore), transactions.begun, mockingDetails(inviteStore).getInvocations().size(),
                    List.copyOf(activityRows),
                    new Options(optionLog.with("REFERRAL_OPTION_"), List.copyOf(optionLinks), List.copyOf(optionsAsked),
                            List.copyOf(openWhenAsked), List.copyOf(optionsReadByTheSave), List.copyOf(openWhenRead),
                            List.copyOf(institutesAsked)));
        } catch (Exception e) {
            throw new AssertionError("The request was not answered", e);
        }
    }

    @Override
    public void close() {
        log.close();
        optionLog.close();
        deployments.values().forEach(RuleDeployment::close);
    }
}
