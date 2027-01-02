package vacademy.io.admin_core_service.features.product_config.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.product_config.dto.AlertResultDTO;
import vacademy.io.admin_core_service.features.product_config.dto.ProductSettingsDTO;
import vacademy.io.admin_core_service.features.product_config.dto.PurchaseEventDTO;
import vacademy.io.admin_core_service.features.product_config.dto.SignupEventDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductAlertServiceTest {

    @Mock PlatformProductService products;
    @Mock PlatformWhatsAppClient whatsApp;
    @Mock NotificationService notifications;
    @InjectMocks ProductAlertService service;

    private ProductSettingsDTO product;
    private final SignupEventDTO event = SignupEventDTO.builder().instituteId("i1").instituteName("Sun\nrise <b>School</b>")
            .fullName("A Teacher").email("a@s.in").phone("919876543210").method("Email OTP").trialEnds("8 Nov 2026").build();

    @BeforeEach
    void setUp() {
        product = ProductSettingsDTO.builder().productKey("evalezy").displayName("Evalezy")
                .fromEmail("hello@evalezy.com").fromName("Evalezy")
                .signupAlertEmails("one@x.com, two@x.com").signupAlertWhatsapp("919000000001,919000000002").build();
        lenient().when(products.get("evalezy")).thenReturn(product);
    }

    @Test
    void everyRecipientGetsOneAndTheResultSaysSo() {
        when(whatsApp.sendTemplate(anyString(), anyString(), anyString(), anyList())).thenReturn(null);
        AlertResultDTO result = service.signupCompleted("evalezy", event);
        assertEquals(4, result.getDeliveries().size());
        assertTrue(result.getDeliveries().stream().allMatch(AlertResultDTO.Delivery::isSent));
        verify(notifications, times(2)).sendUnified(any());
        verify(whatsApp).sendTemplate(eq("919000000001"), eq("product_signup_alert"), eq("en"), anyList());
    }

    @Test
    void theMailShowsTheVisitsUtmOnlyWhenItHadSome() {
        product.setSignupAlertWhatsapp(null);
        SignupEventDTO tagged = SignupEventDTO.builder().fullName("A Teacher").email("a@s.in").method("Email OTP")
                .source("website").utmSource("instagram").utmMedium(" ").utmCampaign("launch").build();
        assertEquals("instagram / launch", ProductAlertService.utmLine(tagged));
        assertNull(ProductAlertService.utmLine(event));
        service.signupCompleted("evalezy", tagged);
        ArgumentCaptor<UnifiedSendRequest> mail = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(notifications, times(2)).sendUnified(mail.capture());
        String body = mail.getValue().getOptions().getEmailBody();
        assertTrue(body.contains(">UTM</td><td>instagram / launch<"), body);
        assertTrue(body.contains(">Came from</td><td>website<"), body);
    }

    @Test
    void theMailEscapesWhatThePublicFormTyped() {
        product.setSignupAlertWhatsapp(null);
        service.signupCompleted("evalezy", event);
        ArgumentCaptor<UnifiedSendRequest> mail = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(notifications, times(2)).sendUnified(mail.capture());
        String body = mail.getValue().getOptions().getEmailBody();
        assertFalse(body.contains("<b>School"), body);
        assertTrue(body.contains("&lt;b&gt;School"), body);
        assertFalse(mail.getValue().getOptions().getEmailSubject().contains("\n"));
        assertEquals("hello@evalezy.com", mail.getValue().getOptions().getFromEmail());
    }

    @Test
    void whatsAppVariablesAreSevenAndNeverBlankOrMultiline() {
        List<String> variables = ProductAlertService.variables(product, SignupEventDTO.builder()
                .fullName("  ").instituteName("Sun\n\trise    School").build());
        assertEquals(ProductAlertService.VARIABLE_COUNT, variables.size());
        assertEquals("-", variables.get(1));
        assertEquals("Sun rise School", variables.get(2));
        assertTrue(variables.stream().noneMatch(String::isBlank));
    }

    @Test
    void oneFailureNeverStopsTheOthersOrThrows() {
        doThrow(new RuntimeException("smtp")).when(notifications).sendUnified(any());
        when(whatsApp.sendTemplate(eq("919000000001"), anyString(), anyString(), anyList())).thenReturn("Template not approved");
        when(whatsApp.sendTemplate(eq("919000000002"), anyString(), anyString(), anyList())).thenThrow(new RuntimeException("net"));
        AlertResultDTO result = service.signupCompleted("evalezy", event);
        assertEquals(4, result.getDeliveries().size());
        assertTrue(result.getDeliveries().stream().noneMatch(AlertResultDTO.Delivery::isSent));
        assertEquals("Template not approved", result.getDeliveries().get(2).getError());
    }

    @Test
    void noRecipientsSendNothing() {
        product.setSignupAlertEmails(null);
        product.setSignupAlertWhatsapp(" ");
        assertTrue(service.signupCompleted("evalezy", event).getDeliveries().isEmpty());
        verifyNoInteractions(notifications, whatsApp);
    }

    @Test
    void aTemplateMustUseEveryVariable() {
        ProductAlertService.requireAllVariables(ProductAlertService.DEFAULT_BODY);
        assertThrows(VacademyException.class, () -> ProductAlertService.requireAllVariables("New {{1}} sign-up"));
        assertThrows(VacademyException.class, () -> ProductAlertService.requireAllVariables(
                ProductAlertService.DEFAULT_BODY + " {{8}}"));
    }

    @Test
    void registeringNeedsTheBusinessAccountId() {
        assertThrows(VacademyException.class, () -> service.registerTemplate("evalezy", null));
        verifyNoInteractions(whatsApp);
    }

    private final PurchaseEventDTO purchase = PurchaseEventDTO.builder().instituteId("i1")
            .instituteName("Sun\nrise <b>School</b>").email("a@s.in").phone("919876543210").location("Pune, Maharashtra")
            .kind("New purchase").plan("Starter").amount("₹29,500").paidOn("15 Dec 2026").invoiceNumber("VT/2627/I00012").build();

    @Test
    void aPurchaseGoesToEveryRecipientWithTheEightVariables() {
        when(whatsApp.sendTemplate(anyString(), anyString(), anyString(), anyList())).thenReturn(null);
        AlertResultDTO result = service.purchaseCompleted("evalezy", purchase);
        assertEquals(4, result.getDeliveries().size());
        assertTrue(result.getDeliveries().stream().allMatch(AlertResultDTO.Delivery::isSent));
        verify(notifications, times(2)).sendUnified(any());
        ArgumentCaptor<List<String>> variables = ArgumentCaptor.forClass(List.class);
        verify(whatsApp).sendTemplate(eq("919000000001"), eq("product_purchase_alert"), eq("en"), variables.capture());
        assertEquals(List.of("Evalezy", "New purchase", "Sun rise <b>School</b>", "a@s.in", "919876543210", "Starter",
                "₹29,500", "15 Dec 2026"), variables.getValue());
    }

    @Test
    void thePurchaseMailEscapesAndCarriesTheInvoice() {
        product.setSignupAlertWhatsapp(null);
        service.purchaseCompleted("evalezy", purchase);
        ArgumentCaptor<UnifiedSendRequest> mail = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(notifications, times(2)).sendUnified(mail.capture());
        String body = mail.getValue().getOptions().getEmailBody();
        assertTrue(body.contains("&lt;b&gt;School"), body);
        assertTrue(body.contains(">Amount paid</td><td>₹29,500<"), body);
        assertTrue(body.contains(">Invoice</td><td>VT/2627/I00012<"), body);
        String subject = mail.getValue().getOptions().getEmailSubject();
        assertEquals("Evalezy purchase: Sun rise <b>School</b>, Starter, ₹29,500", subject);
    }

    @Test
    void aFailedPurchaseAlertNeverThrows() {
        when(products.get("evalezy")).thenThrow(new RuntimeException("db down"));
        assertTrue(service.purchaseCompleted("evalezy", purchase).getDeliveries().isEmpty());
    }

    @Test
    void thePurchaseTemplateMustUseAllEightVariables() {
        product.setWhatsappWabaId("waba1");
        assertThrows(VacademyException.class, () -> service.registerPurchaseTemplate("evalezy", "Paid {{1}} {{2}}"));
        assertThrows(VacademyException.class, () -> service.registerPurchaseTemplate("evalezy",
                ProductAlertService.PURCHASE_BODY + " {{9}}"));
        when(whatsApp.findTemplate("waba1", "product_purchase_alert", "en")).thenReturn(
                vacademy.io.admin_core_service.features.product_config.dto.AlertTemplateDTO.builder()
                        .name("product_purchase_alert").language("en").status("PENDING").build());
        assertEquals("PENDING", service.registerPurchaseTemplate("evalezy", null).getStatus());
        verify(whatsApp).createTemplate(eq("waba1"), eq("product_purchase_alert"), eq("en"),
                eq(ProductAlertService.PURCHASE_BODY), anyList());
    }
}
