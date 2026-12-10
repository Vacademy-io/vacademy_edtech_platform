package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;

import java.util.*;

/**
 * Resolves the stage (group) a lead status belongs to, for the stage › sub-status hierarchy.
 *
 * <p>The rule the whole platform follows: <b>outcome checks compare on the group key, breakdowns
 * group on the status key.</b> A sub-status of Lost ("Lost › Fees too high") is closed, off the
 * SLA clock and counts as lost, exactly like Lost itself; a report still shows it as its own row,
 * and the frontend rolls rows up into their stage.</p>
 *
 * <p>Unknown keys (legacy profile values, keys of deleted rows, the {@code __NO_STATUS__}
 * sentinel) resolve to themselves, so callers never have to special-case them.</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LeadStatusGroups {

    public static final String CONVERTED = "CONVERTED";
    public static final String LOST = "LOST";
    public static final String NO_STATUS = "__NO_STATUS__";

    /** The two stages that close a lead: off the SLA clock, out of nurture. */
    public static final Set<String> TERMINAL_GROUPS = Set.of(CONVERTED, LOST);

    private final LeadStatusRepository leadStatusRepository;

    // ── Pure helpers (no DB) ────────────────────────────────────────────────

    /** The row's group key, falling back to its own key for rows saved before the hierarchy migration. */
    public static String groupOf(LeadStatus s) {
        if (s == null) return null;
        return StringUtils.hasText(s.getGroupKey()) ? s.getGroupKey() : s.getStatusKey();
    }

    /**
     * The value user_lead_profile.conversion_status should hold for a lead on this status:
     * always the STAGE key. The profile is read by literal key all over the platform, and not only
     * for Converted / Lost: open-lead counts, the revenue forecast and the counsellor handover
     * look for LEAD, the Admissions report for CALL_BACK. Storing a sub-status there would
     * drop those leads silently. The exact sub-status lives on audience_response.lead_status_id.
     */
    public static String profileKeyFor(LeadStatus s) {
        return groupOf(s);
    }

    public static boolean isConverted(LeadStatus s) {
        return CONVERTED.equals(groupOf(s));
    }

    public static boolean isLost(LeadStatus s) {
        return LOST.equals(groupOf(s));
    }

    /**
     * SQL condition: the person (alias {@code ulp}) is on one of the status keys bound as
     * {@code keysSql}. The profile holds the stage, so a key of a sub-status is looked up on the
     * person's enquiries. For settings and saved reports that may name either.
     */
    public static String profileOnStatusSql(String keysSql) {
        return "(ulp.conversion_status IN (" + keysSql + ") OR EXISTS ("
                + "SELECT 1 FROM audience_response sar JOIN lead_status sls ON sls.id = sar.lead_status_id "
                + "WHERE sar.user_id = ulp.user_id AND sar.audience_status = 'ACTIVE' "
                + "AND sls.institute_id = ulp.institute_id AND sls.parent_id IS NOT NULL "
                + "AND sls.group_key = ulp.conversion_status AND sls.status_key IN (" + keysSql + ")))";
    }

    // ── Catalog-backed lookups ──────────────────────────────────────────────

    /** Every status of the institute (inactive included), key → group key. */
    public Map<String, String> keyToGroup(String instituteId) {
        Map<String, String> map = new HashMap<>();
        if (!StringUtils.hasText(instituteId)) return map;
        for (LeadStatus s : safeCatalog(instituteId)) {
            if (s.getStatusKey() != null) map.put(s.getStatusKey(), groupOf(s));
        }
        return map;
    }

    /** Every status of the institute (inactive included), id → group key. */
    public Map<String, String> idToGroup(String instituteId) {
        Map<String, String> map = new HashMap<>();
        if (!StringUtils.hasText(instituteId)) return map;
        for (LeadStatus s : safeCatalog(instituteId)) {
            map.put(s.getId(), groupOf(s));
        }
        return map;
    }

    /**
     * Status id → the LABEL of its stage (its own label for a top-level status), for rows that
     * print a status outside the app: "Other" alone does not say whether the lead is Lost.
     */
    public Map<String, String> stageLabelById(Collection<LeadStatus> statuses) {
        Map<String, String> labels = new HashMap<>();
        if (statuses == null || statuses.isEmpty()) return labels;
        Set<String> parentIds = new HashSet<>();
        for (LeadStatus s : statuses) {
            if (s.getParentId() != null) parentIds.add(s.getParentId());
        }
        Map<String, String> parentLabel = new HashMap<>();
        if (!parentIds.isEmpty()) {
            for (LeadStatus p : leadStatusRepository.findAllById(parentIds)) parentLabel.put(p.getId(), p.getLabel());
        }
        for (LeadStatus s : statuses) {
            labels.put(s.getId(), s.getParentId() != null
                    ? parentLabel.getOrDefault(s.getParentId(), s.getLabel()) : s.getLabel());
        }
        return labels;
    }

    /** The group of a status key; an unknown key resolves to itself (uppercased compare is the caller's job). */
    public String groupOfKey(String instituteId, String statusKey) {
        if (!StringUtils.hasText(statusKey)) return statusKey;
        return keyToGroup(instituteId).getOrDefault(statusKey, statusKey);
    }

    /** Whether the key (a stage, a sub-status or a legacy profile value) is in the Converted or Lost group. */
    public boolean isClosedKey(String instituteId, String statusKey) {
        return TERMINAL_GROUPS.contains(groupOfKey(instituteId, statusKey));
    }

    /**
     * Expands a status-key CSV for a filter: each stage key is followed by the keys of all its
     * sub-statuses (deactivated ones too, so leads parked on a retired reason still match).
     * Sub-status keys and unknown keys pass through, order is kept and duplicates dropped.
     * Null or blank in → the same value out, so "no filter" stays "no filter".
     */
    public String expandStatusCsv(String instituteId, String csv) {
        if (!StringUtils.hasText(csv) || !StringUtils.hasText(instituteId)) return csv;
        List<LeadStatus> catalog = safeCatalog(instituteId);
        if (catalog.isEmpty()) return csv;

        Map<String, String> idByKey = new HashMap<>();
        Map<String, List<String>> childKeysByParentId = new HashMap<>();
        for (LeadStatus s : catalog) {
            if (s.getStatusKey() == null) continue;
            idByKey.put(s.getStatusKey(), s.getId());
            if (s.getParentId() != null) {
                childKeysByParentId.computeIfAbsent(s.getParentId(), k -> new ArrayList<>()).add(s.getStatusKey());
            }
        }
        if (childKeysByParentId.isEmpty()) return csv; // no hierarchy yet: the common case, untouched

        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String raw : csv.split(",")) {
            String key = raw.trim();
            if (key.isEmpty()) continue;
            out.add(key);
            String id = idByKey.get(key);
            if (id != null) {
                out.addAll(childKeysByParentId.getOrDefault(id, List.of()));
            }
        }
        return String.join(",", out);
    }

    /** Same as {@link #expandStatusCsv} for a key list. */
    public List<String> expandStatusKeys(String instituteId, Collection<String> keys) {
        if (keys == null || keys.isEmpty()) return keys == null ? null : new ArrayList<>(keys);
        String expanded = expandStatusCsv(instituteId, String.join(",", keys));
        return expanded == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(expanded.split(",")));
    }

    private List<LeadStatus> safeCatalog(String instituteId) {
        try {
            return leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(instituteId);
        } catch (Exception e) {
            log.warn("[LeadStatusGroups] catalog lookup failed for institute {}: {}", instituteId, e.getMessage());
            return List.of();
        }
    }
}
