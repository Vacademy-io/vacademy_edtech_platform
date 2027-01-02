package vacademy.io.admin_core_service.features.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.AdminCoreServiceApplication;
import vacademy.io.admin_core_service.features.auth_service.service.AsyncEnrollmentEmailService;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.capabilities.service.CapabilityResolver;
import vacademy.io.admin_core_service.features.commerce.catalogue.controller.CommerceProductMediaController;
import vacademy.io.admin_core_service.features.commerce.catalogue.dto.ProductRequest;
import vacademy.io.admin_core_service.features.commerce.catalogue.dto.ProductTranslationDTO;
import vacademy.io.admin_core_service.features.commerce.catalogue.dto.VariantRequest;
import vacademy.io.admin_core_service.features.commerce.catalogue.service.CommerceProductService;
import vacademy.io.admin_core_service.features.commerce.document.controller.CommerceDocumentSeriesController;
import vacademy.io.admin_core_service.features.commerce.document.dto.DocumentSeriesDTO;
import vacademy.io.admin_core_service.features.commerce.document.service.CommerceDocumentSeriesService;
import vacademy.io.admin_core_service.features.commerce.document.service.SeriesReadiness;
import vacademy.io.admin_core_service.features.commerce.label.controller.CommercePrintSettingsController;
import vacademy.io.admin_core_service.features.commerce.media.CommerceRenditionClient;
import vacademy.io.admin_core_service.features.commerce.order.checkout.CheckoutException;
import vacademy.io.admin_core_service.features.commerce.order.payment.CommercePaidOrderReconcileJob;
import vacademy.io.admin_core_service.features.commerce.order.payment.CommercePaymentGuard;
import vacademy.io.admin_core_service.features.commerce.order.checkout.CommerceCheckoutService;
import vacademy.io.admin_core_service.features.commerce.order.controller.CommerceShippingRuleController;
import vacademy.io.admin_core_service.features.commerce.order.desk.CommerceStaffOrderService;
import vacademy.io.admin_core_service.features.commerce.order.desk.dto.StaffOrderRequest;
import vacademy.io.admin_core_service.features.commerce.order.dto.CartPriceRequest;
import vacademy.io.admin_core_service.features.commerce.order.dto.CartPriceSnapshot;
import vacademy.io.admin_core_service.features.commerce.order.dto.CheckoutRequest;
import vacademy.io.admin_core_service.features.commerce.order.dto.ShippingRuleDTO;
import vacademy.io.admin_core_service.features.commerce.order.payment.CommercePaymentSetupController;
import vacademy.io.admin_core_service.features.commerce.order.payment.CommercePaymentSetupService;
import vacademy.io.admin_core_service.features.commerce.order.service.CommerceOrderService;
import vacademy.io.admin_core_service.features.commerce.pos.dto.PosDtos;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosCorrectionService;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosRegisterService;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosSaleService;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosSessionService;
import vacademy.io.admin_core_service.features.commerce.pos.service.PosSettingsService;
import vacademy.io.admin_core_service.features.commerce.returns.dto.ReturnDtos;
import vacademy.io.admin_core_service.features.commerce.returns.service.CommerceReturnService;
import vacademy.io.admin_core_service.features.commerce.security.CommerceAccessDeniedException;
import vacademy.io.admin_core_service.features.commerce.shipment.dto.ShipmentDtos;
import vacademy.io.admin_core_service.features.commerce.shipment.service.CommerceShipmentService;
import vacademy.io.admin_core_service.features.commerce.stock.dto.LocationRequest;
import vacademy.io.admin_core_service.features.commerce.stock.dto.ReceiptRequest;
import vacademy.io.admin_core_service.features.commerce.stock.service.StockLocationService;
import vacademy.io.admin_core_service.features.commerce.stock.service.StockReceiptService;
import vacademy.io.admin_core_service.features.commerce.storefront.controller.CommerceCheckoutSettingsController;
import vacademy.io.admin_core_service.features.commerce.storefront.controller.CommerceStorefrontSettingsController;
import vacademy.io.admin_core_service.features.commerce.storefront.redirect.SiteRedirectAdminController;
import vacademy.io.admin_core_service.features.commerce.storefront.redirect.SiteRedirectDtos;
import vacademy.io.admin_core_service.features.commerce.storefront.redirect.SiteRedirectResolver;
import vacademy.io.admin_core_service.features.commerce.storefront.service.StorefrontSnapshotLoader;
import vacademy.io.admin_core_service.features.commerce.tax.dto.TaxClassDTO;
import vacademy.io.admin_core_service.features.commerce.tax.dto.TaxRateRuleDTO;
import vacademy.io.admin_core_service.features.commerce.tax.dto.TaxSettingDTO;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxClassService;
import vacademy.io.admin_core_service.features.commerce.tax.service.CommerceTaxSettingService;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification.service.DynamicNotificationService;
import vacademy.io.admin_core_service.features.notification_service.service.PaymentNotificatonService;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Database-backed proof of the shop settings screens (settings build, lane T) on a local
 * Postgres with the real Flyway chain and the real Spring context: every call goes through the
 * real controller or service and the real commerce guard, and the result is read back from the
 * tables. Cases R1-R2 (returns), S1-S5 (shipping, COD, checkout settings), D1-D4 (document
 * series), P1-P3 (payments), L1-L2 (print settings), F1-F3 (storefront settings), T1-T2 (who and
 * which features), plus the extras the build records name.
 *
 * <p>Shop A sells online, at the counter and from stock (returns, shipping, COD, print and
 * storefront settings); shop B is a counter-only shop (series and counter payment modes); further
 * shops are made fresh where a case needs an empty one. Skipped unless {@code COMMERCE_IT_PG_URL}
 * names a database on this machine; nothing leaves the machine. Test data only.
 */
