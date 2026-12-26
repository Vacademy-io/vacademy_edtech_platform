package vacademy.io.admin_core_service.features.site_plan.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanCreateRequest;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanResponse;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanUnitDto;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanUnitsUpdateRequest;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanUnitsUpdateRequest.Change;
import vacademy.io.admin_core_service.features.site_plan.entity.SitePlan;
import vacademy.io.admin_core_service.features.site_plan.entity.SitePlanUnit;
import vacademy.io.admin_core_service.features.site_plan.repository.SitePlanRepository;
import vacademy.io.admin_core_service.features.site_plan.repository.SitePlanUnitRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SitePlanServiceTest {

    private static final String DRAWING = """
            {"width":100,"height":100,"shapes":[{"kind":"road","d":"M0 0L10 0L10 10Z"}],"labels":[],
             "units":[{"code":"A-1","d":"M0 0L5 0L5 5Z","x":2,"y":2},{"code":"A-2","d":"M5 0L9 0L9 5Z","x":7,"y":2}]}""";

    private final SitePlanRepository plans = mock(SitePlanRepository.class);
    private final SitePlanUnitRepository units = mock(SitePlanUnitRepository.class);
    private final InstituteAccessValidator access = mock(InstituteAccessValidator.class);
    private final SitePlanService service = new SitePlanService(plans, units, access);
    private final CustomUserDetails user = mock(CustomUserDetails.class);
    private final SitePlanUnit a1 = SitePlanUnit.builder().sitePlanId("p").code("A-1").sortOrder(0)
            .status("AVAILABLE").note("Ramesh ji").build();

    @BeforeEach
    void setUp() {
        when(user.getUserId()).thenReturn("u1");
        SitePlan plan = SitePlan.builder().id("p").instituteId("i").name("Colony").drawing(DRAWING).build();
        when(plans.findById("p")).thenReturn(Optional.of(plan));
        when(plans.findByIdAndInstituteId("p", "i")).thenReturn(Optional.of(plan));
        when(units.findBySitePlanIdOrderBySortOrderAsc("p")).thenReturn(List.of(a1));
        when(plans.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static SitePlanUnitsUpdateRequest update(String code, String status, String note) {
        return new SitePlanUnitsUpdateRequest(List.of(new Change(code, status, note, null, null)));
    }

    @Test
    void publicAnswerHasStatusButNoStaffNote() throws Exception {
        SitePlanResponse out = service.publicGet("p").orElseThrow();
        assertThat(out.getUnits().get(0).getStatus()).isEqualTo("AVAILABLE");
        String json = new ObjectMapper().writeValueAsString(out);
        assertThat(json).doesNotContain("Ramesh").doesNotContain("note").doesNotContain("updated_");
        assertThat(service.get(user, "i", "p").getUnits().get(0).getNote()).isEqualTo("Ramesh ji");
    }

    @Test
    void updateChangesStatusAndKeepsTheNoteWhenNotSent() {
        when(units.findBySitePlanIdAndCodeIn(eq("p"), anyCollection())).thenReturn(List.of(a1));
        service.updateUnits(user, "i", "p", update("A-1", "BOOKED", null));
        assertThat(a1.getStatus()).isEqualTo("BOOKED");
        assertThat(a1.getNote()).isEqualTo("Ramesh ji");
        assertThat(a1.getUpdatedBy()).isEqualTo("u1");
        service.updateUnits(user, "i", "p", update("A-1", null, ""));
        assertThat(a1.getStatus()).isEqualTo("BOOKED");
        assertThat(a1.getNote()).isNull();
    }

    @Test
    void updateRefusesUnknownPlotsStatusesOtherInstitutesAndNonStaff() {
        when(units.findBySitePlanIdAndCodeIn(eq("p"), anyCollection())).thenReturn(List.of());
        assertThatThrownBy(() -> service.updateUnits(user, "i", "p", update("Z-9", "BOOKED", null)))
                .isInstanceOf(VacademyException.class);
        when(units.findBySitePlanIdAndCodeIn(eq("p"), anyCollection())).thenReturn(List.of(a1));
        assertThatThrownBy(() -> service.updateUnits(user, "i", "p", update("A-1", "SOLD", null)))
                .isInstanceOf(VacademyException.class);
        assertThatThrownBy(() -> service.updateUnits(user, "other", "p", update("A-1", "BOOKED", null)))
                .isInstanceOf(VacademyException.class);
        doThrow(new VacademyException("no")).when(access).requireInstituteStaffOrSuperAdmin(user, "i");
        assertThatThrownBy(() -> service.updateUnits(user, "i", "p", update("A-1", "BOOKED", null)))
                .isInstanceOf(VacademyException.class);
        verify(units, never()).saveAllAndFlush(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void createStoresEveryDrawnPlotAndDefaultsToOnRequest() throws Exception {
        SitePlanCreateRequest request = new SitePlanCreateRequest();
        request.setName("Colony");
        request.setDrawing(new ObjectMapper().readTree(DRAWING));
        request.setUnits(List.of(SitePlanUnitDto.builder().code("A-1").status("BOOKED").build()));
        service.create(user, "i", request);
        ArgumentCaptor<List<SitePlanUnit>> rows = ArgumentCaptor.forClass(List.class);
        verify(units).saveAll(rows.capture());
        assertThat(rows.getValue()).extracting(SitePlanUnit::getCode).containsExactly("A-1", "A-2");
        assertThat(rows.getValue()).extracting(SitePlanUnit::getStatus).containsExactly("BOOKED", "ON_REQUEST");
    }

    @Test
    void roadsAndRateAreCheckedKeptWhenNotSentAndClearable() {
        when(units.findBySitePlanIdAndCodeIn(eq("p"), anyCollection())).thenReturn(List.of(a1));
        service.updateUnits(user, "i", "p", change("HOLD", "W:9,S:12", new BigDecimal("1450")));
        service.updateUnits(user, "i", "p", update("A-1", "AVAILABLE", null));
        assertThat(service.publicGet("p").orElseThrow().getUnits().get(0))
                .extracting(SitePlanUnitDto::getRoads, SitePlanUnitDto::getRatePerSqft)
                .containsExactly("W:9,S:12", new BigDecimal("1450"));
        for (String bad : List.of("West", "W:9;S:12", "W:9,", "W:123", "W:9,W:9,W:9,W:9,W:9")) {
            assertThatThrownBy(() -> service.updateUnits(user, "i", "p", change(null, bad, null)))
                    .isInstanceOf(VacademyException.class);
        }
        assertThatThrownBy(() -> service.updateUnits(user, "i", "p", change(null, null, new BigDecimal("-1"))))
                .isInstanceOf(VacademyException.class);
        service.updateUnits(user, "i", "p", change(null, "", BigDecimal.ZERO));
        assertThat(a1.getRoads()).isNull();
        assertThat(a1.getRatePerSqft()).isNull();
    }

    private static SitePlanUnitsUpdateRequest change(String status, String roads, BigDecimal rate) {
        return new SitePlanUnitsUpdateRequest(List.of(new Change("A-1", status, null, roads, rate)));
    }

    @Test
    void createRefusesAPathThatIsNotStraightLines() throws Exception {
        SitePlanCreateRequest request = new SitePlanCreateRequest();
        request.setName("Colony");
        request.setDrawing(new ObjectMapper().readTree(DRAWING.replace("M0 0L5 0L5 5Z", "url(javascript:x)")));
        assertThatThrownBy(() -> service.create(user, "i", request)).isInstanceOf(VacademyException.class);
    }
}
