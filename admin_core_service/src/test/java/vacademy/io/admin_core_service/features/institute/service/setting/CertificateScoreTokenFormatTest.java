package vacademy.io.admin_core_service.features.institute.service.setting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * How marks print on a certificate: "80%" and "25/30", never "80.0%" or "24.999999/30".
 */
class CertificateScoreTokenFormatTest {

    @Test
    void wholeNumbersPrintWithoutDecimals() {
        assertEquals("80", InstituteSettingService.formatScoreNumber(80.0));
        assertEquals("0", InstituteSettingService.formatScoreNumber(0.0));
        assertEquals("100", InstituteSettingService.formatScoreNumber(100.0));
    }

    @Test
    void partialMarksKeepAtMostTwoDecimals() {
        assertEquals("83.3", InstituteSettingService.formatScoreNumber(83.3));
        assertEquals("7.5", InstituteSettingService.formatScoreNumber(7.5));
        assertEquals("2.33", InstituteSettingService.formatScoreNumber(2.3333333));
        assertEquals("25", InstituteSettingService.formatScoreNumber(24.999999));
    }
}
