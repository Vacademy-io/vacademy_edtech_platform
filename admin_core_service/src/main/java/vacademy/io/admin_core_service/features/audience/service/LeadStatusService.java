package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.audience.dto.LeadStatusDTO;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.entity.AudienceResponse;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatus;
import vacademy.io.admin_core_service.features.audience.entity.LeadStatusHistory;
import vacademy.io.admin_core_service.features.audience.repository.AudienceRepository;
import vacademy.io.admin_core_service.features.audience.repository.AudienceResponseRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusHistoryRepository;
import vacademy.io.admin_core_service.features.audience.repository.LeadStatusRepository;
import vacademy.io.admin_core_service.features.timeline.enums.LeadJourneyActionType;
import vacademy.io.admin_core_service.features.timeline.service.TimelineEventService;
import vacademy.io.admin_core_service.features.workflow.enums.WorkflowTriggerEvent;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.exceptions.VacademyException;

import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Manages the per-institute lead status catalog (table-backed, replacing the LEAD_SETTING JSON)
 * and a lead's current status + transition history. Also the single entry point for changing a
 * lead's status — manual or automatic — so history and the LEAD_STATUS_CHANGED trigger are always consistent.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeadStatusService {

    private final LeadStatusRepository leadStatusRepository;
    private final LeadStatusHistoryRepository leadStatusHistoryRepository;
    private final AudienceResponseRepository audienceResponseRepository;
    private final AudienceRepository audienceRepository;
    private final WorkflowTriggerService workflowTriggerService;
    private final LeadTriggerContextBuilder leadTriggerContextBuilder;
    private final TimelineEventService timelineEventService;

    /**
     * @Lazy so the (one-way) edge to UserLeadProfileService can't trip Spring's eager
     * constructor-cycle detection. Used to mirror a per-response status change onto the
     * user's profile conversion_status (read by the side-view).
     */
    @Autowired
    @Lazy
    private UserLeadProfileService userLeadProfileService;

    /** Closes the person's other enquiries once a move to Converted commits. */
    @Autowired
    @Lazy
    private PersonConversionCloseService personConversionCloseService;

    /**
     * Starter statuses seeded the first time an institute opens Lead Statuses.
     * Keys align with the legacy conversion_status values (LEAD/CONVERTED/LOST) so the profile
     * widget and existing conversion logic (freeze on CONVERTED, the converted filter) stay consistent.
     * Institutes can rename these and add their own pipeline stages in Settings.
     */
    private static final String[][] DEFAULTS = {
            {"LEAD", "New", "#3b82f6", "1", "true"},
            {"CONVERTED", "Converted", "#16a34a", "2", "false"},
            {"LOST", "Lost", "#ef4444", "3", "false"},
    };

    // ── Catalog ────────────────────────────────────────────────────────────

    /** Active statuses for an institute, seeding the starter set on first access. */
    @Transactional
    public List<LeadStatus> listForInstitute(String instituteId) {
        return listForInstitute(instituteId, false);
    }

    /**
     * Statuses for an institute in TREE order: each stage followed by its sub-statuses, both by
     * display_order. Still a flat list, so every existing flat consumer keeps working.
     * {@code includeInactive} is for report rollups: a retired sub-status that still has leads
     * must keep resolving to its stage.
     */
    @Transactional
    public List<LeadStatus> listForInstitute(String instituteId, boolean includeInactive) {
        if (leadStatusRepository.countByInstituteId(instituteId) == 0) {
            seedDefaults(instituteId);
        }
        List<LeadStatus> rows = includeInactive
                ? leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(instituteId)
                : leadStatusRepository.findByInstituteIdAndIsActiveTrueOrderByDisplayOrderAsc(instituteId);
        return treeOrder(rows);
    }

    /** Stage, then its children, then the next stage. A child whose parent is not in the list is shown top-level. */
    static List<LeadStatus> treeOrder(List<LeadStatus> rows) {
        Comparator<LeadStatus> byOrder = Comparator
                .comparing((LeadStatus s) -> s.getDisplayOrder() != null ? s.getDisplayOrder() : 0)
                .thenComparing(s -> s.getLabel() != null ? s.getLabel() : "");
        Set<String> ids = new HashSet<>();
        for (LeadStatus s : rows) ids.add(s.getId());
        Map<String, List<LeadStatus>> children = new HashMap<>();
        List<LeadStatus> roots = new ArrayList<>();
        for (LeadStatus s : rows) {
            if (s.getParentId() != null && ids.contains(s.getParentId())) {
                children.computeIfAbsent(s.getParentId(), k -> new ArrayList<>()).add(s);
            } else {
                roots.add(s);
            }
        }
        roots.sort(byOrder);
        List<LeadStatus> out = new ArrayList<>(rows.size());
        for (LeadStatus root : roots) {
            out.add(root);
            // Most stages have no sub-statuses. Never sort a List.of() default here: it is
            // read-only and throws even when empty, which fails the whole status list.
            List<LeadStatus> kids = children.get(root.getId());
            if (kids == null) continue;
            kids.sort(byOrder);
            out.addAll(kids);
        }
        return out;
    }

    /** A status plus the number of active leads on it, for the move / delete confirmations. */
    @Transactional(readOnly = true)
    public LeadStatusDTO usage(String id) {
        LeadStatus s = leadStatusRepository.findById(id)
                .orElseThrow(() -> new VacademyException("Lead status not found: " + id));
        LeadStatusDTO dto = LeadStatusDTO.from(s);
        dto.setLeadCount(leadStatusRepository.countActiveLeadsOnStatus(id));
        return dto;
    }

    /**
     * Seed the New / Converted / Lost system defaults for an institute if it has none. Idempotent.
     *
     * <p>Called from the institute-signup flow so a new institute has its statuses immediately
     * (not just lazily on first GET). Runs in its OWN transaction (REQUIRES_NEW) so a failure here
     * — e.g. if the lead_status table is missing because migrations haven't run — is isolated and
     * can never roll back institute creation.</p>
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ensureDefaultsSeeded(String instituteId) {
        if (instituteId == null || instituteId.isBlank()) return;
        if (leadStatusRepository.countByInstituteId(instituteId) == 0) {
            seedDefaults(instituteId);
        }
    }

    private void seedDefaults(String instituteId) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        for (String[] d : DEFAULTS) {
            leadStatusRepository.save(LeadStatus.builder()
                    .instituteId(instituteId)
                    .statusKey(d[0])
                    .label(d[1])
                    .color(d[2])
                    .displayOrder(Integer.parseInt(d[3]))
                    .isDefault(Boolean.parseBoolean(d[4]))
                    .isActive(true)
                    .isSystem(true)   // New/Converted/Lost are non-deletable system defaults
                    .updatedAt(now)
                    .build());
        }
        log.info("[LeadStatus] Seeded {} default statuses for institute {}", DEFAULTS.length, instituteId);
    }

    @Transactional
    public LeadStatus create(String instituteId, LeadStatusDTO dto, String actorUserId) {
        LeadStatus parent = StringUtils.hasText(dto.getParentId())
                ? requireValidParent(instituteId, dto.getParentId(), null)
                : null;
        // A sub-status without an explicit key is keyed under its stage (LOST_FEES_TOO_HIGH), so
        // two stages can each have an "Other" without colliding in the institute-wide key space.
        String key = parent != null && !StringUtils.hasText(dto.getStatusKey())
                ? normalizeKey(parent.getStatusKey() + "_" + (dto.getLabel() != null ? dto.getLabel() : ""), null)
                : normalizeKey(dto.getStatusKey(), dto.getLabel());
        leadStatusRepository.findByInstituteIdAndStatusKey(instituteId, key).ifPresent(s -> {
            throw new VacademyException("A status with key " + key + " already exists");
        });
        LeadStatus saved = leadStatusRepository.save(LeadStatus.builder()
                .instituteId(instituteId)
                .statusKey(key)
                .label(dto.getLabel())
                // A new sub-status starts in its stage colour, so the chip reads as part of the stage.
                .color(StringUtils.hasText(dto.getColor()) ? dto.getColor() : (parent != null ? parent.getColor() : null))
                .displayOrder(dto.getDisplayOrder() != null ? dto.getDisplayOrder() : 0)
                .isDefault(Boolean.TRUE.equals(dto.getIsDefault()))
                // Absent on create means "offer it" — what every caller meant before
                // this column existed.
                .showInFilter(dto.getShowInFilter() == null || Boolean.TRUE.equals(dto.getShowInFilter()))
                .parentId(parent != null ? parent.getId() : null)
                .groupKey(parent != null ? parent.getStatusKey() : key)
                // Only a stage can demand a sub-status.
                .requireChild(parent == null && Boolean.TRUE.equals(dto.getRequireChild()))
                .warnOnChange(Boolean.TRUE.equals(dto.getWarnOnChange()))
                .isActive(true)
                .createdBy(actorUserId)
                .updatedBy(actorUserId)
                .updatedAt(new Timestamp(System.currentTimeMillis()))
                .build());
        if (Boolean.TRUE.equals(saved.getIsDefault())) {
            clearOtherDefaults(instituteId, saved.getId());
        }
        return saved;
    }

    @Transactional
    public LeadStatus update(String id, LeadStatusDTO dto, String actorUserId) {
        LeadStatus s = leadStatusRepository.findById(id)
                .orElseThrow(() -> new VacademyException("Lead status not found: " + id));
        Timestamp now = new Timestamp(System.currentTimeMillis());
        if (dto.getLabel() != null) s.setLabel(dto.getLabel());
        if (dto.getColor() != null) s.setColor(dto.getColor());
        if (dto.getDisplayOrder() != null) s.setDisplayOrder(dto.getDisplayOrder());
        if (dto.getIsActive() != null) {
            boolean active = Boolean.TRUE.equals(dto.getIsActive());
            if (!active) {
                // Same guards as DELETE: this path used to bypass the system-status protection.
                requireDeactivatable(s);
            } else if (s.getParentId() != null) {
                // Reviving a sub-status under a retired stage would make an orphan.
                leadStatusRepository.findById(s.getParentId())
                        .filter(p -> Boolean.FALSE.equals(p.getIsActive()))
                        .ifPresent(p -> {
                            throw new VacademyException("Restore the stage " + p.getLabel() + " first.");
                        });
            }
            // is_active = false through this endpoint is a soft delete just like DELETE, so it
            // must leave the same trail; otherwise a status disappears with no deleted_by and the
            // audit answer to "who removed this?" depends on which endpoint was used.
            applyActiveChange(s, active, actorUserId, now);
        }
        if (dto.getIsDefault() != null) s.setIsDefault(dto.getIsDefault());
        if (dto.getShowInFilter() != null) s.setShowInFilter(dto.getShowInFilter());
        if (dto.getParentId() != null) {
            moveUnder(s, dto.getParentId().isBlank() ? null : dto.getParentId());
        }
        if (dto.getRequireChild() != null) {
            if (Boolean.TRUE.equals(dto.getRequireChild()) && s.getParentId() != null) {
                throw new VacademyException("Only a stage can require a sub-status.");
            }
            s.setRequireChild(dto.getRequireChild());
        }
        if (dto.getWarnOnChange() != null) s.setWarnOnChange(dto.getWarnOnChange());
        s.setUpdatedBy(actorUserId);
        s.setUpdatedAt(now);
        LeadStatus saved = leadStatusRepository.save(s);
        if (Boolean.TRUE.equals(saved.getIsDefault())) {
            clearOtherDefaults(saved.getInstituteId(), saved.getId());
        }
        return saved;
    }

    /** Soft delete a custom status — keeps history references valid. System defaults cannot be deleted. */
    @Transactional
    public void deactivate(String id, String actorUserId) {
        leadStatusRepository.findById(id).ifPresent(s -> {
            requireDeactivatable(s);
            Timestamp now = new Timestamp(System.currentTimeMillis());
            applyActiveChange(s, false, actorUserId, now);
            s.setUpdatedBy(actorUserId);
            s.setUpdatedAt(now);
            leadStatusRepository.save(s);
        });
    }

    /**
     * Flip is_active and keep the delete trail honest, for both the DELETE endpoint and an
     * {@code is_active} change sent through the update endpoint.
     *
     * <p>Deactivating stamps deleted_by/deleted_at only on the active → inactive transition, so
     * re-saving an already-deleted row keeps the original remover. Reactivating clears the pair,
     * so a live row never carries a delete trail.</p>
     */
    private void applyActiveChange(LeadStatus status, boolean active, String actorUserId, Timestamp now) {
        boolean wasActive = !Boolean.FALSE.equals(status.getIsActive());
        status.setIsActive(active);
        if (active) {
            status.setDeletedBy(null);
            status.setDeletedAt(null);
        } else if (wasActive || status.getDeletedAt() == null) {
            status.setDeletedBy(actorUserId);
            status.setDeletedAt(now);
        }
    }

    /** Shared by DELETE and update(is_active=false): system rows stay, a stage with live sub-statuses stays. */
    private void requireDeactivatable(LeadStatus s) {
        if (Boolean.TRUE.equals(s.getIsSystem())) {
            throw new VacademyException("Default lead statuses (New / Converted / Lost) cannot be deleted.");
        }
        if (s.getParentId() == null && leadStatusRepository.countByParentIdAndIsActiveTrue(s.getId()) > 0) {
            throw new VacademyException("Delete or move the sub-statuses of " + s.getLabel() + " first.");
        }
    }

    /**
     * A stage a status may be created under or moved under: same institute, active, top-level,
     * and not the status itself.
     */
    private LeadStatus requireValidParent(String instituteId, String parentId, String selfId) {
        LeadStatus parent = leadStatusRepository.findById(parentId)
                .orElseThrow(() -> new VacademyException("Parent status not found: " + parentId));
        if (!Objects.equals(parent.getInstituteId(), instituteId)) {
            throw new VacademyException("Parent status belongs to another institute.");
        }
        if (Boolean.FALSE.equals(parent.getIsActive())) {
            throw new VacademyException("The stage " + parent.getLabel() + " has been deleted.");
        }
        if (parent.getParentId() != null) {
            throw new VacademyException("Sub-statuses cannot have their own sub-statuses.");
        }
        if (selfId != null && selfId.equals(parent.getId())) {
            throw new VacademyException("A status cannot sit under itself.");
        }
        return parent;
    }

    /**
     * Move a status under a stage (or back to top level with {@code newParentId == null}).
     *
     * <p>Only the catalog row changes: leads and history keep pointing at the same status id,
     * so every report regroups past data immediately. The profile mirror of people on it, which
     * holds the stage key, is re-pointed in the same
     * transaction (see {@link LeadStatusRepository#repointProfileMirror}); nothing else runs:
     * no trigger, timeline entry, workflow or enquiry closing.</p>
     *
     * <p>Moving OUT of Converted leaves profiles on CONVERTED: that stamp may come from an
     * enrolment, which a catalog edit must not undo. They move on at the lead's next change.</p>
     */
    private void moveUnder(LeadStatus s, String newParentId) {
        if (Objects.equals(s.getParentId(), newParentId)) return;
        if (Boolean.TRUE.equals(s.getIsSystem())) {
            throw new VacademyException("New, Converted and Lost always stay top-level.");
        }
        LeadStatus parent = null;
        if (newParentId != null) {
            parent = requireValidParent(s.getInstituteId(), newParentId, s.getId());
            if (leadStatusRepository.countByParentIdAndIsActiveTrue(s.getId()) > 0) {
                throw new VacademyException(s.getLabel() + " has its own sub-statuses, so it cannot become one.");
            }
        }
        String oldProfileKey = LeadStatusGroups.profileKeyFor(s);
        s.setParentId(parent != null ? parent.getId() : null);
        s.setGroupKey(parent != null ? parent.getStatusKey() : s.getStatusKey());
        if (parent != null) s.setRequireChild(false);
        String newProfileKey = LeadStatusGroups.profileKeyFor(s);

        if (!Objects.equals(oldProfileKey, newProfileKey) && !LeadStatusGroups.CONVERTED.equals(oldProfileKey)) {
            int n = leadStatusRepository.repointProfileMirror(s.getInstituteId(), s.getId(), oldProfileKey, newProfileKey);
            log.info("[LeadStatus] Moved {} ({}): re-pointed {} profile(s) {} -> {}",
                    s.getStatusKey(), s.getId(), n, oldProfileKey, newProfileKey);
        }
    }

    private void clearOtherDefaults(String instituteId, String keepId) {
        leadStatusRepository.findByInstituteIdOrderByDisplayOrderAsc(instituteId).stream()
                .filter(s -> Boolean.TRUE.equals(s.getIsDefault()) && !s.getId().equals(keepId))
                .forEach(s -> {
                    s.setIsDefault(false);
                    s.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
                    leadStatusRepository.save(s);
                });
    }

    /**
     * Upper-case, and every run of characters that is not a letter or digit becomes one "_".
     * Status filters travel as comma-separated keys, so a key must never contain a comma
     * ("Busy, call later" → BUSY_CALL_LATER). Letters of any script are kept, so a Hindi label
     * still yields a usable key. Existing keys are never re-normalised (status_key is immutable).
     */
    static String normalizeKey(String key, String label) {
        String base = (key != null && !key.isBlank()) ? key : (label != null ? label : "");
        String normalized = base.trim().toUpperCase(java.util.Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", "_")
                .replaceAll("^_+|_+$", "");
        if (normalized.isEmpty()) {
            throw new VacademyException("Give the status a name.");
        }
        return normalized;
    }

    // ── A lead's current status ──────────────────────────────────────────────

    /**
     * Change a lead's status: updates audience_response.lead_status_id, records history, and emits
     * LEAD_STATUS_CHANGED. The single path for both manual and automatic status updates.
     */
    // noRollbackFor: every VacademyException here is a refusal raised BEFORE any write (unknown
    // lead or status, other institute, deleted status, stage that needs a reason). Without it, a
    // caller that catches the refusal inside its own transaction (bulk, dispositions, imports)
    // would still fail at commit, because the refusal marked the shared transaction rollback-only.
    @Transactional(noRollbackFor = VacademyException.class)
    public AudienceResponse changeLeadStatus(String audienceResponseId, String newStatusId,
                                             String actorUserId, String source) {
        AudienceResponse lead = audienceResponseRepository.findById(audienceResponseId)
                .orElseThrow(() -> new VacademyException("Lead not found: " + audienceResponseId));
        LeadStatus target = leadStatusRepository.findById(newStatusId)
                .orElseThrow(() -> new VacademyException("Lead status not found: " + newStatusId));

        String oldStatusId = lead.getLeadStatusId();
        if (Objects.equals(oldStatusId, newStatusId)) {
            return lead; // no-op
        }

        String instituteId = audienceRepository.findById(lead.getAudienceId())
                .map(Audience::getInstituteId).orElse(target.getInstituteId());
        if (!Objects.equals(target.getInstituteId(), instituteId)) {
            if (isManualSource(source)) {
                throw new VacademyException("That status belongs to another institute.");
            }
            log.warn("[LeadStatus] {} set status {} of institute {} on lead {} of institute {}",
                    source, newStatusId, target.getInstituteId(), audienceResponseId, instituteId);
        }
        // Pickers only offer active statuses, so a deleted one here is a stale screen. Automation
        // keeps its old behaviour: a workflow still pointing at a retired status must not start failing.
        if (Boolean.FALSE.equals(target.getIsActive()) && isManualSource(source)) {
            throw new VacademyException("The status " + target.getLabel() + " has been deleted.");
        }
        // A stage that demands a reason refuses a human picking the bare stage. Automation
        // (AI calling, workflows, engagement) may still land there: refusing would silently drop
        // its outcome, and the lead then shows up as "no sub-status" in reports instead.
        if (Boolean.TRUE.equals(target.getRequireChild()) && isManualSource(source)
                && leadStatusRepository.countByParentIdAndIsActiveTrue(target.getId()) > 0) {
            throw new VacademyException("Pick a reason under " + target.getLabel() + ".");
        }

        lead.setLeadStatusId(newStatusId);
        AudienceResponse saved = audienceResponseRepository.save(lead);

        leadStatusHistoryRepository.save(LeadStatusHistory.builder()
                .audienceResponseId(audienceResponseId)
                .instituteId(instituteId)
                .fromStatusId(oldStatusId)
                .toStatusId(newStatusId)
                .changedByUserId(actorUserId)
                .source(source != null ? source : "MANUAL")
                .build());

        logStatusChangeToTimeline(saved, oldStatusId, target, actorUserId, source);
        emitStatusChanged(saved, instituteId, oldStatusId, target, source, actorUserId);

        // Keep the user's profile conversion_status (what the side-view reads) in sync with this
        // per-response change, so the leads list and the side-view never disagree. Best-effort —
        // a mirror failure must never roll back the status change the user just made.
        try {
            String profileUserId = saved.getUserId() != null ? saved.getUserId() : saved.getStudentUserId();
            if (profileUserId != null) {
                // The profile mirrors the STAGE key, which is what reports read there.
                userLeadProfileService.mirrorConversionStatusFromLead(profileUserId, instituteId,
                        LeadStatusGroups.profileKeyFor(target));
            }
        } catch (Exception ex) {
            log.warn("[LeadStatus] Failed to mirror conversion_status for lead {}: {}",
                    saved.getId(), ex.getMessage());
        }

        // A move to Converted converts the person this enquiry is for (its linked student when it
        // has one, else the submitter): that person's other enquiries in the institute are closed
        // after commit, without any trigger (see PersonConversionCloseService).
        if (LeadStatusGroups.isConverted(target)) {
            try {
                String personUserId = PersonConversionCloseService.convertedPerson(saved);
                if (personConversionCloseService != null && personUserId != null) {
                    personConversionCloseService.onPersonConverted(personUserId, instituteId);
                }
            } catch (Exception ex) {
                log.warn("[LeadStatus] Could not schedule closing other enquiries for lead {}: {}",
                        saved.getId(), ex.getMessage());
            }
        }
        return saved;
    }

    /** A human picked this status (leads UI, bulk action, call disposition), as opposed to automation. */
    static boolean isManualSource(String source) {
        return source == null || "MANUAL".equalsIgnoreCase(source)
                || "MANUAL_DISPOSITION".equalsIgnoreCase(source)
                || "BULK_MANUAL".equalsIgnoreCase(source);
    }

    public List<LeadStatusHistory> getHistory(String audienceResponseId) {
        return leadStatusHistoryRepository.findByAudienceResponseIdOrderByChangedAtDesc(audienceResponseId);
    }

    private void logStatusChangeToTimeline(AudienceResponse lead, String oldStatusId,
                                            LeadStatus target, String actorUserId, String source) {
        try {
            String fromStatusKey = null;
            String fromStatusLabel = null;
            String fromStatusGroup = null;
            if (oldStatusId != null) {
                LeadStatus from = leadStatusRepository.findById(oldStatusId).orElse(null);
                if (from != null) {
                    fromStatusKey = from.getStatusKey();
                    fromStatusLabel = from.getLabel();
                    fromStatusGroup = LeadStatusGroups.groupOf(from);
                }
            }

            // On the group, so "Lost › Fees too high" is a LEAD_LOST journey event too. A move
            // inside one stage (Converted to Converted › EMI) is a plain status change: the lead
            // was already converted or lost, and must not be announced as such twice.
            String targetGroup = LeadStatusGroups.groupOf(target);
            LeadJourneyActionType actionType = targetGroup.equals(fromStatusGroup)
                    ? LeadJourneyActionType.STATUS_CHANGED
                    : switch (targetGroup) {
                        case "CONVERTED" -> LeadJourneyActionType.LEAD_CONVERTED;
                        case "LOST"      -> LeadJourneyActionType.LEAD_LOST;
                        default          -> LeadJourneyActionType.STATUS_CHANGED;
                    };
            boolean isSubStatus = target.getParentId() != null;

            String actorType = (source != null && !"MANUAL".equalsIgnoreCase(source)) ? "SYSTEM" : "ADMIN";
            String title = switch (actionType) {
                case LEAD_CONVERTED -> isSubStatus ? "Lead Converted · " + target.getLabel() : "Lead Converted";
                case LEAD_LOST      -> isSubStatus ? "Lead Closed · " + target.getLabel() : "Lead Closed";
                default             -> "Status changed to " + target.getLabel();
            };

            Map<String, Object> metadata = new java.util.LinkedHashMap<>();
            metadata.put("from_status_id", oldStatusId != null ? oldStatusId : "");
            metadata.put("from_status_key", fromStatusKey != null ? fromStatusKey : "");
            metadata.put("from_status_label", fromStatusLabel != null ? fromStatusLabel : "");
            metadata.put("to_status_id", target.getId());
            metadata.put("to_status_key", target.getStatusKey());
            metadata.put("to_status_label", target.getLabel());
            metadata.put("to_status_group", LeadStatusGroups.groupOf(target));
            metadata.put("source", source != null ? source : "MANUAL");

            timelineEventService.logJourneyEvent(
                    "AUDIENCE_RESPONSE", lead.getId(),
                    actionType,
                    actorType, actorUserId, null,
                    title, null,
                    metadata,
                    lead.getStudentUserId());
        } catch (Exception ex) {
            log.warn("[LeadStatus] Failed to log status-change to timeline for lead {}: {}",
                    lead.getId(), ex.getMessage());
        }
    }

    private void emitStatusChanged(AudienceResponse lead, String instituteId, String oldStatusId, LeadStatus target,
                                   String source, String actorUserId) {
        if (instituteId == null || instituteId.isBlank()) return;
        try {
            LeadStatus old = oldStatusId == null ? null : leadStatusRepository.findById(oldStatusId).orElse(null);
            String oldKey = old != null ? old.getStatusKey() : null;
            Map<String, Object> ctx = leadTriggerContextBuilder.forLead(lead, instituteId, null, null, null);
            leadTriggerContextBuilder.put(ctx, "changeType", "LEAD_STATUS");
            leadTriggerContextBuilder.put(ctx, "oldStatus", oldKey);
            leadTriggerContextBuilder.put(ctx, "newStatus", target.getStatusKey());
            // The stage of each side, so one workflow can react to "anything under Lost"
            // (newStatusGroup == LOST) and to stage changes only (oldStatusGroup != newStatusGroup).
            leadTriggerContextBuilder.put(ctx, "oldStatusGroup", LeadStatusGroups.groupOf(old));
            leadTriggerContextBuilder.put(ctx, "newStatusGroup", LeadStatusGroups.groupOf(target));
            leadTriggerContextBuilder.put(ctx, "newStatusLabel", target.getLabel());
            // WHO moved the status — the same token written to lead_status_history.source
            // ("MANUAL" | "MANUAL_DISPOSITION" | "AI_CALLING" | "AI_WORKFLOW" | ...). Without
            // it a workflow on this event cannot tell a human's change from one the workflow
            // itself caused, and a graph that reacts to a status by writing another status
            // re-triggers itself (this event has no idempotency dedup — strategy UUID).
            leadTriggerContextBuilder.put(ctx, "statusChangeSource", source != null ? source : "MANUAL");
            leadTriggerContextBuilder.put(ctx, "statusChangedByUserId", actorUserId);
            workflowTriggerService.handleTriggerEvents(
                    WorkflowTriggerEvent.LEAD_STATUS_CHANGED.name(), lead.getId(), instituteId, ctx);
        } catch (Exception ex) {
            log.warn("[LeadStatus] Failed to emit LEAD_STATUS_CHANGED for lead {}: {}",
                    lead.getId(), ex.getMessage());
        }
    }
}
