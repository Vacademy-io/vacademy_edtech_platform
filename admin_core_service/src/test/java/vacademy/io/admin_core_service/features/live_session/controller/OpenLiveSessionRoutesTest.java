package vacademy.io.admin_core_service.features.live_session.controller;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.features.live_session.dto.GetSessionDetailsBySessionIdResponseDTO;
import vacademy.io.admin_core_service.features.live_session.dto.LiveSessionRegistrationPaymentResponseDTO;

import static org.junit.jupiter.api.Assertions.*;

class OpenLiveSessionRoutesTest {

    private static LiveSessionRegistrationPaymentResponseDTO found() {
        return LiveSessionRegistrationPaymentResponseDTO.builder()
                .registrationId("reg-1").invoiceId("inv-1").paymentRequired(true)
                .paymentStatus("PAID").instituteId("inst-1").build();
    }

    @Test
    void paymentInfoIdentityLookupKeepsIdsInLogMode() {
        var info = GetRegistrationData.guardIdentityLookup(found(), new OpenRouteGuard("log"), false);
        assertEquals("reg-1", info.getRegistrationId());
        assertEquals("inv-1", info.getInvoiceId());
    }

    @Test
    void paymentInfoIdentityLookupDropsIdsWhenEnforcing() {
        var info = GetRegistrationData.guardIdentityLookup(found(), new OpenRouteGuard("enforce"), false);
        assertNull(info.getRegistrationId());
        assertNull(info.getInvoiceId());
        assertTrue(info.isPaymentRequired());
        assertEquals("PAID", info.getPaymentStatus());
    }

    @Test
    void paymentInfoSignedInCallerKeepsIds() {
        var info = GetRegistrationData.guardIdentityLookup(found(), new OpenRouteGuard("enforce"), true);
        assertEquals("reg-1", info.getRegistrationId());
    }

    private static GetSessionDetailsBySessionIdResponseDTO session(String linkType) {
        return GetSessionDetailsBySessionIdResponseDTO.builder()
                .linkType(linkType).providerHostUrl("https://host/start?token=x").build();
    }

    @Test
    void guestSessionDropsHostLinkExceptForZoho() {
        assertNull(GuestController.withoutHostLink(session("zoom")).getProviderHostUrl());
        assertNull(GuestController.withoutHostLink(session("BBB_MEETING")).getProviderHostUrl());
        assertNull(GuestController.withoutHostLink(session(null)).getProviderHostUrl());
        assertNotNull(GuestController.withoutHostLink(session("zoho")).getProviderHostUrl());
        assertNotNull(GuestController.withoutHostLink(session("ZOHO_MEETING")).getProviderHostUrl());
    }

    private static GetRegistrationData registrationRoutes(String mode, java.util.Optional<String> existing) {
        GetRegistrationData controller = new GetRegistrationData(null);
        controller.openRouteGuard = new OpenRouteGuard("log");
        controller.liveSessionPaymentService = org.mockito.Mockito.mock(
                vacademy.io.admin_core_service.features.live_session.service.LiveSessionPaymentService.class);
        org.mockito.Mockito.when(controller.liveSessionPaymentService.existingRegistrationId(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(existing);
        controller.guestRegistrationReuseMode = mode;
        return controller;
    }

    @Test
    void existingRegistrationIsOnlyLoggedInLogMode() {
        var controller = registrationRoutes("log", java.util.Optional.of("reg-1"));
        assertFalse(controller.refuseExistingRegistration(GetRegistrationData.REGISTER_GUEST_ROUTE,
                null, "s-1", "a@example.com", null));
    }

    @Test
    void existingRegistrationIsRefusedWhenEnforcing() {
        var controller = registrationRoutes("enforce", java.util.Optional.of("reg-1"));
        assertTrue(controller.refuseExistingRegistration(GetRegistrationData.REGISTER_AND_PAY_ROUTE,
                null, "s-1", "a@example.com", null));
    }

    @Test
    void newRegistrationIsNeverRefused() {
        var controller = registrationRoutes("enforce", java.util.Optional.empty());
        assertFalse(controller.refuseExistingRegistration(GetRegistrationData.REGISTER_GUEST_ROUTE,
                null, "s-1", "new@example.com", null));
    }
}