@SpringBootTest(classes = AdminCoreServiceApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(CommerceM1DatabaseProofIT.LocalOnly.class)
@EnabledIfEnvironmentVariable(named = "COMMERCE_IT_PG_URL", matches = "jdbc:postgresql://(127\\.0\\.0\\.1|localhost)[:/].*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CommerceShopSettingsDatabaseProofIT {

    private static final String SELLER_GSTIN = "09AAACH7409R1ZZ";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        CommerceM1DatabaseProofIT.database(registry);
        registry.add("commerce.order-token.secret", () -> "local-proof-only-not-a-secret");
        registry.add("commerce.turnstile.required", () -> "false");
        // Parallel saves and sales below; the default pool of the proof (8) is for one thread.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "40");
    }

    @Autowired private JdbcTemplate db;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CapabilityResolver capabilityResolver;
    @Autowired private CommerceProductService productService;
    @Autowired private StockLocationService locationService;
    @Autowired private StockReceiptService receiptService;
    @Autowired private CommerceTaxSettingService taxSettingService;
    @Autowired private CommerceTaxClassService taxClassService;
    @Autowired private CommerceDocumentSeriesService seriesService;
    @Autowired private StorefrontSnapshotLoader snapshotLoader;
    @Autowired private CommerceOrderService orderService;
    @Autowired private CommerceCheckoutService checkoutService;
    @Autowired private CommerceStaffOrderService staffOrders;
    @Autowired private CommerceShipmentService shipments;
    @Autowired private CommerceReturnService returns;
    @Autowired private PosRegisterService registers;
    @Autowired private PosSessionService sessions;
    @Autowired private PosSaleService sales;
    @Autowired private PosSettingsService posSettings;
    @Autowired private PosCorrectionService corrections;
    @Autowired private CommercePaymentGuard paymentGuard;
    @Autowired private CommercePaidOrderReconcileJob reconcileJob;
    @Autowired private CommerceCheckoutSettingsController checkoutSettings;
    @Autowired private CommerceShippingRuleController shippingRule;
    @Autowired private CommerceDocumentSeriesController seriesController;
    @Autowired private CommercePaymentSetupController paymentSetup;
    @Autowired private CommercePrintSettingsController printSettings;
    @Autowired private CommerceStorefrontSettingsController storefrontSettings;
    @Autowired private CommerceProductMediaController mediaController;
    @Autowired private SiteRedirectAdminController redirects;
    @Autowired private SiteRedirectResolver redirectResolver;

    @MockBean private AuthService authService;
    @MockBean private InvoiceService invoiceService;
    @MockBean private WorkflowTriggerService workflowTriggerService;
    @MockBean private PaymentNotificatonService paymentNotificatonService;
    @MockBean private DynamicNotificationService dynamicNotificationService;
    @MockBean private AsyncEnrollmentEmailService asyncEnrollmentEmailService;
    @MockBean private MediaService mediaService;
    @MockBean private CommerceRenditionClient renditionClient;

    private final String instA = UUID.randomUUID().toString();
    private final String instB = UUID.randomUUID().toString();
    private final String run = instA.substring(0, 8);
    private final AtomicInteger keys = new AtomicInteger();
    private final AtomicInteger phones = new AtomicInteger(100);

    private final String adminId = "admin-" + run;
    private CustomUserDetails admin;
    private CustomUserDetails managerAll;   // M with the all-locations scope (institute-wide)
    private CustomUserDetails managerLoc;   // M at one location of each shop
    private CustomUserDetails managerOther; // M at shop B's second location only
    private CustomUserDetails managerNone;  // M with no location and no scope
    private CustomUserDetails cashier;
    private CustomUserDetails warehouse;
    private CustomUserDetails accountant;
    private CustomUserDetails learner;

    // Shop A
    private String onlineA;
    private String taxClassA;
    private String cheaper;   // 1499.00
    private String exact;     // 1500.00
    private String plain;     // 450.00, the returns
    // Shop B
    private String storeB;
    private String store2B;
    private String registerB;
    private String register2B;
    private String sessionB;
    private String itemB;     // 450.00
    private String seriesTs;
    private String seriesTt;

    @BeforeEach
    void local() {
        when(authService.createUserFromAuthServiceForLearnerEnrollment(any(UserDTO.class), anyString(), anyBoolean()))
                .thenAnswer(call -> {
                    UserDTO asked = call.getArgument(0);
                    UserDTO user = new UserDTO();
                    user.setId("buyer-" + Integer.toHexString(String.valueOf(asked.getEmail()).hashCode()) + "-" + run);
                    return user;
                });
        when(authService.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of());
        when(authService.getInstituteRoles(anyString(), anyList())).thenAnswer(call -> {
            List<String> ids = call.getArgument(1);
            Map<String, List<String>> roles = new HashMap<>();
            for (String id : ids) {
                if (id.equals(adminId)) {
                    roles.put(id, List.of("ADMIN"));
                }
            }
            return roles;
        });
        header(instA);
        admin = user(adminId, "ADMIN");
        managerAll = user("mall-" + run, "COMMERCE_STORE_MANAGER");
        managerLoc = user("mloc-" + run, "COMMERCE_STORE_MANAGER");
        managerOther = user("moth-" + run, "COMMERCE_STORE_MANAGER");
        managerNone = user("mnone-" + run, "COMMERCE_STORE_MANAGER");
        cashier = user("cash-" + run, "COMMERCE_POS_CASHIER");
        warehouse = user("wh-" + run, "COMMERCE_WAREHOUSE_STAFF");
        accountant = user("acc-" + run, "COMMERCE_ACCOUNTANT");
        learner = user("learner-" + run, "STUDENT");
    }

    @AfterAll
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    // ================================================================== helpers

    private static void header(String clientId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", clientId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /** Set only by T1: the clientId header of a caller from another shop. */
    private String clientOverride;

    /** The clientId header for a call on {@code inst} (another shop's when T1 says so). */
    private void as(String inst) {
        header(clientOverride != null ? clientOverride : inst);
    }

    private static CustomUserDetails user(String id, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(id);
        dto.setUsername(id);
        dto.setFullName("Proof " + id);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    private String key() {
        return "set-" + run + "-" + keys.incrementAndGet();
    }

    private long count(String query, Object... args) {
        Long n = db.queryForObject(query, Long.class, args);
        return n == null ? 0 : n;
    }

    private String text(String query, Object... args) {
        List<String> found = db.queryForList(query, String.class, args);
        return found.isEmpty() ? null : found.get(0);
    }

    private JsonNode json(String body) {
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String wire(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The stored COMMERCE_SETTING data object of a shop ({} when none). */
    private ObjectNode data(String inst) {
        String raw = text("SELECT setting_json FROM institutes WHERE id = ?", inst);
        JsonNode node = raw == null ? null : json(raw).path("setting").path("COMMERCE_SETTING").path("data");
        return node instanceof ObjectNode o ? o : objectMapper.createObjectNode();
    }

    /** Every key of the stored data except the named ones, as text: equal before and after = untouched. */
    private String others(ObjectNode data, String... changed) {
        ObjectNode copy = data.deepCopy();
        for (String k : changed) {
            copy.remove(k);
        }
        return copy.toString();
    }

    /** The whole settings JSON of a shop except COMMERCE_SETTING: other settings untouched. */
    private String otherSettings(String inst) {
        String raw = text("SELECT setting_json FROM institutes WHERE id = ?", inst);
        if (raw == null) {
            return "";
        }
        ObjectNode root = (ObjectNode) json(raw);
        if (root.path("setting") instanceof ObjectNode s) {
            s.remove("COMMERCE_SETTING");
        }
        return root.toString();
    }

    private long history(String inst) {
        return count("SELECT count(*) FROM institute_setting_history WHERE institute_id = ? AND setting_key = "
                + "'COMMERCE_SETTING'", inst);
    }

    private long audits(String inst, String kind) {
        return count("SELECT count(*) FROM commerce_audit WHERE institute_id = ? AND kind = ?", inst, kind);
    }

    private long allAudits(String inst) {
        return count("SELECT count(*) FROM commerce_audit WHERE institute_id = ?", inst);
    }

    /** The refusal's message starts with {@code code}; returns the refusal. */
    private static RuntimeException refused(String code, Executable call) {
        RuntimeException e = assertThrows(RuntimeException.class, call);
        assertTrue(e.getMessage() != null && e.getMessage().startsWith(code), "expected " + code + ", got " + e);
        return e;
    }

    private static String denied(Executable call) {
        CommerceAccessDeniedException e = assertThrows(CommerceAccessDeniedException.class, call);
        return e.getCode();
    }

    /** A refused save writes nothing: the setting, its history and the audit log are as before. */
    private void nothingWritten(String inst, Executable call, String code) {
        String before = data(inst).toString();
        long h = history(inst);
        long a = allAudits(inst);
        refused(code, call);
        assertEquals(before, data(inst).toString(), "setting unchanged after a refused save (" + code + ")");
        assertEquals(h, history(inst), "no history row after a refused save (" + code + ")");
        assertEquals(a, allAudits(inst), "no audit row after a refused save (" + code + ")");
    }

    private String shop(String id, String name) {
        db.update("INSERT INTO institutes (id, name, learner_portal_base_url) VALUES (?, ?, ?)", id,
                name + " " + id.substring(0, 8), "https://shop-" + id.substring(0, 8) + ".example.com");
        db.update("INSERT INTO institute_module_entitlement (institute_id, key, enabled) VALUES (?, 'commerce', true)",
                id);
        capabilityResolver.evict(id);
        return id;
    }

    private void featureOff(String inst, String feature) {
        db.update("INSERT INTO institute_module_entitlement (institute_id, key, enabled) VALUES (?, ?, false)", inst,
                feature);
        capabilityResolver.evict(inst);
    }

    private void seedSetting(String inst, String dataJson) {
        db.update("UPDATE institutes SET setting_json = ? WHERE id = ?",
                "{\"setting\":{\"COMMERCE_SETTING\":{\"key\":\"COMMERCE_SETTING\",\"name\":\"Commerce\",\"data\":"
                        + dataJson + "},\"OTHER_SETTING\":{\"key\":\"OTHER_SETTING\",\"name\":\"Other\",\"data\":"
                        + "{\"keep\":\"me\"}}}}", inst);
        snapshotLoader.evict(inst);
    }

    private String taxSetup(String inst) {
        taxSettingService.update(inst, adminId, TaxSettingDTO.builder().taxMode("REGULAR").sellerGstin(SELLER_GSTIN)
                .sellerLegalName("Test Store " + run).sellerAddress("1 Test Road, Test City 226001")
                .roundTotalTo("RUPEE").build());
        return taxClassService.create(inst, adminId, TaxClassDTO.builder().code("goods_test").name("goods TEST")
                .hsnCode("0000").unit("PCS").rules(List.of(TaxRateRuleDTO.builder().minUnitPrice(new BigDecimal("0"))
                        .ratePercent(new BigDecimal("5")).effectiveFrom(LocalDate.of(2020, 4, 1)).build()))
                .build()).getId();
    }

    private String location(String inst, String code, boolean sellsOnline) {
        LocationRequest location = new LocationRequest();
        location.setCode(code + "-" + run);
        location.setName(code + " " + run);
        location.setAddressLine1("1 Test Road");
        location.setCity("Test City");
        location.setPincode("226001");
        location.setStateCode("09");
        location.setGstin(SELLER_GSTIN);
        location.setIsStore(true);
        location.setIsWarehouse(sellsOnline);
        location.setIsPosEnabled(true);
        location.setSellsOnline(sellsOnline);
        return locationService.create(inst, adminId, true, location).getId();
    }

    private String variant(String inst, String taxClass, String slug, String sku, String price) {
        ProductRequest request = ProductRequest.builder().slug(slug + "-" + run)
                .translations(List.of(ProductTranslationDTO.builder().locale("en").name("Test item " + slug).build()))
                .taxClassId(taxClass).status("ACTIVE").stockMode("QUANTITY")
                .variants(List.of(VariantRequest.builder().sku(sku + "-" + run).name("One size")
                        .price(new BigDecimal(price)).weightGrams(200).build()))
                .build();
        return productService.save(inst, adminId, request).getVariants().get(0).getPackageSessionId();
    }

    private void receive(String inst, String locationId, String packageSessionId, int quantity) {
        ReceiptRequest request = new ReceiptRequest();
        request.setLocationId(locationId);
        request.setSourceKind("OTHER");
        request.setNote("proof stock");
        request.setClientRequestId("rc-" + key());
        ReceiptRequest.Line line = new ReceiptRequest.Line();
        line.setPackageSessionId(packageSessionId);
        line.setQuantity(quantity);
        line.setUnitCost(new BigDecimal("100.00"));
        request.setLines(List.of(line));
        receiptService.create(inst, adminId, true, request);
    }

    private void assign(String inst, String userId, String locationId) {
        db.update("INSERT INTO commerce_staff_location (id, institute_id, user_id, location_id, created_by) "
                + "VALUES (?, ?, ?, ?, ?)", UUID.randomUUID().toString(), inst, userId, locationId, adminId);
    }

    private void allLocations(String inst, String userId) {
        db.update("INSERT INTO commerce_staff_scope (id, institute_id, user_id, all_locations, set_by) VALUES "
                + "(?, ?, ?, true, ?)", UUID.randomUUID().toString(), inst, userId, adminId);
    }

    // ---- settings calls

    private Map<String, Object> getCheckout(String inst, CustomUserDetails who) {
        as(inst);
        return checkoutSettings.get(inst, who).getBody();
    }

    private Map<String, Object> putCheckout(String inst, CustomUserDetails who, String body) {
        as(inst);
        return checkoutSettings.update(json(body), inst, who).getBody();
    }

    private String checkoutVersion(String inst) {
        return String.valueOf(getCheckout(inst, admin).get("version"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> section(Map<String, Object> answer, String name) {
        return (Map<String, Object>) answer.get(name);
    }

    private ShippingRuleDTO saveRule(String inst, CustomUserDetails who, String charge, String freeAbove,
                                     String replaces) {
        as(inst);
        Map<String, Object> tier = new HashMap<>();
        tier.put("charge", new BigDecimal(charge));
        ShippingRuleDTO body = new ShippingRuleDTO();
        body.setBasis("FLAT");
        body.setTiers(List.of(tier));
        body.setFreeAbove(freeAbove == null ? null : new BigDecimal(freeAbove));
        body.setTaxClassId(taxClassA);
        body.setReplacesId(replaces);
        return shippingRule.save(body, inst, who).getBody();
    }

    private String activeRule(String inst) {
        return text("SELECT id FROM commerce_shipping_rule WHERE institute_id = ? AND status = 'ACTIVE'", inst);
    }

    private Map<String, Object> getPrint(String inst, CustomUserDetails who) {
        as(inst);
        return printSettings.get(inst, who).getBody();
    }

    private Map<String, Object> putPrint(String inst, CustomUserDetails who, String body) {
        as(inst);
        return printSettings.update(json(body), inst, who).getBody();
    }

    private Map<String, Object> getStorefront(String inst, CustomUserDetails who) {
        as(inst);
        return storefrontSettings.get(inst, who).getBody();
    }

    private Map<String, Object> putStorefront(String inst, CustomUserDetails who, String body) {
        as(inst);
        return storefrontSettings.update(json(body), inst, who).getBody();
    }

    private DocumentSeriesDTO createSeries(String inst, CustomUserDetails who, DocumentSeriesDTO body) {
        as(inst);
        return seriesController.create(body, inst, who).getBody();
    }

    private SeriesReadiness.Result readiness(String inst, CustomUserDetails who) {
        as(inst);
        return seriesController.readiness(inst, null, who).getBody();
    }

    private SeriesReadiness.Case posCase(SeriesReadiness.Result result, String register) {
        return result.cases().stream().filter(c -> "POS".equals(c.channel()) && register.equals(c.registerId()))
                .findFirst().orElseThrow(() -> new AssertionError("no POS case for " + register + ": " + result));
    }

    private static DocumentSeriesDTO posSeries(String prefix, String location, String register) {
        return DocumentSeriesDTO.builder().documentType("TAX_INVOICE").prefix(prefix).channel("POS")
                .locationId(location).registerId(register).build();
    }

    // ---- counter

    private static PosDtos.Tender tender(String mode, String amount) {
        return new PosDtos.Tender(mode, new BigDecimal(amount), null, "CASH".equals(mode) ? null : "REF" + mode);
    }

    private PosDtos.SaleRequest saleBody(String mode) {
        return new PosDtos.SaleRequest(key(), sessionB, List.of(new PosDtos.SaleLine("l1", itemB, 1, null, null, null)),
                null, null, List.of(tender(mode, "450.00")), null, null, null, null, null);
    }

    private PosSaleService.Outcome sell(String mode) {
        header(instB);
        return sales.sale(admin, instB, saleBody(mode));
    }

    private long ordersB() {
        return count("SELECT count(*) FROM commerce_order WHERE institute_id = ?", instB);
    }

    private void consecutive(String series) {
        List<Long> numbers = db.queryForList("SELECT substring(invoice_number from '([0-9]+)$')::bigint AS n "
                + "FROM invoice WHERE series_id = ? ORDER BY n", Long.class, series);
        for (int i = 0; i < numbers.size(); i++) {
            assertEquals(Long.valueOf(i + 1), numbers.get(i), "numbers of series " + series + ": " + numbers);
        }
        assertEquals(numbers.size() + 1, count("SELECT next_value FROM commerce_document_series WHERE id = ?", series));
    }

    private List<Object> atOnce(List<Callable<Object>> tasks, String inst) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.size());
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(pool.submit(() -> {
                    header(inst);
                    start.await(30, TimeUnit.SECONDS);
                    try {
                        return task.call();
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            List<Object> out = new ArrayList<>();
            for (Future<Object> f : futures) {
                out.add(f.get(180, TimeUnit.SECONDS));
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- online orders of shop A

    private BigDecimal shippingOf(String variant) {
        CartPriceSnapshot snapshot = orderService.priceCart(instA, CartPriceRequest.builder()
                .lines(List.of(CartPriceRequest.Line.builder().variantId(variant).quantity(1).build()))
                .pincode("226001").build()).snapshot();
        return snapshot.getShipping() == null ? BigDecimal.ZERO : snapshot.getShipping().getCharge();
    }

    /** A desk order on credit (no delivery charge), packed, shipped and delivered; delivered N India days ago. */
    private String deliveredDaysAgo(int days) {
        header(instA);
        String phone = "98765" + String.format("%05d", phones.incrementAndGet());
        String orderId = staffOrders.create(admin, instA, StaffOrderRequest.builder().clientRequestId(key())
                .customer(StaffOrderRequest.Customer.builder().phone(phone).name("Phone Buyer").build())
                .shippingAddress(CheckoutRequest.Address.builder().line1("2 Test Lane").city("Test City")
                        .pincode("226001").build())
                .lines(List.of(StaffOrderRequest.Line.builder().variantId(plain).quantity(1).build()))
                .chargeShipping(false).restOnCredit(true).build()).detail().getOrder().getId();
        String line = text("SELECT id FROM commerce_order_line WHERE order_id = ? AND line_type = 'ITEM'", orderId);
        shipments.pack(admin, instA, ShipmentDtos.PackRequest.builder().clientRequestId(key()).orderId(orderId)
                .fromStatus("CONFIRMED").lines(List.of(ShipmentDtos.PackLine.builder().orderLineId(line).quantity(1)
                        .build())).build());
        String shipment = text("SELECT id FROM commerce_shipment WHERE order_id = ? AND status <> 'CANCELLED'", orderId);
        shipments.ship(admin, instA, shipment, ShipmentDtos.ShipRequest.builder().clientRequestId(key())
                .carrierName("Test Courier").trackingNumber("TT" + keys.incrementAndGet()).build());
        shipments.status(admin, instA, shipment, ShipmentDtos.StatusRequest.builder().clientRequestId(key())
                .to("DELIVERED").build());
        LocalDate day = LocalDate.now(INDIA).minusDays(days);
        db.update("UPDATE commerce_shipment SET delivered_on = ? WHERE id = ?", java.sql.Date.valueOf(day), shipment);
        db.update("UPDATE commerce_order SET delivered_at = ? WHERE id = ?",
                java.sql.Timestamp.from(day.atTime(12, 0).atZone(INDIA).toInstant()), orderId);
        return orderId;
    }

    private ReturnDtos.CreateReturnRequest.CreateReturnRequestBuilder returnOf(String orderId) {
        String line = text("SELECT id FROM commerce_order_line WHERE order_id = ? AND line_type = 'ITEM'", orderId);
        return ReturnDtos.CreateReturnRequest.builder().clientRequestId(key()).orderId(orderId).reason("DEFECTIVE")
                .lines(List.of(ReturnDtos.LineRequest.builder().orderLineId(line).quantity(1).build()));
    }

    // ================================================================== 1. the shops

    @Test
    @Order(1)
    void seed() {
        assertEquals(1, count("SELECT count(*) FROM flyway_schema_history WHERE success AND version = '750'"));
        assertEquals(0, count("SELECT count(*) FROM flyway_schema_history WHERE version::int > 750"));
        db.update("INSERT INTO level (id, level_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE'), ('INVITED', "
                + "'INVITED', 'ACTIVE') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO session (id, session_name, status) VALUES ('DEFAULT', 'DEFAULT', 'ACTIVE'), "
                + "('INVITED', 'INVITED', 'ACTIVE') ON CONFLICT DO NOTHING");

        // Shop A: online, counter and stock; other setting keys that no settings screen owns.
        shop(instA, "Test Store");
        seedSetting(instA, "{\"baseLocale\":\"hi\",\"lowStockThreshold\":3,\"notifications\":{\"linkDays\":7}}");
        taxClassA = taxSetup(instA);
        seriesService.create(instA, adminId, DocumentSeriesDTO.builder().documentType("TAX_INVOICE").prefix("TA")
                .build());
        seriesService.create(instA, adminId, DocumentSeriesDTO.builder().documentType("CREDIT_NOTE").prefix("CA")
                .build());
        onlineA = location(instA, "ON", true);
        cheaper = variant(instA, taxClassA, "cheaper", "TST-0001", "1499.00");
        exact = variant(instA, taxClassA, "exact", "TST-0002", "1500.00");
        plain = variant(instA, taxClassA, "plain", "TST-0003", "450.00");
        receive(instA, onlineA, cheaper, 20);
        receive(instA, onlineA, exact, 20);
        receive(instA, onlineA, plain, 20);
        assign(instA, managerLoc.getUserId(), onlineA);
        allLocations(instA, managerAll.getUserId());
        snapshotLoader.evict(instA);

        // Shop B: the counter only (online orders off), a register without its own series.
        shop(instB, "Sample Shop");
        featureOff(instB, "commerce.orders");
        seedSetting(instB, "{\"limits\":{\"cashierDiscountPercent\":5}}");
        String taxB = taxSetup(instB);
        storeB = location(instB, "SB", false);
        store2B = location(instB, "S2", false);
        header(instB);
        registerB = registers.create(admin, instB, new PosDtos.RegisterCreateRequest(key(), storeB,
                "rb-" + run.substring(0, 4), "Front counter", null, null)).register().id();
        register2B = registers.create(admin, instB, new PosDtos.RegisterCreateRequest(key(), storeB,
                "rc-" + run.substring(0, 4), "Second counter", null, null)).register().id();
        itemB = variant(instB, taxB, "counter-item", "TST-0010", "450.00");
        receive(instB, storeB, itemB, 300);
        assign(instB, managerLoc.getUserId(), storeB);
        assign(instB, managerOther.getUserId(), store2B);
        sessionB = sessions.open(admin, instB, new PosDtos.SessionOpenRequest(key(), registerB,
                new BigDecimal("0.00"), null)).session().id();
        assertEquals(0, count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ? AND "
                + "document_type = 'TAX_INVOICE'", instB), "shop B starts with no invoice series");
    }

    // ================================================================== R. returns

    @Test
    @Order(2)
    void r1_returnWindowSavedAndOnlyTheReturnsKeyChanges() {
        Map<String, Object> before = getCheckout(instA, admin);
        assertNotNull(before.get("version"));
        ObjectNode stored = data(instA);
        long h = history(instA);
        long a = audits(instA, "RETURN_POLICY_CHANGED");

        Map<String, Object> answer = putCheckout(instA, admin, "{\"version\":\"" + before.get("version") + "\","
                + "\"returns\":{\"window_days\":10,\"allowed_reasons\":[\"DEFECTIVE\",\"WRONG_ITEM\"],"
                + "\"photo_required\":false}}");
        assertEquals(10, ((Number) section(answer, "returns").get("window_days")).intValue());
        ObjectNode after = data(instA);
        assertEquals(10, after.path("returns").path("windowDays").asInt(), after.toString());
        assertEquals(others(stored, "returns"), others(after, "returns"), "other COMMERCE_SETTING keys byte-equal");
        assertEquals(10, ((Number) section(getCheckout(instA, admin), "returns").get("window_days")).intValue());
        assertEquals(h + 1, history(instA));
        assertEquals(a + 1, audits(instA, "RETURN_POLICY_CHANGED"));
        assertEquals(answer.get("version"), getCheckout(instA, admin).get("version"), "PUT answer version = next GET");

        // Extras: 366 days refused, nothing written; the accountant cannot write; an empty reason list is the
        // screen's rule only (the server takes it).
        nothingWritten(instA, () -> putCheckout(instA, admin, "{\"returns\":{\"window_days\":366}}"), "invalid_request");
        assertEquals("ROLE_NOT_ALLOWED", denied(() -> putCheckout(instA, accountant,
                "{\"returns\":{\"window_days\":5}}")));
        putCheckout(instA, admin, "{\"returns\":{\"allowed_reasons\":[]}}");
        assertEquals(0, data(instA).path("returns").path("allowedReasons").size());
        putCheckout(instA, admin, "{\"returns\":{\"allowed_reasons\":[\"DEFECTIVE\",\"WRONG_ITEM\"]}}");
    }

    @Test
    @Order(3)
    void r2_aReturnOnDayNineHasNoWindowWarningAndOnDayElevenItHas() {
        String nine = deliveredDaysAgo(9);
        String eleven = deliveredDaysAgo(11);
        header(instA);
        ReturnDtos.ReturnPreview p9 = returns.preview(admin, instA, returnOf(nine).build());
        assertFalse(p9.getWarnings().contains("OUTSIDE_WINDOW"), p9.getWarnings().toString());
        ReturnDtos.ReturnView created = returns.create(admin, instA, returnOf(nine).build());
        assertNotNull(created.getId());
        String warnings9 = text("SELECT COALESCE(policy_warnings_json::text, '[]') FROM commerce_return WHERE id = ?",
                created.getId());
        assertFalse(warnings9.contains("OUTSIDE_WINDOW"), warnings9);

        ReturnDtos.ReturnPreview p11 = returns.preview(admin, instA, returnOf(eleven).build());
        assertTrue(p11.getWarnings().contains("OUTSIDE_WINDOW"), p11.getWarnings().toString());
        long before = count("SELECT count(*) FROM commerce_return WHERE institute_id = ?", instA);
        refused("RETURN_POLICY_WARNING", () -> returns.create(admin, instA, returnOf(eleven).build()));
        assertEquals(before, count("SELECT count(*) FROM commerce_return WHERE institute_id = ?", instA));
        ReturnDtos.ReturnView overridden = returns.create(admin, instA, returnOf(eleven)
                .overrideReason("Manager agreed").build());
        assertTrue(text("SELECT policy_warnings_json::text FROM commerce_return WHERE id = ?", overridden.getId())
                .contains("OUTSIDE_WINDOW"));
    }

    // ================================================================== S. shipping, COD, checkout settings

    @Test
    @Order(4)
    void s1_twoSavesOnTheSameRuleOneWinsAndOneActiveRowStays() throws Exception {
        // No rule yet: a save that names one is refused.
        refused("SHIPPING_RULE_CHANGED", () -> saveRule(instA, admin, "80", "1500", "no-such-rule"));
        ShippingRuleDTO first = saveRule(instA, admin, "80", "1500", null);
        assertNotNull(first.getId());
        // A rule is live: a save that names none is refused.
        refused("SHIPPING_RULE_CHANGED", () -> saveRule(instA, admin, "70", "1500", null));

        List<Callable<Object>> both = List.of(
                () -> saveRule(instA, admin, "90", "1500", first.getId()),
                () -> saveRule(instA, managerAll, "95", "1500", first.getId()));
        List<Object> results = atOnce(both, instA);
        long won = results.stream().filter(r -> r instanceof ShippingRuleDTO).count();
        List<Object> lost = results.stream().filter(r -> !(r instanceof ShippingRuleDTO)).toList();
        assertEquals(1, won, results.toString());
        assertEquals(1, lost.size());
        assertTrue(lost.get(0) instanceof ConflictException
                && ((ConflictException) lost.get(0)).getMessage().startsWith("SHIPPING_RULE_CHANGED"), lost.toString());
        assertEquals(1, count("SELECT count(*) FROM commerce_shipping_rule WHERE institute_id = ? AND status = "
                + "'ACTIVE'", instA));
        // The audit of the second save carries the first rule as "before".
        assertEquals(first.getId(), text("SELECT old_value_json->>'id' FROM commerce_audit WHERE institute_id = ? AND "
                + "kind = 'SHIPPING_RULE_SAVED' AND old_value_json IS NOT NULL ORDER BY created_at DESC LIMIT 1", instA));
        assertEquals(1, count("SELECT count(*) FROM commerce_audit WHERE institute_id = ? AND kind = "
                + "'SHIPPING_RULE_SAVED' AND old_value_json IS NULL", instA), "the first save has no before");
    }

    @Test
    @Order(5)
    void s2_freeAboveIsInclusiveAndARuleChangedBetweenCartAndCheckoutIsPriceChanged() {
        saveRule(instA, admin, "80", "1500", activeRule(instA));
        snapshotLoader.evict(instA);
        assertEquals(0, new BigDecimal("80").compareTo(shippingOf(cheaper)), "1,499 pays 80");
        assertEquals(0, BigDecimal.ZERO.compareTo(shippingOf(exact)), "1,500 pays nothing");

        List<CartPriceRequest.Line> lines = List.of(CartPriceRequest.Line.builder().variantId(cheaper).quantity(1)
                .build());
        BigDecimal shown = orderService.priceCart(instA, CartPriceRequest.builder().lines(lines).pincode("226001")
                .build()).snapshot().getTotal();
        saveRule(instA, admin, "60", "1500", activeRule(instA));
        snapshotLoader.evict(instA);
        String phone = "98765" + String.format("%05d", phones.incrementAndGet());
        long orders = count("SELECT count(*) FROM commerce_order WHERE institute_id = ?", instA);
        CheckoutException e = assertThrows(CheckoutException.class, () -> checkoutService.placeOrder(instA,
                CheckoutRequest.builder().clientRequestId(key()).lines(lines).expectedTotal(shown)
                        .customer(CheckoutRequest.Customer.builder().name("Test Buyer").phone(phone)
                                .email("buyer-" + phone + "@example.invalid").build())
                        .shippingAddress(CheckoutRequest.Address.builder().line1("1 Test Road").city("Test City")
                                .pincode("226001").build()).build(), null));
        assertEquals(CheckoutException.PRICE_CHANGED, e.getCode());
        assertEquals(orders, count("SELECT count(*) FROM commerce_order WHERE institute_id = ?", instA));
        assertEquals(0, new BigDecimal("60").compareTo(shippingOf(cheaper)));
    }

    @Test
    @Order(6)
    void s3_badCodAndCheckoutValuesAreRefusedAndNothingIsWritten() {
        nothingWritten(instA, () -> putCheckout(instA, admin, "{\"cod\":{\"max_order_value\":5000.01}}"),
                "invalid_request");
        nothingWritten(instA, () -> putCheckout(instA, admin,
                "{\"cod\":{\"max_order_value\":3000,\"staff_confirm_threshold\":3500}}"), "invalid_request");
        StringBuilder pins = new StringBuilder();
        for (int i = 0; i < 501; i++) {
            pins.append(i == 0 ? "" : ",").append('"').append(110000 + i).append('"');
        }
        nothingWritten(instA, () -> putCheckout(instA, admin, "{\"cod\":{\"blocked_pincodes\":[" + pins + "]}}"),
                "invalid_request");
        nothingWritten(instA, () -> putCheckout(instA, admin, "{\"hold_minutes\":4}"), "invalid_request");
        nothingWritten(instA, () -> putCheckout(instA, admin, "{\"hold_minutes\":61}"), "invalid_request");
        nothingWritten(instA, () -> putCheckout(instA, admin, "{\"dispatch_promise\":{\"en\":\"" + "x".repeat(121)
                + "\"}}"), "invalid_request");
    }

    @Test
    @Order(7)
    void s4_aStaleVersionIsRefusedAndWritesNothing() {
        String v = checkoutVersion(instA);
        Map<String, Object> moved = putCheckout(instA, admin, "{\"hold_minutes\":20}");
        assertEquals(20, ((Number) moved.get("hold_minutes")).intValue());
        assertFalse(v.equals(moved.get("version")), "a change moves the version");
        nothingWritten(instA, () -> putCheckout(instA, admin, "{\"version\":\"" + v + "\",\"hold_minutes\":30}"),
                "SETTINGS_CHANGED");
        assertEquals(20, data(instA).path("holdMinutes").asInt());
        assertEquals(moved.get("version"), checkoutVersion(instA), "PUT answer version = next GET");
    }

    @Test
    @Order(8)
    void s5_oneAuditRowPerChangedSectionAndNoneForAnIdenticalSave() {
        Map<String, Object> got = getCheckout(instA, admin);
        assertEquals(Boolean.FALSE, section(got, "cod").get("platform_enabled"), "the platform switch is off here");
        long cod = audits(instA, "COD_SETTINGS_CHANGED");
        long ret = audits(instA, "RETURN_POLICY_CHANGED");
        long all = allAudits(instA);
        long h = history(instA);
        String body = "{\"cod\":{\"enabled\":true},\"returns\":{\"window_days\":12}}";
        Map<String, Object> saved = putCheckout(instA, admin, body.replace("{\"cod\"",
                "{\"version\":\"" + got.get("version") + "\",\"cod\""));
        assertEquals(cod + 1, audits(instA, "COD_SETTINGS_CHANGED"));
        assertEquals(ret + 1, audits(instA, "RETURN_POLICY_CHANGED"));
        assertEquals(all + 2, allAudits(instA), "exactly two rows");
        assertEquals(h + 1, history(instA));
        assertEquals("true", text("SELECT new_value_json->'cod'->>'enabled' FROM commerce_audit WHERE institute_id = ? "
                + "AND kind = 'COD_SETTINGS_CHANGED' ORDER BY created_at DESC LIMIT 1", instA));
        assertEquals(1, count("SELECT count(*) FROM commerce_audit WHERE institute_id = ? AND kind = "
                + "'RETURN_POLICY_CHANGED' AND old_value_json->'returns'->>'windowDays' = '10' AND "
                + "new_value_json->'returns'->>'windowDays' = '12'", instA), "before and after of the section");
        // The same save again changes nothing and writes nothing.
        putCheckout(instA, admin, body.replace("{\"cod\"", "{\"version\":\"" + saved.get("version") + "\",\"cod\""));
        assertEquals(all + 2, allAudits(instA));
        assertEquals(h + 1, history(instA));
        // Back to 10 for later cases.
        putCheckout(instA, admin, "{\"returns\":{\"window_days\":10}}");
    }

    /**
     * The checkout hold is stamped on the order when it is placed (commerce_order.hold_expires_at) and the
     * reconcile job reads that stamp, not today's setting. An order placed 6 minutes ago under a 60-minute hold
     * is not cut when the manager lowers the hold to 5.
     */
    @Test
    @Order(9)
    void s6_aLoweredCheckoutHoldDoesNotCutAnOrderPlacedUnderTheLongerHold() {
        putCheckout(instA, admin, "{\"hold_minutes\":60}");
        String source = text("SELECT id FROM commerce_order WHERE institute_id = ? ORDER BY created_at LIMIT 1", instA);
        assertNotNull(source);
        String id = UUID.randomUUID().toString();
        long placed = System.currentTimeMillis() - 6 * 60_000L;
        // A prepaid online order as checkout writes it under the 60-minute hold (placed + 60 min), no payment yet.
        db.update("INSERT INTO commerce_order SELECT (jsonb_populate_record(o, jsonb_build_object('id', ?::text, "
                        + "'order_number', ?::text, 'client_request_id', ?::text, 'request_hash', NULL, "
                        + "'payment_group_id', ?::text, 'channel', 'ONLINE', 'status', 'PENDING_PAYMENT', "
                        + "'payment_status', 'UNPAID', 'payment_method', 'PREPAID', 'cod_amount', NULL, "
                        + "'confirmed_at', NULL, 'packed_at', NULL, 'shipped_at', NULL, 'delivered_at', NULL, "
                        + "'created_at', ?::timestamp, 'hold_expires_at', ?::timestamp))).* "
                        + "FROM commerce_order o WHERE o.id = ?",
                id, "HOLD-" + run, "hold-" + run, UUID.randomUUID().toString(), new java.sql.Timestamp(placed),
                new java.sql.Timestamp(placed + 60 * 60_000L), source);
        putCheckout(instA, admin, "{\"hold_minutes\":5}");
        assertEquals(5, ((Number) getCheckout(instA, admin).get("hold_minutes")).intValue());

        java.util.Date now = new java.util.Date();
        List<CommercePaymentGuard.DueOrder> due = paymentGuard.unpaidOrdersPastHold(
                new java.util.Date(now.getTime() - 3 * 60_000L), new java.util.Date(now.getTime() - 60_000L),
                new java.util.Date(now.getTime() - 7L * 24 * 60 * 60_000L), 200);
        assertTrue(due.stream().noneMatch(d -> d.id().equals(id)), "not due: its stamped hold runs 54 more minutes");
        reconcileJob.run();
        assertEquals("PENDING_PAYMENT", text("SELECT status FROM commerce_order WHERE id = ?", id));

        // Leave nothing behind for the later cases.
        db.update("DELETE FROM commerce_order WHERE id = ?", id);
        putCheckout(instA, admin, "{\"hold_minutes\":15}");
    }

    // ================================================================== D. document series (shop B)

    @Test
    @Order(10)
    void d1_noSeriesNoSaleThenASeriesFromReadinessNumbersTheSale() {
        long orders = ordersB();
        refused("SERIES_NOT_CONFIGURED", () -> sell("CASH"));
        assertEquals(orders, ordersB());
        SeriesReadiness.Result before = readiness(instB, admin);
        assertEquals("MISSING", posCase(before, registerB).status());
        assertTrue(before.missing() > 0);
        assertTrue(before.cases().stream().noneMatch(c -> "ONLINE".equals(c.channel())), "orders are off in shop B");

        // The manager at that location makes it (a counter-only shop).
        DocumentSeriesDTO ts = createSeries(instB, managerLoc, posSeries("TS", storeB, registerB));
        seriesTs = ts.getId();
        PosSaleService.Outcome sold = sell("CASH");
        String number = sold.answer().sale().document().number();
        assertTrue(number.startsWith("TS") && number.endsWith("-00001"), number);
        SeriesReadiness.Case now = posCase(readiness(instB, admin), registerB);
        assertEquals("READY", now.status());
        assertTrue(now.nextNumber().endsWith("-00002"), now.nextNumber());
    }

    @Test
    @Order(11)
    void d2_aSecondActiveSeriesOfTheSameScopeIsRefused() throws Exception {
        long series = count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ?", instB);
        refused("SERIES_SCOPE_TAKEN: TS", () -> createSeries(instB, admin, posSeries("TU", storeB, registerB)));
        assertEquals(series, count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ?", instB));
        // Two at once for the second register: one wins.
        List<Object> results = atOnce(List.of(
                () -> createSeries(instB, admin, posSeries("TV", storeB, register2B)),
                () -> createSeries(instB, admin, posSeries("TW", storeB, register2B))), instB);
        assertEquals(1, results.stream().filter(r -> r instanceof DocumentSeriesDTO).count(), results.toString());
        assertTrue(results.stream().anyMatch(r -> r instanceof ConflictException
                && ((ConflictException) r).getMessage().startsWith("SERIES_SCOPE_TAKEN")), results.toString());
        assertEquals(1, count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ? AND register_id = ? "
                + "AND status = 'ACTIVE'", instB, register2B));
    }

    @Test
    @Order(12)
    void d3_closeThenANewSeriesNumbersFromOneAndTheOldNumbersStay() {
        String earlier = text("SELECT invoice_number FROM invoice WHERE series_id = ?", seriesTs);
        header(instB);
        seriesController.setStatus(seriesTs, "CLOSED", instB, admin);
        DocumentSeriesDTO tt = createSeries(instB, admin, posSeries("TT", storeB, registerB));
        seriesTt = tt.getId();
        String number = sell("CASH").answer().sale().document().number();
        assertTrue(number.startsWith("TT") && number.endsWith("-00001"), number);
        assertEquals(earlier, text("SELECT invoice_number FROM invoice WHERE series_id = ?", seriesTs));
        header(instB);
        refused("SERIES_SCOPE_TAKEN: TT", () -> seriesController.setStatus(seriesTs, "ACTIVE", instB, admin));
        assertEquals("CLOSED", text("SELECT status FROM commerce_document_series WHERE id = ?", seriesTs));
    }

    @Test
    @Order(13)
    void d4_fiftySalesAtOnceGetFiftyConsecutiveNumbers() throws Exception {
        List<Callable<Object>> tasks = new ArrayList<>();
        AtomicInteger left = new AtomicInteger(50);
        for (int t = 0; t < 8; t++) {
            tasks.add(() -> {
                List<Object> mine = new ArrayList<>();
                while (left.getAndDecrement() > 0) {
                    mine.add(sales.sale(admin, instB, saleBody("CASH")));
                }
                return mine;
            });
        }
        List<Object> results = atOnce(tasks, instB);
        for (Object r : results) {
            assertFalse(r instanceof Throwable, String.valueOf(r));
        }
        assertEquals(51, count("SELECT count(*) FROM invoice WHERE series_id = ?", seriesTt));
        consecutive(seriesTt);
    }

    @Test
    @Order(14)
    void dExtras_startNumberNeedsAReasonAndWhoMayCreate() {
        DocumentSeriesDTO noReason = DocumentSeriesDTO.builder().documentType("CREDIT_NOTE").prefix("CN")
                .channel("POS").locationId(storeB).nextValue(812L).build();
        refused("VALIDATION: a series that starts above 1 needs a reason", () -> createSeries(instB, admin, noReason));
        DocumentSeriesDTO withReason = DocumentSeriesDTO.builder().documentType("CREDIT_NOTE").prefix("CN")
                .channel("POS").locationId(storeB).nextValue(812L).reason("Continuing the earlier book").build();
        DocumentSeriesDTO made = createSeries(instB, admin, withReason);
        assertEquals("Continuing the earlier book", text("SELECT new_value_json->>'reason' FROM commerce_audit WHERE "
                + "institute_id = ? AND kind = 'DOCUMENT_SERIES_CREATED' AND reference_id = ?", instB, made.getId()));
        assertTrue(made.getNextNumber().endsWith("-00812"), made.getNextNumber());
        // A manager at another location; an unscoped manager for a series with no location; C, W, Ac.
        assertEquals("LOCATION_NOT_ALLOWED", denied(() -> createSeries(instB, managerOther,
                posSeries("TX", storeB, registerB))));
        assertEquals("INSTITUTE_WIDE_REQUIRED", denied(() -> createSeries(instB, managerNone,
                DocumentSeriesDTO.builder().documentType("TAX_INVOICE").prefix("TY").channel("POS").build())));
        for (CustomUserDetails who : List.of(cashier, warehouse, accountant)) {
            denied(() -> createSeries(instB, who, posSeries("TZ", store2B, null)));
        }
    }

    /**
     * Financial-year carry-over and the scope rule agree. PX numbers last year for a third register and has no row
     * this year: the year's first bill would carry it over, so a new QX of the same scope for this year is refused.
     * A QX that already holds the scope this year (set up ahead, before the year began) takes over: the first bill
     * is QX…-00001, PX is not carried over and readiness shows QX.
     */
    @Test
    @Order(15)
    void d5_lastYearsSeriesIsNotCarriedOverIntoAScopeThisYearAlreadyHolds() {
        header(instB);
        String register3 = registers.create(admin, instB, new PosDtos.RegisterCreateRequest(key(), store2B,
                "rd-" + run.substring(0, 4), "Third counter", null, null)).register().id();
        receive(instB, store2B, itemB, 5);
        // The admin already has shop B's front counter open; the manager of the second store opens this one.
        String session3 = sessions.open(managerOther, instB, new PosDtos.SessionOpenRequest(key(), register3,
                new BigDecimal("0.00"), null)).session().id();
        String year = readiness(instB, admin).financialYear();
        int start = Integer.parseInt(year.substring(0, 4));
        String lastYear = (start - 1) + "-" + String.format("%02d", start % 100);
        String px = seriesService.create(instB, adminId, DocumentSeriesDTO.builder().documentType("TAX_INVOICE")
                .prefix("PX").channel("POS").locationId(store2B).registerId(register3).financialYear(lastYear).build())
                .getId();

        // (a) The carry-over candidate holds the scope for this year.
        long series = count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ?", instB);
        refused("SERIES_SCOPE_TAKEN: PX", () -> createSeries(instB, admin, posSeries("QX", store2B, register3)));
        assertEquals(series, count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ?", instB));

        // (b) A QX of this year already holding the scope (made ahead of the year) wins over the carry-over.
        db.update("INSERT INTO commerce_document_series (id, institute_id, seller_gstin, location_id, register_id, "
                + "channel, document_type, kind, prefix, financial_year, next_value, status) SELECT ?, institute_id, "
                + "seller_gstin, location_id, register_id, channel, document_type, kind, 'QX', ?, 1, 'ACTIVE' FROM "
                + "commerce_document_series WHERE id = ?", UUID.randomUUID().toString(), year, px);
        SeriesReadiness.Case ready = posCase(readiness(instB, admin), register3);
        assertEquals("QX", ready.prefix());
        assertFalse(ready.carriedOver());
        header(instB);
        String number = sales.sale(managerOther, instB, new PosDtos.SaleRequest(key(), session3,
                List.of(new PosDtos.SaleLine("l1", itemB, 1, null, null, null)), null, null,
                List.of(tender("CASH", "450.00")), null, null, null, null, null)).answer().sale().document().number();
        assertTrue(number.startsWith("QX") && number.endsWith("-00001"), number);
        assertEquals(0, count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ? AND prefix = 'PX' "
                + "AND financial_year = ?", instB, year), "PX is not carried over");
    }

    // ================================================================== P. payments

    @Test
    @Order(20)
    void p1_switchedOffPaymentModesAreRefusedAtALiveSaleOnly() {
        // A card bill before the change.
        PosDtos.SaleRequest cardBody = saleBody("CARD");
        header(instB);
        PosSaleService.Outcome card = sales.sale(admin, instB, cardBody);
        String cardTender = text("SELECT id || ':' || mode || ':' || status FROM commerce_order_tender WHERE order_id = ?",
                card.answer().sale().orderId());
        PosSaleService.Outcome cashBill = sell("CASH");

        ObjectNode stored = data(instB);
        long h = history(instB);
        long a = audits(instB, "POS_TENDERS_CHANGED");
        String version = posSettings.get(admin, instB).version();
        PosDtos.SettingsView view = posSettings.update(admin, instB, new PosDtos.SettingsRequest(null, null, null,
                List.of("CASH", "UPI"), version));
        assertEquals(List.of("CASH", "UPI"), view.tenders());
        ObjectNode after = data(instB);
        assertEquals("[\"CASH\",\"UPI\"]", after.path("pos").path("tenders").toString());
        assertEquals(stored.path("limits").toString(), after.path("limits").toString(), "limits byte-equal");
        assertEquals(others(stored, "pos"), others(after, "pos"));
        assertEquals(h + 1, history(instB));
        assertEquals(a + 1, audits(instB, "POS_TENDERS_CHANGED"));

        long orders = ordersB();
        refused("TENDER_NOT_ENABLED: CARD", () -> sell("CARD"));
        assertEquals(orders, ordersB(), "no order for a refused bill");
        assertNotNull(sell("UPI").answer().sale().orderId());
        assertEquals(cardTender, text("SELECT id || ':' || mode || ':' || status FROM commerce_order_tender WHERE "
                + "order_id = ?", card.answer().sale().orderId()), "the earlier card bill is untouched");
        header(instB);
        assertTrue(sales.sale(admin, instB, cardBody).replayed(), "a retry of the earlier card bill replays");

        // A tender change records what the customer really paid: a mode switched off since is accepted.
        String cashTenderId = text("SELECT id FROM commerce_order_tender WHERE order_id = ?",
                cashBill.answer().sale().orderId());
        header(instB);
        corrections.changeTender(admin, instB, cashBill.answer().sale().orderId(), cashTenderId,
                new PosDtos.TenderChangeRequest(key(), "CARD", "REF1", null));
        assertEquals(1, count("SELECT count(*) FROM commerce_order_tender WHERE order_id = ? AND mode = 'CARD' AND "
                + "status = 'RECEIVED'", cashBill.answer().sale().orderId()));

        // A paper bill paid by cheque before CHEQUE was switched off is keyed in as a cheque.
        seriesService.create(instB, adminId, DocumentSeriesDTO.builder().documentType("TAX_INVOICE")
                .kind("MANUAL_BOOK").prefix("BB").locationId(storeB).bookFrom(400L).bookTo(499L).build());
        header(instB);
        PosSaleService.Outcome paper = sales.billBook(admin, instB, new PosDtos.SaleRequest(key(), sessionB,
                List.of(new PosDtos.SaleLine("l1", itemB, 1, null, null, null)), null, null,
                List.of(tender("CHEQUE", "450.00")), null, null, null, "412", LocalDate.now(INDIA).toString()));
        assertEquals(1, count("SELECT count(*) FROM commerce_order_tender WHERE order_id = ? AND mode = 'CHEQUE'",
                paper.answer().sale().orderId()));
        assertEquals("412", text("SELECT external_invoice_number FROM invoice WHERE commerce_order_id = ?",
                paper.answer().sale().orderId()));
    }

    @Test
    @Order(21)
    void pExtras_tenderListRulesVersionAndRoles() {
        header(instB);
        String v = posSettings.get(admin, instB).version();
        nothingWritten(instB, () -> posSettings.update(admin, instB, new PosDtos.SettingsRequest(null, null, null,
                List.of("UPI"), v)), "VALIDATION");
        nothingWritten(instB, () -> posSettings.update(admin, instB, new PosDtos.SettingsRequest(null, null, null,
                List.of("CASH", "GATEWAY"), v)), "VALIDATION");
        nothingWritten(instB, () -> posSettings.update(admin, instB, new PosDtos.SettingsRequest(null, null, null,
                List.of("CASH"), "0000000000000000")), "SETTINGS_CHANGED");
        long h = history(instB);
        long a = allAudits(instB);
        posSettings.update(admin, instB, new PosDtos.SettingsRequest(null, null, null, List.of("CASH", "UPI"), v));
        assertEquals(h, history(instB), "the same list writes nothing");
        assertEquals(a, allAudits(instB));
        for (CustomUserDetails who : List.of(managerLoc, cashier, warehouse)) {
            assertEquals("ROLE_NOT_ALLOWED", denied(() -> posSettings.update(who, instB,
                    new PosDtos.SettingsRequest(null, null, null, List.of("CASH"), null))));
        }
        // A hand-broken stored list reads as all five, and a card bill passes.
        db.update("UPDATE institutes SET setting_json = jsonb_set(setting_json::jsonb, "
                + "'{setting,COMMERCE_SETTING,data,pos,tenders}', '\"CASH\"')::text WHERE id = ?", instB);
        assertEquals(5, posSettings.get(admin, instB).tenders().size());
        assertNotNull(sell("CARD").answer().sale().orderId());
    }

    @Test
    @Order(22)
    void p2p3_paymentSetupShowsStatusAndNeverASecret() {
        String withGateway = shop(UUID.randomUUID().toString(), "Test Store");
        String keyId = "rzp_test_Qw7Proof" + run.substring(0, 4).toUpperCase() + "ABCD";
        String apiSecret = "SECRET-VALUE-" + UUID.randomUUID();
        String webhookSecret = "WEBHOOK-VALUE-" + UUID.randomUUID();
        db.update("INSERT INTO institute_payment_gateway_mapping (id, vendor, institute_id, payment_gateway_specific_data, "
                + "status) VALUES (?, 'RAZORPAY', ?, ?, 'ACTIVE')", UUID.randomUUID().toString(), withGateway,
                "{\"apiKey\":\"" + keyId + "\",\"apiSecret\":\"" + apiSecret + "\",\"keySecret\":\"" + apiSecret
                        + "\",\"webhookSecret\":\"" + webhookSecret + "\"}");
        header(withGateway);
        CommercePaymentSetupService.PaymentSetup setup = paymentSetup.get(withGateway, admin).getBody();
        assertEquals("ACTIVE", String.valueOf(setup.online().status()));
        assertEquals("TEST", String.valueOf(setup.online().mode()));
        assertTrue(setup.online().keyHint().endsWith("ABCD") && setup.online().keyHint().length() <= 5,
                setup.online().keyHint());
        String body = wire(setup);
        for (String secret : List.of(apiSecret, webhookSecret, keyId)) {
            assertFalse(body.contains(secret), "the answer carries a seeded value: " + body);
        }
        assertEquals("ROLE_NOT_ALLOWED", denied(() -> paymentSetup.get(withGateway, cashier)));
        assertEquals("ROLE_NOT_ALLOWED", denied(() -> paymentSetup.get(withGateway, warehouse)));

        String none = shop(UUID.randomUUID().toString(), "Sample Shop");
        header(none);
        assertEquals("NOT_SET", String.valueOf(paymentSetup.get(none, admin).getBody().online().status()));
        db.update("INSERT INTO institute_payment_gateway_mapping (id, vendor, institute_id, payment_gateway_specific_data, "
                + "status) VALUES (?, 'RAZORPAY', ?, ?, 'INACTIVE')", UUID.randomUUID().toString(), none,
                "{\"apiKey\":\"" + keyId + "\"}");
        CommercePaymentSetupService.PaymentSetup inactive = paymentSetup.get(none, admin).getBody();
        assertEquals("INACTIVE", String.valueOf(inactive.online().status()));
        assertNull(inactive.online().keyHint());
        // A counter-only shop's manager reads it; its accountant does not.
        header(instB);
        assertNotNull(paymentSetup.get(instB, managerLoc).getBody());
        denied(() -> paymentSetup.get(instB, accountant));
    }

    // ================================================================== L. print settings

    @Test
    @Order(30)
    void l1_printSettingsRoundTripAndOnlyThePrintingKeyChanges() {
        Map<String, Object> fresh = getPrint(instA, admin);
        assertEquals(Boolean.FALSE, fresh.get("configured"));
        ObjectNode stored = data(instA);
        String otherSettingsBefore = otherSettings(instA);
        long h = history(instA);
        long a = allAudits(instA);
        Map<String, Object> saved = putPrint(instA, admin, "{\"version\":\"" + fresh.get("version") + "\","
                + "\"labels\":{\"default_template\":\"A4_65\",\"show_sku\":false},"
                + "\"receipt\":{\"footer\":{\"en\":\"Thank you\"}}}");
        assertEquals(wire(saved), wire(getPrint(instA, admin)), "GET equals the PUT answer");
        ObjectNode after = data(instA);
        assertEquals("A4_65", after.path("printing").path("labels").path("defaultTemplate").asText(), after.toString());
        assertFalse(after.path("printing").path("labels").path("showSku").asBoolean(true));
        assertEquals(others(stored, "printing"), others(after, "printing"));
        assertEquals(otherSettingsBefore, otherSettings(instA), "other settings untouched");
        assertEquals(h + 1, history(instA));
        assertEquals(a + 1, allAudits(instA));
        assertEquals("{}", text("SELECT old_value_json::text FROM commerce_audit WHERE institute_id = ? AND kind = "
                + "'PRINT_SETTINGS_CHANGED'", instA));

        // Extras.
        nothingWritten(instA, () -> putPrint(instA, admin, "{\"version\":\"" + fresh.get("version")
                + "\",\"labels\":{\"show_qr\":false}}"), "SETTINGS_CHANGED");
        nothingWritten(instA, () -> putPrint(instA, admin, "{\"receipt\":{\"width_mm\":58}}"), "invalid_request");
        nothingWritten(instA, () -> putPrint(instA, admin, "{\"receipt\":{\"footer\":{\"en\":\"" + "x".repeat(201)
                + "\"}}}"), "invalid_request");
        nothingWritten(instA, () -> putPrint(instA, admin, "{\"labels\":{\"show_mrp\":false}}"), "invalid_request");
        long h2 = history(instA);
        putPrint(instA, admin, "{\"labels\":{\"default_template\":\"A4_65\",\"show_sku\":false}}");
        assertEquals(h2, history(instA), "the same values write nothing");
    }

    @Test
    @Order(31)
    void l2_whoReadsAndWhoWritesPrintSettings() {
        assertNotNull(getPrint(instA, cashier));
        assertNotNull(getPrint(instA, warehouse));
        assertEquals("ROLE_NOT_ALLOWED", denied(() -> putPrint(instA, cashier, "{\"labels\":{\"show_qr\":false}}")));
        assertEquals("ROLE_NOT_ALLOWED", denied(() -> putPrint(instA, warehouse, "{\"labels\":{\"show_qr\":false}}")));
        assertEquals("INSTITUTE_WIDE_REQUIRED", denied(() -> putPrint(instA, managerLoc,
                "{\"labels\":{\"show_qr\":false}}")));
        putPrint(instA, managerAll, "{\"labels\":{\"show_qr\":false}}");
        assertFalse(data(instA).path("printing").path("labels").path("showQr").asBoolean(true));
    }

    // ================================================================== F. storefront settings

    @Test
    @Order(40)
    void f1_photoTagsSavedAndTheMediaTagListAnswersThem() {
        Map<String, Object> fresh = getStorefront(instA, admin);
        assertEquals(Boolean.FALSE, fresh.get("media_tags_configured"));
        assertNull(fresh.get("site"), "no site row");
        ObjectNode stored = data(instA);
        String otherSettingsBefore = otherSettings(instA);
        long h = history(instA);
        long a = audits(instA, "STOREFRONT_SETTINGS_CHANGED");
        String body = "{\"version\":\"" + fresh.get("version") + "\",\"media_tags\":[\"REAL\",\"RENDER\"],"
                + "\"lead_tag\":\"REAL\"}";
        Map<String, Object> saved = putStorefront(instA, managerAll, body);
        ObjectNode after = data(instA);
        assertEquals("[\"REAL\",\"RENDER\"]", after.path("mediaTags").toString());
        assertEquals("REAL", after.path("leadMediaTag").asText());
        assertEquals(others(stored, "mediaTags", "leadMediaTag"), others(after, "mediaTags", "leadMediaTag"));
        assertEquals(otherSettingsBefore, otherSettings(instA));
        header(instA);
        Map<String, Object> tags = mediaController.tags(instA, admin).getBody();
        assertEquals(List.of("REAL", "RENDER"), tags.get("tags"));
        assertEquals("REAL", tags.get("lead_tag"));
        assertEquals(h + 1, history(instA));
        assertEquals(a + 1, audits(instA, "STOREFRONT_SETTINGS_CHANGED"));
        assertEquals(saved.get("version"), getStorefront(instA, admin).get("version"));
        putStorefront(instA, managerAll, body.replace(String.valueOf(fresh.get("version")),
                String.valueOf(saved.get("version"))));
        assertEquals(h + 1, history(instA), "the same save writes nothing");
        assertEquals(a + 1, audits(instA, "STOREFRONT_SETTINGS_CHANGED"));
    }

    @Test
    @Order(41)
    void f2_aTagStillOnAPhotoCannotBeRemoved() {
        String packageId = text("SELECT package_id FROM commerce_product WHERE institute_id = ? LIMIT 1", instA);
        String media = UUID.randomUUID().toString();
        db.update("INSERT INTO commerce_product_media (id, institute_id, package_id, media_id, kind, tag) VALUES "
                + "(?, ?, ?, ?, 'IMAGE', 'RENDER')", media, instA, packageId, "file-" + run);
        nothingWritten(instA, () -> putStorefront(instA, admin, "{\"media_tags\":[\"REAL\"]}"),
                "TAG_IN_USE: RENDER on 1 photo");
        db.update("UPDATE commerce_product_media SET tag = 'REAL' WHERE id = ?", media);
        putStorefront(instA, admin, "{\"media_tags\":[\"REAL\"]}");
        assertEquals("[\"REAL\"]", data(instA).path("mediaTags").toString());

        // A fresh shop with a built-in HERO photo cannot drop the built-in tags while the photo has one.
        String fresh = shop(UUID.randomUUID().toString(), "Sample Shop");
        db.update("INSERT INTO commerce_product_media (id, institute_id, package_id, media_id, kind, tag) VALUES "
                + "(?, ?, ?, ?, 'IMAGE', 'HERO')", UUID.randomUUID().toString(), fresh, UUID.randomUUID().toString(),
                "file2-" + run);
        nothingWritten(fresh, () -> putStorefront(fresh, admin, "{\"media_tags\":[\"REAL\"],\"lead_tag\":\"REAL\"}"),
                "TAG_IN_USE: HERO");
    }

    @Test
    @Order(42)
    void f3_redirectsUploadCommitResolveAndUndo() {
        String file = "from_path,to_path,status_code,match_type\n/old-page/,/shop,301,\n";
        MockMultipartFile csv = new MockMultipartFile("file", "redirects.csv", "text/csv",
                file.getBytes(StandardCharsets.UTF_8));
        header(instA);
        SiteRedirectDtos.RedirectImportResult checked = redirects.importRedirects(instA, "validate", null, csv,
                managerAll).getBody();
        assertEquals(0, checked.getErrorCount(), String.valueOf(checked.getIssues()));
        header(instA);
        SiteRedirectDtos.RedirectImportResult committed = redirects.importRedirects(instA, "commit",
                checked.getCommitToken(), csv, managerAll).getBody();
        assertTrue(committed.isCommitted());
        assertTrue(redirectResolver.resolve(instA, "/old-page/").isPresent());
        header(instA);
        redirects.undo(committed.getCommitId(), instA, managerAll);
        assertTrue(redirectResolver.resolve(instA, "/old-page/").isEmpty());
    }

    @Test
    @Order(43)
    void fExtras_badValuesAndWhoMayWrite() {
        String[] bad = {
                "{\"media_tags\":[\"REAL\"],\"lead_tag\":\"RENDER\"}",
                "{\"media_tags\":[\"REAL-1\"]}",
                "{\"content_blocks\":[{\"code\":\"Care\"}]}",
                "{\"content_blocks\":[{\"code\":\"care\"},{\"code\":\"care\"}]}",
                "{\"content_blocks\":[{\"code\":\"care\",\"title\":{\"en\":\"" + "x".repeat(61) + "\"}}]}",
                "{\"content_blocks\":[{\"code\":\"care\",\"title\":{\"fr\":\"x\"}}]}",
                "{\"unknown\":1}",
        };
        for (String body : bad) {
            nothingWritten(instA, () -> putStorefront(instA, admin, body), "invalid_request");
        }
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 21; i++) {
            many.append(i == 0 ? "" : ",").append("\"T").append(i).append('"');
        }
        nothingWritten(instA, () -> putStorefront(instA, admin, "{\"media_tags\":[" + many + "]}"), "invalid_request");
        assertEquals("INSTITUTE_WIDE_REQUIRED", denied(() -> putStorefront(instA, managerLoc,
                "{\"content_blocks\":[{\"code\":\"care\"}]}")));
        for (CustomUserDetails who : List.of(cashier, warehouse, accountant)) {
            assertEquals("ROLE_NOT_ALLOWED", denied(() -> getStorefront(instA, who)));
        }
        putStorefront(instA, admin, "{\"content_blocks\":[{\"code\":\"care\",\"title\":{\"en\":\"Care\",\"hi\":\"देखभाल\"}}]}");
        assertEquals("care", data(instA).path("contentBlocks").path(0).path("code").asText());
    }

    // ================================================================== T. who and which features

    /** Every new or changed route, as one caller acting on one shop. */
    private Map<String, Executable> routes(CustomUserDetails who, String inst) {
        Map<String, Executable> r = new LinkedHashMap<>();
        r.put("checkout-settings GET", () -> getCheckout(inst, who));
        r.put("checkout-settings PUT", () -> putCheckout(inst, who, "{\"hold_minutes\":15}"));
        r.put("shipping-rule GET", () -> {
            as(inst);
            shippingRule.get(inst, who);
        });
        r.put("shipping-rule PUT", () -> saveRule(inst, who, "50", null, null));
        r.put("document-series readiness", () -> readiness(inst, who));
        r.put("document-series POST", () -> createSeries(inst, who, posSeries("QQ", null, null)));
        r.put("payment-setup GET", () -> {
            as(inst);
            paymentSetup.get(inst, who);
        });
        r.put("pos settings PUT", () -> {
            as(inst);
            posSettings.update(who, inst, new PosDtos.SettingsRequest(null, null, null, List.of("CASH"), null));
        });
        r.put("print-settings GET", () -> getPrint(inst, who));
        r.put("print-settings PUT", () -> putPrint(inst, who, "{\"labels\":{\"show_qr\":true}}"));
        r.put("storefront-settings GET", () -> getStorefront(inst, who));
        r.put("storefront-settings PUT", () -> putStorefront(inst, who, "{\"content_blocks\":[]}"));
        return r;
    }

    /** A site tag that names a deleted catalogue: the storefront settings read answers with no site, not a 500. */
    @Test
    @Order(44)
    void f4_aSiteTagOfADeletedCatalogueDoesNotBreakTheRead() {
        db.update("INSERT INTO institute_catalog_api_settings (institute_id, site_tag) VALUES (?, ?)", instA,
                "gone-" + run);
        try {
            Map<String, Object> got = getStorefront(instA, admin);
            assertNull(got.get("site"));
            assertNotNull(got.get("version"));
        } finally {
            db.update("DELETE FROM institute_catalog_api_settings WHERE institute_id = ?", instA);
        }
    }

    @Test
    @Order(50)
    void t1_learnersShoppersAndOtherShopsAreRefusedEverywhere() {
        String other = shop(UUID.randomUUID().toString(), "Sample Shop");
        CustomUserDetails otherAdmin = user("otheradmin-" + run, "ADMIN");
        CustomUserDetails shopper = user("shopper-" + run);
        Map<String, String> codes = new LinkedHashMap<>();
        String before = data(instA).toString();
        long audits = allAudits(instA);
        for (CustomUserDetails who : List.of(learner, shopper)) {
            routes(who, instA).forEach((name, call) -> codes.put(who.getUserId() + " " + name, denied(call)));
        }
        // An admin of another shop: the clientId header names that shop, the request names shop A.
        clientOverride = other;
        try {
            routes(otherAdmin, instA).forEach((name, call) -> codes.put("other-admin " + name, denied(call)));
        } finally {
            clientOverride = null;
        }
        // A cashier and warehouse staff write nothing.
        for (CustomUserDetails who : List.of(cashier, warehouse)) {
            routes(who, instA).forEach((name, call) -> {
                if (name.endsWith("PUT") || name.endsWith("POST")) {
                    codes.put(who.getUserId() + " " + name, denied(call));
                }
            });
        }
        assertEquals(before, data(instA).toString(), "nothing written by a refused caller");
        assertEquals(audits, allAudits(instA));
        System.out.println("T1 refusals: " + codes);
    }

    @Test
    @Order(51)
    void t2_aShopWithoutTheModuleGetsFeatureDisabledOnEveryRoute() {
        String off = UUID.randomUUID().toString();
        db.update("INSERT INTO institutes (id, name, learner_portal_base_url) VALUES (?, ?, ?)", off,
                "Sample Shop " + off.substring(0, 8), "https://off-" + off.substring(0, 8) + ".example.com");
        capabilityResolver.evict(off);
        CustomUserDetails offAdmin = user("offadmin-" + run, "ADMIN");
        routes(offAdmin, off).forEach((name, call) -> assertEquals("FEATURE_DISABLED", denied(call), name));
        // One feature off: the storefront settings follow the catalogue, the shipping rule the orders.
        String noCat = shop(UUID.randomUUID().toString(), "Sample Shop");
        featureOff(noCat, "commerce.catalogue");
        assertEquals("FEATURE_DISABLED", denied(() -> getStorefront(noCat, admin)));
        assertEquals("FEATURE_DISABLED", denied(() -> putStorefront(noCat, admin, "{\"content_blocks\":[]}")));
        // Print settings follow stock or the counter: with both off they are refused.
        String noPrint = shop(UUID.randomUUID().toString(), "Sample Shop");
        featureOff(noPrint, "commerce.stock");
        featureOff(noPrint, "commerce.pos");
        assertEquals("FEATURE_DISABLED", denied(() -> getPrint(noPrint, admin)));
    }

    @Test
    @Order(60)
    void noSecretOrLockLeftBehind() {
        assertEquals(0, count("SELECT count(*) FROM commerce_audit WHERE institute_id IN (?, ?) AND (old_value_json::text "
                + "ILIKE '%secret%' OR new_value_json::text ILIKE '%secret%')", instA, instB));
        if (sessionB != null) {
            header(instB);
            assertEquals(1, count("SELECT count(*) FROM pos_session WHERE id = ? AND status = 'OPEN'", sessionB));
        }
        fail_if_any_unexpected_active_series();
    }

    private void fail_if_any_unexpected_active_series() {
        long active = count("SELECT count(*) FROM commerce_document_series WHERE institute_id = ? AND register_id = ? "
                + "AND status = 'ACTIVE' AND kind = 'SYSTEM'", instB, registerB);
        if (active != 1) {
            fail("register B has " + active + " ACTIVE system series");
        }
    }
}
