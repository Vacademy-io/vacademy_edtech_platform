package vacademy.io.admin_core_service.features.inbox_lead.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.audience.dto.LeadVisibility;
import vacademy.io.admin_core_service.features.audience.service.LeadVisibilityResolver;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.inbox_lead.client.UserMobileClient;
import vacademy.io.admin_core_service.features.inbox_lead.client.UserMobileClient.UserMobile;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadByPhonesRequest;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadDTO;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadFilterDTO;
import vacademy.io.admin_core_service.features.inbox_lead.dto.InboxLeadPhonesDTO;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.AccountNumber;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.LeadRow;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.NoteRow;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.PhoneQuery;
import vacademy.io.admin_core_service.features.inbox_lead.repository.InboxLeadDao.PhoneRow;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Joins WhatsApp chats to leads by phone number.
 *
 * <p>A number is looked for on the enquiry (audience_response.parent_mobile) and on the person's
 * account in auth_service: about half the leads carry it only there. What a caller may see is the
 * leads list's own rule ({@link LeadVisibilityResolver}); of a lead outside it they learn that it
 * exists and who has it, nothing else.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InboxLeadService {

    static final int MAX_PHONES = 100;
    /** Leads one filter looks at, newest first. */
    static final int MAX_FILTER_LEADS = 20_000;
    /** Marked leads taken out of the "not marked" chats. A person gives each mark, so far fewer exist. */
    static final int MAX_MARKED_LEADS = 100_000;

    private final InboxLeadDao dao;
    private final UserMobileClient userMobiles;
    private final LeadVisibilityResolver visibilityResolver;
    private final AuthService authService;

    // ── who is behind each chat ─────────────────────────────────────────────────────────

    public List<InboxLeadDTO> byPhones(InboxLeadByPhonesRequest request, CustomUserDetails user) {
        List<String> phones = request.phones() == null ? List.of() : request.phones();
        if (phones.size() > MAX_PHONES) {
            throw new VacademyException("At most " + MAX_PHONES + " phone numbers at a time");
        }
        Set<String> last10s = phones.stream().map(InboxLeadService::last10).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (last10s.isEmpty()) {
            return phones.stream().map(phone -> none(phone)).toList();
        }

        // A lead whose number is only on the account cannot be told from "not a lead" without
        // auth_service, and "not a lead" invites adding the person twice. So this fails instead.
        List<UserMobile> accounts = userMobiles.byLast10(new ArrayList<>(last10s));
        Map<String, List<LeadRow>> rows = dao.findByNumbers(request.instituteId(), last10s, accounts.stream()
                        .map(a -> new AccountNumber(a.last10(), a.userId())).toList()).stream()
                .collect(Collectors.groupingBy(LeadRow::last10));

        LeadVisibility visibility = visibilityResolver.resolve(user, request.instituteId());
        List<LeadRow> shown = rows.values().stream().flatMap(List::stream)
                .filter(row -> canSee(visibility, row)).toList();
        Map<String, String> names = names(accounts, shown);
        Map<String, Timestamp> followUps = request.detail()
                ? dao.nextFollowUps(shown.stream().map(LeadRow::responseId).distinct().toList()) : Map.of();
        Map<String, NoteRow> notes = request.detail()
                ? dao.lastNotes(request.instituteId(), shown.stream().map(LeadRow::userId)
                .filter(Objects::nonNull).distinct().toList()) : Map.of();

        return phones.stream().map(phone -> {
            List<LeadRow> found = rows.getOrDefault(Objects.toString(last10(phone), ""), List.of());
            if (found.isEmpty()) return none(phone);
            List<InboxLeadDTO.Entry> entries = found.stream().filter(row -> canSee(visibility, row))
                    .map(row -> entry(row, names, followUps, notes)).toList();
            if (entries.isEmpty()) {
                String counsellor = found.stream().map(LeadRow::profileCounsellorName)
                        .filter(name -> name != null && !name.isBlank()).findFirst().orElse(null);
                return new InboxLeadDTO(phone, InboxLeadDTO.State.ASSIGNED_ELSEWHERE, counsellor, null);
            }
            return new InboxLeadDTO(phone, InboxLeadDTO.State.LEAD, null, entries);
        }).toList();
    }

    /** The rule {@link LeadVisibility} describes, for one row. */
    static boolean canSee(LeadVisibility visibility, LeadRow row) {
        if (visibility.allowedAudienceIds() != null
                && !visibility.allowedAudienceIds().contains(row.audienceId())) {
            return false;
        }
        List<String> owners = visibility.ownerIds();
        if (owners == null) return true;
        String linked = row.linkedCounsellorId();
        String profile = row.profileCounsellorId();
        if (linked == null && profile == null) return visibility.includeUnassigned();
        return linked != null && owners.contains(linked) || profile != null && owners.contains(profile);
    }

    /**
     * The person's own name by user id. Those matched by account number came with it; the others
     * (matched by the number on the enquiry) are asked for, and a failure only costs the name.
     */
    private Map<String, String> names(List<UserMobile> accounts, List<LeadRow> shown) {
        Map<String, String> names = new HashMap<>();
        accounts.forEach(a -> names.put(a.userId(), a.fullName()));
        List<String> missing = shown.stream().map(LeadRow::userId)
                .filter(id -> id != null && !names.containsKey(id)).distinct().toList();
        if (!missing.isEmpty()) {
            try {
                userMobiles.byUserIds(missing).forEach(a -> names.put(a.userId(), a.fullName()));
            } catch (Exception e) {
                log.warn("[inbox-leads] names of {} people not loaded: {}", missing.size(), e.getMessage());
            }
        }
        return names;
    }

    private static InboxLeadDTO.Entry entry(LeadRow row, Map<String, String> names,
                                            Map<String, Timestamp> followUps, Map<String, NoteRow> notes) {
        String own = row.userId() == null ? null : names.get(row.userId());
        String name = own != null && !own.isBlank() ? own : row.parentName();
        NoteRow note = row.userId() == null ? null : notes.get(row.userId());
        return new InboxLeadDTO.Entry(row.responseId(), row.userId(), name == null || name.isBlank() ? null : name,
                row.audienceId(), row.listName(), row.leadTier(), row.bestScore(),
                row.statusKey(), row.statusLabel(), row.statusColor(),
                row.profileCounsellorId() != null ? row.profileCounsellorId() : row.linkedCounsellorId(),
                row.profileCounsellorName(), row.optedOut(), instant(row.submittedAt()),
                instant(followUps.get(row.responseId())),
                note == null ? null : note.text(), note == null ? null : note.by(),
                note == null ? null : instant(note.at()));
    }

    private static InboxLeadDTO none(String phone) {
        return new InboxLeadDTO(phone, InboxLeadDTO.State.NONE, null, null);
    }

    // ── which chats a lead filter keeps ─────────────────────────────────────────────────

    public InboxLeadPhonesDTO phones(InboxLeadFilterDTO filter, CustomUserDetails user) {
        LeadVisibility visibility = visibilityResolver.resolve(user, filter.instituteId());

        // "Not marked" alone, for someone who sees every lead, is nearly every chat. It is asked the
        // other way round: every chat except the marked leads'. That also keeps the people who are
        // not leads yet, who are as unsorted as the rest.
        if (onlyNotMarked(filter) && visibility.ownerIds() == null && visibility.allowedAudienceIds() == null) {
            List<PhoneRow> marked = dao.findPhones(new PhoneQuery(filter.instituteId(), null, false, true,
                    null, null, null, false, null, null, null, true, null, MAX_MARKED_LEADS));
            return new InboxLeadPhonesDTO(InboxLeadPhonesDTO.Mode.EXCLUDE, numbers(marked), false);
        }

        String name = filter.name() == null || filter.name().isBlank() ? null : filter.name().trim();
        // No institute here, as in the leads list: a lead holds no role in the institute. The ids
        // only ever narrow this institute's own leads.
        List<String> nameUserIds = name == null ? null : authService.searchUserIdsByQuery(name, null);
        List<PhoneRow> rows = dao.findPhones(new PhoneQuery(filter.instituteId(), upper(filter.tiers()),
                filter.notMarked(), false, filter.audienceIds(), filter.statusKeys(), filter.counsellorIds(),
                filter.unassigned(), name, nameUserIds, visibility.ownerIds(), visibility.includeUnassigned(),
                visibility.allowedAudienceIds(), MAX_FILTER_LEADS + 1));
        boolean truncated = rows.size() > MAX_FILTER_LEADS;
        return new InboxLeadPhonesDTO(InboxLeadPhonesDTO.Mode.INCLUDE,
                numbers(truncated ? rows.subList(0, MAX_FILTER_LEADS) : rows), truncated);
    }

    private static boolean onlyNotMarked(InboxLeadFilterDTO f) {
        return f.notMarked() && empty(f.tiers()) && empty(f.audienceIds()) && empty(f.statusKeys())
                && empty(f.counsellorIds()) && !f.unassigned() && (f.name() == null || f.name().isBlank());
    }

    /** The numbers on the enquiries and on the people's accounts. */
    private Set<String> numbers(List<PhoneRow> rows) {
        Set<String> numbers = new LinkedHashSet<>();
        rows.stream().map(PhoneRow::parentLast10).filter(Objects::nonNull).forEach(numbers::add);
        List<String> userIds = rows.stream().map(PhoneRow::userId).filter(Objects::nonNull).distinct().toList();
        userMobiles.byUserIds(userIds).stream().map(UserMobile::last10)
                .filter(n -> n != null && !n.isBlank()).forEach(numbers::add);
        return numbers;
    }

    private static List<String> upper(List<String> values) {
        return values == null ? null : values.stream().filter(Objects::nonNull)
                .map(v -> v.trim().toUpperCase()).toList();
    }

    private static boolean empty(List<?> values) {
        return values == null || values.isEmpty();
    }

    /** Last 10 digits, null for anything too short to be a phone number. */
    static String last10(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (digits.length() < 7) return null;
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }

    private static Instant instant(Timestamp at) {
        return at == null ? null : at.toInstant();
    }
}
