package vacademy.io.admin_core_service.features.live_session.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.common.entity.CustomFieldValues;
import vacademy.io.admin_core_service.features.common.entity.CustomFields;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldValuesRepository;
import vacademy.io.admin_core_service.features.live_session.entity.SessionGuestRegistration;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;
import vacademy.io.admin_core_service.features.live_session.util.GuestFormFieldResolver;
import vacademy.io.admin_core_service.features.user_subscription.enums.PaymentOptionSource;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentOptionRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The people who registered for a public live class through its registration form, shaped for
 * class messages (confirmation, reminders, "class started").
 *
 * <p>A registrant's name lives only in the form answers ({@code custom_field_values} with source
 * {@code EXTERNAL_PARTICIPANT}), so it is read from the first NAME-type answer, using the same
 * field classification as the registration workflow and CRM lead capture.
 *
 * <p>On a paid class only registrants who have paid are returned: the message carries their
 * join link, and an unpaid registrant cannot use it yet.
 *
 * <p>Reads repositories only (no live-session services) so it can be used from the scheduler,
 * the registration path and the payment path without forming a bean cycle.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiveClassGuestRecipientService {

    private static final String EXTERNAL_PARTICIPANT = "EXTERNAL_PARTICIPANT";
    private static final String PAYMENT_STATUS_PAID = "PAID";
    private static final String STATUS_ACTIVE = "ACTIVE";
    /** Keeps the custom-field IN (...) list well under the driver's bind-parameter limit. */
    private static final int ANSWER_LOOKUP_CHUNK = 1000;

    private final SessionGuestRegistrationRepository registrationRepository;
    private final CustomFieldValuesRepository customFieldValuesRepository;
    private final CustomFieldRepository customFieldRepository;
    private final PaymentOptionRepository paymentOptionRepository;

    /** One registrant, ready to be messaged. Email and phone may each be null, never both. */
    public record GuestRecipient(String registrationId, String fullName, String email, String mobileNumber) {
    }

    /** Every registrant of the session who may receive class messages. Never throws. */
    public List<GuestRecipient> findRecipients(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return List.of();
        }
        try {
            List<SessionGuestRegistration> registrations = registrationRepository.findBySessionId(sessionId);
            if (registrations.isEmpty()) {
                return List.of();
            }
            if (isPaidSession(sessionId)) {
                registrations = registrations.stream()
                        .filter(reg -> PAYMENT_STATUS_PAID.equals(reg.getPaymentStatus()))
                        .collect(Collectors.toList());
            }
            return toRecipients(registrations);
        } catch (Exception e) {
            log.warn("Could not load registrants of live session {}: {}", sessionId, e.getMessage(), e);
            return List.of();
        }
    }

    /**
     * One registrant, when they may receive class messages now: the registration exists and,
     * on a paid class, is paid.
     */
    public Optional<GuestRecipient> findRecipient(String registrationId) {
        if (!StringUtils.hasText(registrationId)) {
            return Optional.empty();
        }
        Optional<SessionGuestRegistration> registration = registrationRepository.findById(registrationId);
        if (registration.isEmpty()) {
            return Optional.empty();
        }
        SessionGuestRegistration reg = registration.get();
        if (isPaidSession(reg.getSessionId()) && !PAYMENT_STATUS_PAID.equals(reg.getPaymentStatus())) {
            return Optional.empty();
        }
        return toRecipients(List.of(reg)).stream().findFirst();
    }

    /** The session that a registration belongs to, if the registration exists. */
    public Optional<String> findSessionId(String registrationId) {
        if (!StringUtils.hasText(registrationId)) {
            return Optional.empty();
        }
        return registrationRepository.findById(registrationId).map(SessionGuestRegistration::getSessionId);
    }

    private boolean isPaidSession(String sessionId) {
        return paymentOptionRepository.findFirstBySourceAndSourceIdAndStatusOrderByCreatedAtDesc(
                PaymentOptionSource.LIVE_SESSION.name(), sessionId, STATUS_ACTIVE).isPresent();
    }

    private List<GuestRecipient> toRecipients(List<SessionGuestRegistration> registrations) {
        Map<String, List<CustomFieldValues>> answersByRegistration = loadAnswers(
                registrations.stream().map(SessionGuestRegistration::getId).collect(Collectors.toList()));

        Map<String, CustomFields> fieldsById = new HashMap<>();
        List<String> fieldIds = answersByRegistration.values().stream()
                .flatMap(List::stream)
                .map(CustomFieldValues::getCustomFieldId)
                .filter(StringUtils::hasText)
                .distinct()
                .collect(Collectors.toList());
        if (!fieldIds.isEmpty()) {
            for (CustomFields field : customFieldRepository.findAllById(fieldIds)) {
                fieldsById.put(field.getId(), field);
            }
        }

        List<GuestRecipient> recipients = new ArrayList<>();
        for (SessionGuestRegistration reg : registrations) {
            List<CustomFieldValues> answers = new ArrayList<>(
                    answersByRegistration.getOrDefault(reg.getId(), List.of()));
            answers.sort(Comparator.comparingInt(answer -> formOrder(fieldsById.get(answer.getCustomFieldId()))));

            String fullName = firstAnswer(answers, fieldsById, GuestFormFieldResolver.Role.NAME);
            String email = StringUtils.hasText(reg.getEmail())
                    ? reg.getEmail()
                    : firstAnswer(answers, fieldsById, GuestFormFieldResolver.Role.EMAIL);
            String phone = StringUtils.hasText(reg.getMobileNumber())
                    ? reg.getMobileNumber()
                    : firstAnswer(answers, fieldsById, GuestFormFieldResolver.Role.PHONE);
            if (!StringUtils.hasText(email) && !StringUtils.hasText(phone)) {
                continue;
            }
            recipients.add(new GuestRecipient(reg.getId(), fullName,
                    StringUtils.hasText(email) ? email.trim() : null,
                    StringUtils.hasText(phone) ? phone.trim() : null));
        }
        return recipients;
    }

    private Map<String, List<CustomFieldValues>> loadAnswers(List<String> registrationIds) {
        Map<String, List<CustomFieldValues>> byRegistration = new HashMap<>();
        for (int from = 0; from < registrationIds.size(); from += ANSWER_LOOKUP_CHUNK) {
            List<String> chunk = registrationIds.subList(from,
                    Math.min(from + ANSWER_LOOKUP_CHUNK, registrationIds.size()));
            for (CustomFieldValues value : customFieldValuesRepository
                    .findBySourceTypeAndSourceIdIn(EXTERNAL_PARTICIPANT, chunk)) {
                byRegistration.computeIfAbsent(value.getSourceId(), id -> new ArrayList<>()).add(value);
            }
        }
        return byRegistration;
    }

    private static String firstAnswer(List<CustomFieldValues> answers, Map<String, CustomFields> fieldsById,
                                      GuestFormFieldResolver.Role role) {
        for (CustomFieldValues answer : answers) {
            CustomFields field = fieldsById.get(answer.getCustomFieldId());
            if (field == null || !StringUtils.hasText(answer.getValue())) {
                continue;
            }
            if (GuestFormFieldResolver.classify(field.getFieldKey(), field.getFieldName()) == role) {
                String value = answer.getValue().trim();
                // An optional phone field left blank still arrives as the widget's dial code.
                if (role == GuestFormFieldResolver.Role.PHONE
                        && SessionGuestRegistration.normalizeMobileNumber(value) != null
                        && SessionGuestRegistration.normalizeMobileNumber(value).length() < 7) {
                    continue;
                }
                return value;
            }
        }
        return null;
    }

    private static int formOrder(CustomFields field) {
        return field == null || field.getFormOrder() == null ? Integer.MAX_VALUE : field.getFormOrder();
    }
}
