package vacademy.io.admin_core_service.features.invoice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.invoice.util.CheckoutTax;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.common.institute.entity.Institute;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Adds an institute's tax on top of a course price at checkout, when it has switched that on
 * (Settings > Invoice > "Add tax at checkout"). See {@link CheckoutTax}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckoutTaxService {

    private final InstituteRepository instituteRepository;
    private final InstituteSettingService instituteSettingService;
    private final PackageSessionRepository packageSessionRepository;

    /**
     * @param netAmount the price after any discount, before tax
     * @return the amount to charge: {@code netAmount} untouched when the setting is off, there is
     *         nothing to pay, or the settings cannot be read
     */
    public double addTax(String instituteId, List<String> packageSessionIds, double netAmount) {
        if (netAmount <= 0 || instituteId == null) {
            return netAmount;
        }
        try {
            Institute institute = instituteRepository.findById(instituteId).orElse(null);
            if (institute == null) {
                return netAmount;
            }
            Object data = instituteSettingService.getSettingData(institute, "INVOICE_SETTING");
            if (!(data instanceof Map<?, ?>)) {
                return netAmount;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> settings = (Map<String, Object>) data;
            if (!Boolean.TRUE.equals(settings.get(CheckoutTax.SETTING_KEY))) {
                return netAmount;
            }
            BigDecimal rate = CheckoutTax.rateFraction(settings, packageType(packageSessionIds));
            double gross = CheckoutTax.gross(netAmount, rate);
            log.info("Checkout tax for institute {}: {} + {}% = {}", instituteId, netAmount,
                    rate.movePointRight(2).stripTrailingZeros().toPlainString(), gross);
            return gross;
        } catch (Exception e) {
            // A checkout is never failed over this; the learner is charged the listed price.
            log.warn("Could not add checkout tax for institute {}: {}", instituteId, e.getMessage());
            return netAmount;
        }
    }

    /**
     * Each cart line with its own tax added, by the line's package type (a course and a delivery
     * charge may carry different rates). Same rules as {@link #addTax}: every amount comes back
     * untouched when the setting is off, the settings cannot be read, or a line has no price.
     *
     * @param packageTypes the package type of each line, same order as {@code nets} (null = unknown)
     * @param nets         each line's price before tax
     * @return the amount to charge for each line, same order and size as {@code nets}
     */
    public List<Double> addTaxToLines(String instituteId, List<String> packageTypes, List<Double> nets) {
        if (instituteId == null || nets == null || nets.isEmpty()) {
            return nets;
        }
        try {
            Institute institute = instituteRepository.findById(instituteId).orElse(null);
            if (institute == null) {
                return nets;
            }
            Object data = instituteSettingService.getSettingData(institute, "INVOICE_SETTING");
            if (!(data instanceof Map<?, ?>)) {
                return nets;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> settings = (Map<String, Object>) data;
            if (!Boolean.TRUE.equals(settings.get(CheckoutTax.SETTING_KEY))) {
                return nets;
            }
            List<Double> grossLines = new java.util.ArrayList<>(nets.size());
            for (int i = 0; i < nets.size(); i++) {
                String type = packageTypes != null && i < packageTypes.size() ? packageTypes.get(i) : null;
                Double net = nets.get(i);
                grossLines.add(net == null ? null : CheckoutTax.gross(net, CheckoutTax.rateFraction(settings, type)));
            }
            return grossLines;
        } catch (Exception e) {
            log.warn("Could not add checkout tax to the lines for institute {}: {}", instituteId, e.getMessage());
            return nets;
        }
    }

    private String packageType(List<String> packageSessionIds) {
        if (packageSessionIds == null) {
            return null;
        }
        for (var session : packageSessionRepository.findAllById(packageSessionIds)) {
            if (session.getPackageEntity() != null && session.getPackageEntity().getPackageType() != null
                    && !session.getPackageEntity().getPackageType().isBlank()) {
                return session.getPackageEntity().getPackageType();
            }
        }
        return null;
    }
}
