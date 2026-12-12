package vacademy.io.admin_core_service.features.audience.service;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.audience.dto.LeadStatusDTO;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.common.exceptions.VacademyException;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Onboarding helpers for the stage › sub-status hierarchy:
 * <ul>
 *   <li><b>Starter packs</b>: a ready-made set of education loss reasons under Lost, or a standard
 *       pipeline of stages. Idempotent: anything whose key already exists is skipped.</li>
 *   <li><b>Group suggestions</b>: institutes already fake a hierarchy in labels
 *       ("Not Interested - Fees", "Not Interested - Location"). This reads the catalog and proposes
 *       the stage each such status belongs under. Read-only; the settings page applies a suggestion
 *       through the normal create / update endpoints.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class LeadStatusStarterService {

    private final LeadStatusRepository leadStatusRepository;
    private final LeadStatusService leadStatusService;

    /** Pack code → stage key (null = top-level rows) and the labels it adds. */
    private record Pack(String code, String title, String description, String parentKey, List<String[]> rows) {}

    private static final List<Pack> PACKS = List.of(
            new Pack("LOSS_REASONS", "Loss reasons",
                    "Why leads are lost, as sub-statuses of Lost: fees, competitor, timing, eligibility and more.",
                    LeadStatusGroups.LOST, List.of(
                    new String[]{"Fees too high", null},
                    new String[]{"Joined another institute", null},
                    new String[]{"Timing or location does not suit", null},
                    new String[]{"Not eligible", null},
                    new String[]{"Parent or family not convinced", null},
                    new String[]{"Wrong number or fake enquiry", null},
                    new String[]{"Not reachable", null},
                    new String[]{"Other", null})),
            new Pack("ADMISSION_PIPELINE", "Admission pipeline",
                    "Standard stages between New and Converted: Contacted, Interested, Counselling done, Application started.",
                    null, List.of(
                    new String[]{"Contacted", "#0ea5e9"},
                    new String[]{"Interested", "#8b5cf6"},
                    new String[]{"Counselling done", "#f59e0b"},
                    new String[]{"Application started", "#14b8a6"})),
            new Pack("SCHOOL_ADMISSION", "School admission",
                    "The usual steps of a school enquiry: campus visit, form given, interaction with the parents, admission offered.",
                    null, List.of(
                    new String[]{"Campus visit", "#0ea5e9"},
                    new String[]{"Form given", "#8b5cf6"},
                    new String[]{"Interaction done", "#f59e0b"},
                    new String[]{"Admission offered", "#14b8a6"})),
            new Pack("UNIVERSITY_ADMISSION", "College or university admission",
                    "The usual steps of a college enquiry: counselling, application started and submitted, test or interview, offer made.",
                    null, List.of(
                    new String[]{"Counselling done", "#f59e0b"},
                    new String[]{"Application started", "#14b8a6"},
                    new String[]{"Application submitted", "#0ea5e9"},
                    new String[]{"Test or interview", "#8b5cf6"},
                    new String[]{"Offer made", "#22c55e"})),
            new Pack("COACHING_ADMISSION", "Coaching admission",
                    "The usual steps of a coaching enquiry: demo class booked and attended, scholarship test taken, fee discussed.",
                    null, List.of(
                    new String[]{"Demo class booked", "#0ea5e9"},
                    new String[]{"Demo class attended", "#8b5cf6"},
                    new String[]{"Scholarship test taken", "#f59e0b"},
                    new String[]{"Fee discussed", "#14b8a6"})),
            new Pack("CALL_BACK_REASONS", "Call back",
                    "A Call back stage with the usual reasons: busy, asked to call later, after exams, decision pending.",
                    "CALL_BACK", List.of(
                    new String[]{"Busy, call later", null},
                    new String[]{"Call after exams", null},
                    new String[]{"Discussing with family", null},
                    new String[]{"Decision pending", null})));

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class PackInfo {
        private String code;
        private String title;
        private String description;
        private List<String> labels;
        /** How many of the labels the institute does not have yet. */
        private int missingCount;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class PackResult {
        private String code;
        private int created;
        private int skipped;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class GroupSuggestion {
        /** The stage label the statuses share, e.g. "Not Interested". */
        private String stageLabel;
        /** Id of an existing top-level status with that label, or null when the stage must be created. */
        private String existingStageId;
        private List<SuggestedChild> children;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static class SuggestedChild {
        private String id;
        private String label;
        /** The label without the stage prefix ("Fees" for "Not Interested - Fees"). */
        private String suggestedLabel;
    }

    // ── Starter packs ───────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<PackInfo> listPacks(String instituteId) {
        List<LeadStatus> catalog = leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(instituteId);
        List<PackInfo> out = new ArrayList<>();
        for (Pack p : PACKS) {
            int missing = 0;
            for (String[] row : p.rows()) {
                if (findByLabel(catalog, row[0], p.parentKey()) == null) missing++;
            }
            out.add(PackInfo.builder()
                    .code(p.code()).title(p.title()).description(p.description())
                    .labels(p.rows().stream().map(r -> r[0]).toList())
                    .missingCount(missing)
                    .build());
        }
        return out;
    }

    @Transactional
    public PackResult applyPack(String instituteId, String code, String actorUserId) {
        Pack pack = PACKS.stream().filter(p -> p.code().equalsIgnoreCase(code)).findFirst()
                .orElseThrow(() -> new VacademyException("Unknown starter pack: " + code));
        // Make sure New / Converted / Lost exist before hanging anything under Lost.
        leadStatusService.listForInstitute(instituteId);
        List<LeadStatus> catalog = leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(instituteId);

        LeadStatus parent = null;
        if (pack.parentKey() != null) {
            parent = leadStatusRepository.findByInstituteIdAndStatusKey(instituteId, pack.parentKey()).orElse(null);
            if (parent == null) {
                // The stage itself is part of the pack (e.g. Call back).
                parent = leadStatusService.create(instituteId, LeadStatusDTO.builder()
                        .statusKey(pack.parentKey()).label(pack.title()).color("#f97316")
                        .displayOrder(nextOrder(catalog)).build(), actorUserId);
                catalog = leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(instituteId);
            } else if (Boolean.FALSE.equals(parent.getIsActive())) {
                throw new VacademyException("The stage " + parent.getLabel() + " has been deleted. Restore it first.");
            } else if (parent.getParentId() != null) {
                throw new VacademyException(parent.getLabel() + " is a sub-status, so it cannot hold this pack.");
            }
        }

        int created = 0;
        int skipped = 0;
        int order = parent != null ? 1 : nextOrder(catalog);
        Set<String> takenKeys = new HashSet<>();
        for (LeadStatus s : catalog) if (s.getStatusKey() != null) takenKeys.add(s.getStatusKey());
        for (String[] row : pack.rows()) {
            // Checked here, not by catching create's duplicate-key error: an exception thrown
            // through that transactional call would mark this whole transaction rollback-only.
            String key = keyFor(parent != null ? parent.getStatusKey() + "_" + row[0] : row[0]);
            if (findByLabel(catalog, row[0], pack.parentKey()) != null || takenKeys.contains(key)) {
                skipped++;
                continue;
            }
            leadStatusService.create(instituteId, LeadStatusDTO.builder()
                    .label(row[0])
                    .color(row[1])
                    .parentId(parent != null ? parent.getId() : null)
                    .displayOrder(order++)
                    .build(), actorUserId);
            takenKeys.add(key);
            created++;
        }
        return PackResult.builder().code(pack.code()).created(created).skipped(skipped).build();
    }

    /** A row with this label under the given stage (or top-level when parentKey is null), case and spacing ignored. */
    private static LeadStatus findByLabel(List<LeadStatus> catalog, String label, String parentKey) {
        String wanted = norm(label);
        for (LeadStatus s : catalog) {
            if (s.getLabel() == null || !norm(s.getLabel()).equals(wanted)) continue;
            boolean sameLevel = parentKey == null
                    ? s.getParentId() == null
                    : parentKey.equals(LeadStatusGroups.groupOf(s)) && s.getParentId() != null;
            if (sameLevel) return s;
        }
        return null;
    }

    private static int nextOrder(List<LeadStatus> catalog) {
        return catalog.stream().map(LeadStatus::getDisplayOrder).filter(Objects::nonNull)
                .max(Integer::compareTo).orElse(0) + 1;
    }

    // ── Group suggestions ───────────────────────────────────────────────────

    /** "Stage - Reason", "Stage – Reason", "Stage: Reason", "Stage | Reason", "Stage (Reason)". */
    private static final Pattern SEPARATED = Pattern.compile("^\\s*(.+?)\\s*(?:\\s[-–—]\\s|[:|])\\s*(.+?)\\s*$");
    private static final Pattern BRACKETED = Pattern.compile("^\\s*(.+?)\\s*\\((.+)\\)\\s*$");

    @Transactional(readOnly = true)
    public List<GroupSuggestion> suggestGroups(String instituteId) {
        List<LeadStatus> active = leadStatusRepository.findByInstituteIdAndIsActiveTrueOrderByDisplayOrderAsc(instituteId);
        Set<String> parentsWithChildren = new HashSet<>();
        for (LeadStatus s : active) if (s.getParentId() != null) parentsWithChildren.add(s.getParentId());

        Map<String, LeadStatus> topLevelByLabel = new HashMap<>();
        for (LeadStatus s : active) {
            if (s.getParentId() == null && s.getLabel() != null) topLevelByLabel.put(norm(s.getLabel()), s);
        }

        Map<String, String> stageLabelByNorm = new LinkedHashMap<>();
        Map<String, List<SuggestedChild>> childrenByStage = new LinkedHashMap<>();
        for (LeadStatus s : active) {
            // Only plain top-level, non-system statuses can be moved under a stage.
            if (s.getParentId() != null || Boolean.TRUE.equals(s.getIsSystem())
                    || parentsWithChildren.contains(s.getId()) || s.getLabel() == null) continue;
            String[] split = split(s.getLabel());
            if (split == null) continue;
            String stageNorm = norm(split[0]);
            stageLabelByNorm.putIfAbsent(stageNorm, split[0].trim());
            childrenByStage.computeIfAbsent(stageNorm, k -> new ArrayList<>()).add(SuggestedChild.builder()
                    .id(s.getId()).label(s.getLabel()).suggestedLabel(split[1].trim()).build());
        }

        List<GroupSuggestion> out = new ArrayList<>();
        for (Map.Entry<String, List<SuggestedChild>> e : childrenByStage.entrySet()) {
            LeadStatus existing = topLevelByLabel.get(e.getKey());
            // Suggest when two or more share a prefix, or one matches an existing stage.
            if (e.getValue().size() < 2 && existing == null) continue;
            if (existing != null && existing.getParentId() != null) continue;
            out.add(GroupSuggestion.builder()
                    .stageLabel(existing != null ? existing.getLabel() : stageLabelByNorm.get(e.getKey()))
                    .existingStageId(existing != null ? existing.getId() : null)
                    .children(e.getValue())
                    .build());
        }
        return out;
    }

    static String[] split(String label) {
        Matcher m = SEPARATED.matcher(label);
        if (m.matches() && !m.group(1).isBlank() && !m.group(2).isBlank()) return new String[]{m.group(1), m.group(2)};
        m = BRACKETED.matcher(label);
        if (m.matches() && !m.group(1).isBlank() && !m.group(2).isBlank()) return new String[]{m.group(1), m.group(2)};
        return null;
    }

    /** Same normalisation LeadStatusService applies to a generated key. */
    private static String keyFor(String base) {
        return LeadStatusService.normalizeKey(base, null);
    }

    private static String norm(String v) {
        return v == null ? "" : v.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s_-]+", " ");
    }
}
