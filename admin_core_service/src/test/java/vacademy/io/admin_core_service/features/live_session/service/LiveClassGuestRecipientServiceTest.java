package vacademy.io.admin_core_service.features.live_session.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vacademy.io.admin_core_service.features.common.entity.CustomFieldValues;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldValuesRepository;
import vacademy.io.admin_core_service.features.live_session.entity.SessionGuestRegistration;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.service.LiveClassGuestRecipientService.GuestRecipient;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LiveClassGuestRecipientServiceTest {

    private static final String SESSION_ID = "session-1";

    @Mock
    private SessionGuestRegistrationRepository registrationRepository;
    @Mock
    private CustomFieldValuesRepository customFieldValuesRepository;
    @Mock
    private CustomFieldRepository customFieldRepository;
    @Mock
    private PaymentOptionRepository paymentOptionRepository;

    @InjectMocks
    private LiveClassGuestRecipientService service;

    private static SessionGuestRegistration registration(String id, String email, String phone, String paymentStatus) {
        return SessionGuestRegistration.builder()
                .id(id).sessionId(SESSION_ID).email(email).mobileNumber(phone).paymentStatus(paymentStatus)
                .build();
    }

    private static CustomFields field(String id, String key, String name, int order) {
        return CustomFields.builder().id(id).fieldKey(key).fieldName(name).formOrder(order).build();
    }

    private static CustomFieldValues answer(String registrationId, String fieldId, String value) {
        return CustomFieldValues.builder()
                .customFieldId(fieldId).sourceType("EXTERNAL_PARTICIPANT").sourceId(registrationId).value(value)
                .build();
    }

    private void freeSession() {
        when(paymentOptionRepository.findFirstBySourceAndSourceIdAndStatusOrderByCreatedAtDesc(
                eq("LIVE_SESSION"), eq(SESSION_ID), eq("ACTIVE"))).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("Name comes from the form's name answer; email and phone from the registration row")
    void readsNameFromFormAnswers() {
        freeSession();
        when(registrationRepository.findBySessionId(SESSION_ID)).thenReturn(List.of(
                registration("r1", "guest@example.com", "919876543210", null)));
        when(customFieldValuesRepository.findBySourceTypeAndSourceIdIn(eq("EXTERNAL_PARTICIPANT"), anyList()))
                .thenReturn(List.of(
                        answer("r1", "f-city", "Pune"),
                        answer("r1", "f-name", "Asha Rao")));
        when(customFieldRepository.findAllById(anyIterable())).thenReturn(List.of(
                field("f-name", "full_name", "Full Name", 0),
                field("f-city", "city", "City", 3)));

        List<GuestRecipient> recipients = service.findRecipients(SESSION_ID);

        assertEquals(1, recipients.size());
        GuestRecipient r = recipients.get(0);
        assertEquals("r1", r.registrationId());
        assertEquals("Asha Rao", r.fullName());
        assertEquals("guest@example.com", r.email());
        assertEquals("919876543210", r.mobileNumber());
    }

    @Test
    @DisplayName("A paid class only messages registrants who have paid")
    void paidSessionKeepsOnlyPaidRegistrants() {
        when(paymentOptionRepository.findFirstBySourceAndSourceIdAndStatusOrderByCreatedAtDesc(
                anyString(), eq(SESSION_ID), anyString())).thenReturn(Optional.of(new PaymentOption()));
        when(registrationRepository.findBySessionId(SESSION_ID)).thenReturn(List.of(
                registration("paid", "paid@example.com", null, "PAID"),
                registration("pending", "pending@example.com", null, "PENDING")));
        when(customFieldValuesRepository.findBySourceTypeAndSourceIdIn(eq("EXTERNAL_PARTICIPANT"), anyList()))
                .thenReturn(List.of());

        List<GuestRecipient> recipients = service.findRecipients(SESSION_ID);

        assertEquals(1, recipients.size());
        assertEquals("paid", recipients.get(0).registrationId());
        assertNull(recipients.get(0).fullName());
    }

    @Test
    @DisplayName("A skipped optional phone field (dial code only) is not used as a number")
    void ignoresDialCodeOnlyPhoneAnswer() {
        freeSession();
        when(registrationRepository.findBySessionId(SESSION_ID)).thenReturn(List.of(
                registration("r1", "guest@example.com", null, null)));
        when(customFieldValuesRepository.findBySourceTypeAndSourceIdIn(eq("EXTERNAL_PARTICIPANT"), anyList()))
                .thenReturn(List.of(answer("r1", "f-phone", "+91")));
        when(customFieldRepository.findAllById(anyIterable())).thenReturn(List.of(
                field("f-phone", "phone_number", "Phone Number", 2)));

        List<GuestRecipient> recipients = service.findRecipients(SESSION_ID);

        assertEquals(1, recipients.size());
        assertNull(recipients.get(0).mobileNumber());
    }

    @Test
    @DisplayName("An unpaid registration on a paid class is not messaged on its own either")
    void findRecipientSkipsUnpaidRegistration() {
        when(registrationRepository.findById("pending")).thenReturn(Optional.of(
                registration("pending", "pending@example.com", null, "PENDING")));
        when(paymentOptionRepository.findFirstBySourceAndSourceIdAndStatusOrderByCreatedAtDesc(
                anyString(), eq(SESSION_ID), anyString())).thenReturn(Optional.of(new PaymentOption()));

        assertTrue(service.findRecipient("pending").isEmpty());
    }
}
