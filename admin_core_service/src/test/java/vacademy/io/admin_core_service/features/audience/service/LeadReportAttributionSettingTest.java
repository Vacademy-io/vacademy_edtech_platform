package vacademy.io.admin_core_service.features.audience.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.common.institute.entity.Institute;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Which enquiry an admission is credited to: the first one unless the institute chose the latest. */
class LeadReportAttributionSettingTest {

    private LeadReportSettingService.ReportSettings read(String reports) {
        InstituteRepository institutes = mock(InstituteRepository.class);
        Institute institute = mock(Institute.class);
        when(institute.getSetting()).thenReturn(
                "{\"setting\":{\"LEAD_SETTING\":{\"data\":{\"reports\":" + reports + "}}}}");
        when(institutes.findById("inst-1")).thenReturn(Optional.of(institute));
        return new LeadReportSettingService(institutes, new ObjectMapper()).get("inst-1");
    }

    @Test
    void anInstituteThatChoseNothingKeepsTheFirstEnquiry() {
        for (String reports : new String[] {"{}", "{\"timezone\":\"Asia/Kolkata\"}", "{\"attribution\":\"FIRST\"}"}) {
            LeadReportSettingService.ReportSettings s = read(reports);
            assertThat(s.latestEnquiryAttribution()).isFalse();
            assertThat(s.stickySourceTypes()).isEmpty();
            assertThat(s.countReturningStudents()).isFalse();
        }
    }

    @Test
    void latestWithAStickySourceReachesTheQuery() {
        LeadReportSettingService.ReportSettings s = read(
                "{\"attribution\":\"LATEST\",\"sticky_source_types\":[\"Reference\"],\"count_returning_students\":true}");
        MapSqlParameterSource p = ReportSourceSql.bind(new MapSqlParameterSource(), s);
        assertThat(p.getValue("attrLatest")).isEqualTo(true);
        assertThat(p.getValue("stickySourcesCsv")).isEqualTo("reference");
        assertThat(p.getValue("countReturning")).isEqualTo(true);
    }

    @Test
    void aPaymentShowsTheAccountNameItWasRecordedWith() {
        String details = "{\"mode_label\":\"Cash\",\"sub_mode_label\":\"Cash Account, Pune\"}";
        assertThat(RevenueReportService.recordedLabel(details, "sub_mode_label", "CASH_PUNE")).isEqualTo("Cash Account, Pune");
        assertThat(RevenueReportService.recordedLabel("not json", "sub_mode_label", "CASH_PUNE")).isEqualTo("CASH_PUNE");
        assertThat(RevenueReportService.recordedLabel(null, "sub_mode_label", null)).isNull();
    }
}
