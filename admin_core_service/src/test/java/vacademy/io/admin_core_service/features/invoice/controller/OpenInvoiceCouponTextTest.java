package vacademy.io.admin_core_service.features.invoice.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceDTO;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceLineItemDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceLinkSigner;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.parent_portal.controller.ParentPortalDetailController;
import vacademy.io.admin_core_service.features.parent_portal.service.ParentPortalDetailService;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * GET /open/v1/invoices/{ref}, the invoice behind a payment link: invoice.links.coupon-text
 * decides how a coupon's discount line reads there. The same invoice read with a sign-in, by
 * staff or on the learner side, reads the same with either value.
 */
class OpenInvoiceCouponTextTest {

    private static final String INSTITUTE = "inst-1";
    private static final String ID = "0f8fad5b-d9cb-469f-a165-70867728950e";
    private static final String REF = ID + "-abc123-0123456789abcdef0123456789abcdef";
    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private final InvoiceService invoiceService = mock(InvoiceService.class);
    private final InvoiceLinkSigner linkSigner = mock(InvoiceLinkSigner.class);

    @BeforeEach
    void setUp() {
        when(linkSigner.open(REF)).thenReturn(ID);
        when(invoiceService.getInvoiceById(ID)).thenAnswer(call -> invoice());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("clientId", INSTITUTE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    /** An unpaid invoice staff created with a coupon: a course line and the coupon's line. */
    private static InvoiceDTO invoice() {
        return InvoiceDTO.builder()
                .id(ID).invoiceNumber("INV-7").instituteId(INSTITUTE).userId("learner-1")
                .invoiceDate(LocalDateTime.of(2026, 12, 1, 10, 0)).dueDate(LocalDateTime.of(2026, 12, 31, 23, 59))
                .subtotal(new BigDecimal("800.00")).discountAmount(new BigDecimal("200.00"))
                .taxAmount(BigDecimal.ZERO).totalAmount(new BigDecimal("800.00")).currency("INR")
                .status("PENDING_PAYMENT").taxIncluded(false).source("ADMIN_MANUAL")
                .paymentLink("https://learner.example.com/pay/invoice/" + REF)
                .lineItems(List.of(
                        InvoiceLineItemDTO.builder().id("line-1").invoiceId(ID).itemType("SERVICE")
                                .description("Course fee").quantity(1).unitPrice(new BigDecimal("1000.00"))
                                .amount(new BigDecimal("1000.00")).build(),
                        InvoiceLineItemDTO.builder().id("line-2").invoiceId(ID).itemType("DISCOUNT")
                                .description("Coupon SAVE20").quantity(1).unitPrice(new BigDecimal("-200.00"))
                                .amount(new BigDecimal("-200.00")).build()))
                .build();
    }

    private OpenInvoiceController open(String couponText) {
        OpenInvoiceController controller = new OpenInvoiceController();
        ReflectionTestUtils.setField(controller, "invoiceService", invoiceService);
        ReflectionTestUtils.setField(controller, "linkSigner", linkSigner);
        controller.couponText = couponText;
        return controller;
    }

    private static JsonNode json(Object answer) {
        return MAPPER.valueToTree(answer);
    }

    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    @Test
    @DisplayName("show, a missing value and an unknown value: the answer with the coupon line as on the invoice")
    void show_theAnswerIsAsOnTheInvoice() {
        JsonNode asOnTheInvoice = json(invoice().forPaymentLink());
        assertEquals("Coupon SAVE20", asOnTheInvoice.get("line_items").get(1).get("description").asText());
        for (String value : new String[] { "show", " SHOW ", null, "", "  ", "hidden", "off", "true" }) {
            assertEquals(asOnTheInvoice, json(open(value).getInvoicePublic(REF).getBody()), String.valueOf(value));
        }
    }

    @Test
    @DisplayName("hide: the coupon line is named without the code, and nothing else differs")
    void hide_theCouponLineIsNamedWithoutTheCode() {
        JsonNode expected = json(invoice().forPaymentLink());
        ((ObjectNode) expected.get("line_items").get(1)).put("description", "Coupon discount");
        for (String value : new String[] { "hide", " Hide ", "HIDE" }) {
            JsonNode answer = json(open(value).getInvoicePublic(REF).getBody());
            assertEquals(expected, answer, value);
            assertFalse(answer.toString().contains("SAVE20"), value);
        }
    }

    @Test
    @DisplayName("the text is shown unless the deployment says hide")
    void theSwitchIsShowUnlessTheDeploymentSaysSo() throws Exception {
        java.util.Properties props = new java.util.Properties();
        try (java.io.InputStream in = getClass().getResourceAsStream("/application.properties")) {
            props.load(in);
        }
        assertEquals("${INVOICE_LINK_COUPON_TEXT:show}", props.getProperty("invoice.links.coupon-text"));
        org.springframework.beans.factory.annotation.Value value = OpenInvoiceController.class
                .getDeclaredField("couponText").getAnnotation(org.springframework.beans.factory.annotation.Value.class);
        assertEquals("${invoice.links.coupon-text:show}", value.value());
        assertEquals("show", new OpenInvoiceController().couponText);
    }

    @Test
    @DisplayName("read with a sign-in, by staff or on the learner side, the invoice reads the same with either value")
    void aSignedInReadIsTheSameWithEitherValue() {
        InvoiceController staffRoutes = new InvoiceController();
        ReflectionTestUtils.setField(staffRoutes, "invoiceService", invoiceService);
        ReflectionTestUtils.setField(staffRoutes, "instituteAccessValidator",
                ValidatorSwitches.off(new InstituteAccessValidator()));
        ParentPortalDetailService learnerSide = mock(ParentPortalDetailService.class);
        CustomUserDetails learner = principal("learner-1", "STUDENT");
        when(learnerSide.invoices(learner, "learner-1")).thenAnswer(call -> List.of(invoice()));
        when(linkSigner.forApp(ID)).thenReturn(REF);
        ParentPortalDetailController learnerRoutes = new ParentPortalDetailController(learnerSide, linkSigner);

        JsonNode staffAnswer = json(invoice());
        InvoiceDTO learnerCopy = invoice().withoutInternalDiscountNotes();
        learnerCopy.setId(REF);
        JsonNode learnerAnswer = json(List.of(learnerCopy));
        for (String value : new String[] { "show", "hide" }) {
            // The payment link is read first, with this value.
            JsonNode onTheLink = json(open(value).getInvoicePublic(REF).getBody());
            assertEquals("hide".equals(value), !onTheLink.toString().contains("SAVE20"), value);

            JsonNode staff = json(staffRoutes.getInvoice(ID, principal("admin", "ADMIN")).getBody());
            assertEquals(staffAnswer, staff, value);
            assertTrue(staff.toString().contains("Coupon SAVE20"), value);

            JsonNode onTheLearnerSide = json(learnerRoutes.invoices("learner-1", learner).getBody());
            assertEquals(learnerAnswer, onTheLearnerSide, value);
            assertTrue(onTheLearnerSide.toString().contains("Coupon SAVE20"), value);
        }
    }
}
