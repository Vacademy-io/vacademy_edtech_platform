package vacademy.io.admin_core_service.features.site_plan.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanCreateRequest;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanResponse;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanUnitDto;
import vacademy.io.admin_core_service.features.site_plan.dto.SitePlanUnitsUpdateRequest;
import vacademy.io.admin_core_service.features.site_plan.entity.SitePlan;
import vacademy.io.admin_core_service.features.site_plan.entity.SitePlanUnit;
import vacademy.io.admin_core_service.features.site_plan.repository.SitePlanRepository;
import vacademy.io.admin_core_service.features.site_plan.repository.SitePlanUnitRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.regex.Pattern;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Plot layouts. Staff of the institute read and change them; the public site
 * reads one by id, without the staff notes.
 */
@Service
@RequiredArgsConstructor
public class SitePlanService {

    static final Set<String> STATUSES = Set.of("AVAILABLE", "HOLD", "BOOKED", "ON_REQUEST");
    private static final String ROAD = "(N|NE|E|SE|S|SW|W|NW)(:\\d{1,2}(\\.\\d)?)?";
    private static final Pattern ROADS = Pattern.compile(ROAD + "(," + ROAD + "){0,3}");
    private static final BigDecimal MAX_RATE = new BigDecimal("1000000");
    private static final int MAX_NOTE = 500;
    private static final int MAX_PLANS = 20;

    private final SitePlanRepository plans;
    private final SitePlanUnitRepository units;
    private final InstituteAccessValidator accessValidator;
    private final ObjectMapper mapper = new ObjectMapper();

    public List<SitePlanResponse> list(CustomUserDetails user, String instituteId) {
        accessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return plans.findByInstituteIdOrderByCreatedAtAsc(instituteId).stream()
                .map(p -> SitePlanResponse.builder().id(p.getId()).name(p.getName()).build())
                .toList();
    }

    public SitePlanResponse get(CustomUserDetails user, String instituteId, String planId) {
        accessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        return toResponse(requirePlan(instituteId, planId), true);
    }

    public Optional<SitePlanResponse> publicGet(String planId) {
        return plans.findById(planId).map(p -> toResponse(p, false));
    }

    @Transactional
    public SitePlanResponse create(CustomUserDetails user, String instituteId, SitePlanCreateRequest request) {
        accessValidator.requireInstituteAdminOrSuperAdmin(user, instituteId);
        String name = request.getName() == null ? "" : request.getName().trim();
        if (name.isEmpty() || name.length() > 255) throw bad("name is required (up to 255 characters)");
        if (plans.findByInstituteIdOrderByCreatedAtAsc(instituteId).size() >= MAX_PLANS) {
            throw bad("an institute can have up to " + MAX_PLANS + " layouts");
        }
        Set<String> codes = SitePlanDrawing.requireValid(request.getDrawing());
        Map<String, SitePlanUnitDto> given = new HashMap<>();
        for (SitePlanUnitDto dto : request.getUnits() == null ? List.<SitePlanUnitDto>of() : request.getUnits()) {
            if (!codes.contains(dto.getCode())) throw bad("unit " + dto.getCode() + " is not on the drawing");
            given.put(dto.getCode(), dto);
        }
        SitePlan plan = plans.save(SitePlan.builder().instituteId(instituteId).name(name)
                .drawing(request.getDrawing().toString()).createdBy(user.getUserId()).build());
        List<SitePlanUnit> rows = new ArrayList<>();
        for (String code : codes) {
            SitePlanUnitDto dto = given.getOrDefault(code, new SitePlanUnitDto());
            rows.add(SitePlanUnit.builder().sitePlanId(plan.getId()).code(code).sortOrder(rows.size())
                    .dimensions(dto.getDimensions()).areaSqft(dto.getAreaSqft())
                    .status(dto.getStatus() == null ? "ON_REQUEST" : requireStatus(dto.getStatus()))
                    .roads(cleanRoads(dto.getRoads())).ratePerSqft(cleanRate(dto.getRatePerSqft()))
                    .note(cleanNote(dto.getNote()))
                    .updatedBy(user.getUserId()).updatedAt(now()).build());
        }
        units.saveAll(rows);
        return toResponse(plan, rows, true);
    }

