package vacademy.io.admin_core_service.features.live_session.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.live_session.dto.RegistrationFromResponseDTO;
import vacademy.io.admin_core_service.features.live_session.entity.SessionGuestRegistration;
import vacademy.io.admin_core_service.features.common.repository.CustomFieldRepository;
import vacademy.io.admin_core_service.features.live_session.repository.SessionGuestRegistrationRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class GetRegistrationDataService {

        private final CustomFieldRepository customFieldRepository;
        private final SessionGuestRegistrationRepository sessionGuestRegistrationRepository;
        private final LiveSessionPaymentService liveSessionPaymentService;
        private final InstituteRepository instituteRepository;
        private final InstituteSettingService instituteSettingService;
        private final ObjectMapper publicPageMapper = new ObjectMapper();

        public RegistrationFromResponseDTO getRegistrationData(String sessionId) {
                List<CustomFieldRepository.FlatFieldProjection> flatList = customFieldRepository
                                .getSessionCustomFieldsBySessionId(sessionId);

                if (flatList.isEmpty())
                        return null;

                CustomFieldRepository.FlatFieldProjection first = flatList.get(0);

                List<RegistrationFromResponseDTO.CustomFieldDTO> customFields = flatList.stream()
                                .filter(f -> f.getCustomFieldId() != null)
                                .map(f -> new RegistrationFromResponseDTO.CustomFieldDTO(
                                                f.getCustomFieldId(),
                                                f.getFieldKey(),
                                                f.getFieldName(),
                                                f.getFieldType(),
                                                f.getDefaultValue(),
                                                f.getConfig(),
                                                f.getFormOrder(),
                                                f.getIsMandatory(),
                                                f.getIsFilter(),
                                                f.getIsSortable(),
                                                f.getIsHidden()))
                                .collect(Collectors.toList());

                RegistrationFromResponseDTO response = new RegistrationFromResponseDTO(
                                first.getSessionId(),
                                first.getSessionTitle(),
                                first.getStartTime(),
                                first.getLastEntryTime(),
                                first.getAccessLevel(),
                                first.getInstituteId(),
                                first.getSubject(),
                                first.getCoverFileId(),
                                customFields,
                                null, null, null,
                                first.getRequireEmailVerification(),
                                first.getRequirePhoneVerification(),
                                first.getWhatsappOtpTemplateName(),
                                first.getWhatsappOtpSender(),
                                publicPageOf(first.getInstituteId()));

                // Paid session: surface the fee so the public form can show the price
                // and route the registrant through the payment step.
                liveSessionPaymentService.findActivePlan(sessionId).ifPresent(plan -> {
                        response.setPaymentRequired(true);
                        response.setPrice(plan.getActualPrice());
                        response.setCurrency(plan.getCurrency());
                });
                return response;
        }

        /** LIVE_SESSION_SETTING.publicPage for the institute; null when unset or unreadable. */
        private Map<String, Object> publicPageOf(String instituteId) {
                if (instituteId == null || instituteId.isBlank()) {
                        return null;
                }
                try {
                        return instituteRepository.findById(instituteId)
                                        .map(institute -> LiveSessionPublicPageSetting.from(
                                                        instituteSettingService.getSettingData(institute,
                                                                        SettingKeyEnums.LIVE_SESSION_SETTING.name()),
                                                        publicPageMapper))
                                        .orElse(null);
                } catch (Exception e) {
                        log.debug("Public page setting unreadable for institute {}, using the fixed layout", instituteId, e);
                        return null;
                }
        }

        public Optional<String> checkEmailRegistration(String email, String sessionId) {
                return sessionGuestRegistrationRepository
                                .findBySessionIdAndEmail(sessionId, email)
                                .map(SessionGuestRegistration::getId);
        }

}
