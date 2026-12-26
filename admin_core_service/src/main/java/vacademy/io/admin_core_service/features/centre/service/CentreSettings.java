package vacademy.io.admin_core_service.features.centre.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute.enums.SettingKeyEnums;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;

import java.math.BigDecimal;

/**
 * The centre settings of an institute ({@code CENTRE_SETTING}), read in one place. Every key
 * is optional and every default is the behaviour an institute had before the key existed.
 *
 * <ul>
 *   <li>{@code centreCollection} (boolean, default false): staff of a centre may record
 *       offline payments and set a plan discount for learners of their own centre.</li>
 *   <li>{@code centreMaxDiscountPercent} (number 0-100, default 0): the largest plan discount
 *       centre staff may set, as a percent of the plan's fee. 0 = none.</li>
 *   <li>{@code centreFeePlanEnrolment} (boolean, default = {@code centreCollection}): a centre
 *       may enrol a learner on one of the institute's fee plans offered for the batch.</li>
 * </ul>
 * {@code scopeFinanceToCentre} lives in the same setting and is read by {@link CentreScopeGuard}.
 */
@Slf4j
@Component
public class CentreSettings {

    static final String COLLECTION = "centreCollection";
    static final String MAX_DISCOUNT_PERCENT = "centreMaxDiscountPercent";
    static final String FEE_PLAN_ENROLMENT = "centreFeePlanEnrolment";

    /** What applies when nothing is configured or the setting cannot be read. */
    public static final Values DEFAULTS = new Values(false, BigDecimal.ZERO, false);

    public record Values(boolean centreCollection, BigDecimal centreMaxDiscountPercent,
                         boolean centreFeePlanEnrolment) {
    }

    private final ObjectProvider<InstituteSettingService> instituteSettingService;
    private final ObjectMapper objectMapper;

    public CentreSettings(ObjectProvider<InstituteSettingService> instituteSettingService, ObjectMapper objectMapper) {
        this.instituteSettingService = instituteSettingService;
        this.objectMapper = objectMapper;
    }

    public Values of(String instituteId) {
        if (!StringUtils.hasText(instituteId)) {
            return DEFAULTS;
        }
        try {
            Object raw = instituteSettingService.getObject().getSettingByInstituteIdAndKey(instituteId,
                    SettingKeyEnums.CENTRE_SETTING.name());
            return raw == null ? DEFAULTS : parse(objectMapper.valueToTree(raw));
        } catch (Exception e) {
            log.warn("centre_settings.read_failed instituteId={}: {}", instituteId, e.getMessage());
            return DEFAULTS;
        }
    }

    static Values parse(JsonNode node) {
        if (node == null || !node.isObject()) {
            return DEFAULTS;
        }
        boolean collection = node.path(COLLECTION).asBoolean(false);
        BigDecimal limit = BigDecimal.ZERO;
        JsonNode rawLimit = node.path(MAX_DISCOUNT_PERCENT);
        if (rawLimit.isNumber() || rawLimit.isTextual()) {
            try {
                limit = new BigDecimal(rawLimit.asText().trim());
            } catch (NumberFormatException e) {
                limit = BigDecimal.ZERO;
            }
        }
        if (limit.signum() < 0) {
            limit = BigDecimal.ZERO;
        } else if (limit.compareTo(BigDecimal.valueOf(100)) > 0) {
            limit = BigDecimal.valueOf(100);
        }
        JsonNode rawEnrolment = node.path(FEE_PLAN_ENROLMENT);
        boolean enrolment = rawEnrolment.isMissingNode() || rawEnrolment.isNull()
                ? collection : rawEnrolment.asBoolean(false);
        return new Values(collection, limit, enrolment);
    }
}