    /** Changes only the plots named; a code that is not on the plan fails the whole call. */
    @Transactional
    public SitePlanResponse updateUnits(CustomUserDetails user, String instituteId, String planId,
                                        SitePlanUnitsUpdateRequest request) {
        accessValidator.requireInstituteStaffOrSuperAdmin(user, instituteId);
        SitePlan plan = requirePlan(instituteId, planId);
        Map<String, SitePlanUnitsUpdateRequest.Change> changes = new HashMap<>();
        if (request.getUnits() != null) request.getUnits().forEach(c -> changes.put(c.getCode(), c));
        if (changes.isEmpty()) throw bad("no plots to change");
        List<SitePlanUnit> rows = units.findBySitePlanIdAndCodeIn(planId, changes.keySet());
        if (rows.size() != changes.size()) throw bad("some plots are not on this layout");
        for (SitePlanUnit row : rows) {
            SitePlanUnitsUpdateRequest.Change change = changes.get(row.getCode());
            if (change.getStatus() != null) row.setStatus(requireStatus(change.getStatus()));
            if (change.getNote() != null) row.setNote(cleanNote(change.getNote()));
            if (change.getRoads() != null) row.setRoads(cleanRoads(change.getRoads()));
            if (change.getRatePerSqft() != null) row.setRatePerSqft(cleanRate(change.getRatePerSqft()));
            row.setUpdatedBy(user.getUserId());
            row.setUpdatedAt(now());
        }
        units.saveAllAndFlush(rows);
        return toResponse(plan, true);
    }

    private SitePlan requirePlan(String instituteId, String planId) {
        return plans.findByIdAndInstituteId(planId, instituteId)
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Layout not found"));
    }

    private SitePlanResponse toResponse(SitePlan plan, boolean staff) {
        return toResponse(plan, units.findBySitePlanIdOrderBySortOrderAsc(plan.getId()), staff);
    }

    private SitePlanResponse toResponse(SitePlan plan, List<SitePlanUnit> rows, boolean staff) {
        return SitePlanResponse.builder().id(plan.getId()).name(plan.getName()).drawing(parse(plan.getDrawing()))
                .units(rows.stream().map(u -> SitePlanUnitDto.builder()
                        .code(u.getCode()).dimensions(u.getDimensions()).areaSqft(u.getAreaSqft())
                        .status(u.getStatus()).roads(u.getRoads()).ratePerSqft(u.getRatePerSqft())
                        .note(staff ? u.getNote() : null)
                        .updatedAt(staff ? u.getUpdatedAt() : null)
                        .build()).toList())
                .build();
    }

    private JsonNode parse(String drawing) {
        try {
            return mapper.readTree(drawing);
        } catch (JsonProcessingException e) {
            throw new VacademyException(HttpStatus.INTERNAL_SERVER_ERROR, "The layout drawing cannot be read");
        }
    }

    private static String requireStatus(String status) {
        if (!STATUSES.contains(status)) throw bad("status must be AVAILABLE, HOLD, BOOKED or ON_REQUEST");
        return status;
    }

    private static String cleanRoads(String roads) {
        if (roads == null || roads.isBlank()) return null;
        String value = roads.trim();
        if (!ROADS.matcher(value).matches()) throw bad("roads must look like W:9 or W:9,S:12");
        return value;
    }

    private static BigDecimal cleanRate(BigDecimal rate) {
        if (rate == null || rate.signum() == 0) return null;
        if (rate.signum() < 0 || rate.compareTo(MAX_RATE) > 0) throw bad("rate_per_sqft is out of range");
        return rate;
    }

    private static String cleanNote(String note) {
        if (note == null || note.isBlank()) return null;
        String trimmed = note.trim();
        if (trimmed.length() > MAX_NOTE) throw bad("a note can have up to " + MAX_NOTE + " characters");
        return trimmed;
    }

    private static Timestamp now() {
        return Timestamp.from(Instant.now());
    }

    private static VacademyException bad(String message) {
        return new VacademyException(HttpStatus.BAD_REQUEST, message);
    }
}
