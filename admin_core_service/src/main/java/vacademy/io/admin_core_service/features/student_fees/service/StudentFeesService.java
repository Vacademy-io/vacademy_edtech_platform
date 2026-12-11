package vacademy.io.admin_core_service.features.student_fees.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Ageing;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Batch;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Filter;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Group;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Learner;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.LearnerPage;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Money;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Named;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.StatusCount;
import vacademy.io.admin_core_service.features.student_fees.dto.StudentFeesDTO.Summary;
import vacademy.io.admin_core_service.features.student_fees.repository.StudentFeesQuery;
import vacademy.io.common.auth.dto.UserDTO;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** The Student Fees page: a page of learners, the totals above it, and the same by batch or centre. */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentFeesService {

    static final int MAX_PAGE_SIZE = 500;

    private final StudentFeesQuery query;
    private final AuthService authService;

    /** The horizon of the Upcoming card on Manage Payments, so "due soon" means the same there. */
    @Value("${payments.due.upcoming-days:30}")
    private int dueSoonDays;

    @Transactional(readOnly = true)
    public List<Named> centres(String instituteId, Set<String> only) {
        List<Named> out = new ArrayList<>();
        for (Object[] row : query.centres(instituteId)) {
            if (only == null || only.contains(text(row[0]))) {
                out.add(new Named(text(row[0]), text(row[1])));
            }
        }
        out.sort(Comparator.comparing(c -> c.name() == null ? "" : c.name().toLowerCase()));
        return out;
    }

    @Transactional(readOnly = true)
    public Summary summary(Filter filter) {
        Map<String, Long> counts = new TreeMap<>();
        Map<String, double[]> byCurrency = new LinkedHashMap<>();
        long learners = 0;
        for (Object[] row : query.summary(filter, dueSoonDays)) {
            long count = whole(row[2]);
            learners += count;
            counts.merge(text(row[0]), count, Long::sum);
            double[] figures = byCurrency.computeIfAbsent(text(row[1]), c -> new double[8]);
            for (int i = 0; i < 8; i++) {
                figures[i] += number(row[3 + i]);
            }
        }
        List<Money> money = new ArrayList<>();
        byCurrency.forEach((currency, f) -> money.add(new Money(currency, f[0] + f[1], f[0], f[1], f[2], f[3],
                new Ageing(f[4], f[5], f[6], f[7]))));
        // A learner on no priced plan has no currency; a row of zeros for them says nothing.
        money.removeIf(m -> m.currency() == null && m.total() == 0 && m.dueSoon() == 0);
        money.sort(Comparator.comparingDouble(Money::total).reversed());
        return new Summary(learners, dueSoonDays,
                counts.entrySet().stream().map(e -> new StatusCount(e.getKey(), e.getValue())).toList(), money);
    }

    @Transactional(readOnly = true)
    public List<Group> groups(Filter filter, boolean byCentre) {
        List<Object[]> rows = byCentre ? query.byCentre(filter, dueSoonDays) : query.byBatch(filter, dueSoonDays);
        // Learners on no priced plan come back without a currency: count them with the group's money.
        Map<String, String> currencyOf = new HashMap<>();
        for (Object[] row : rows) {
            if (row[1] != null) {
                currencyOf.putIfAbsent(text(row[0]), text(row[1]));
            }
        }
        Map<List<String>, double[]> figures = new LinkedHashMap<>();
        for (Object[] row : rows) {
            String key = text(row[0]);
            List<String> groupKey = new ArrayList<>();
            groupKey.add(key);
            groupKey.add(row[1] != null ? text(row[1]) : currencyOf.get(key));
            double[] sum = figures.computeIfAbsent(groupKey, k -> new double[6]);
            for (int i = 0; i < 6; i++) {
                sum[i] += number(row[2 + i]);
            }
        }
        Map<String, String> names = byCentre
                ? centreNames(filter.instituteId())
                : batchNames(figures.keySet().stream().map(k -> k.get(0)).filter(Objects::nonNull).toList());
        List<Group> out = new ArrayList<>();
        figures.forEach((key, f) -> out.add(new Group(key.get(0), key.get(0) == null ? null : names.get(key.get(0)),
                key.get(1), (long) f[0], (long) f[1], f[2] + f[3], f[2], f[3], f[4], f[5])));
        out.sort(Comparator.comparingDouble(Group::overdue).thenComparingDouble(Group::pending)
                .thenComparingDouble(Group::total).thenComparingLong(Group::learners).reversed());
        return out;
    }

    @Transactional(readOnly = true)
    public LearnerPage learners(Filter filter, int pageNo, int pageSize) {
        int size = Math.min(Math.max(1, pageSize), MAX_PAGE_SIZE);
        int page = Math.max(0, pageNo);
        List<Object[]> rows = query.learners(filter, phoneDigits(filter.search()), dueSoonDays, page, size);
        long total = rows.isEmpty() ? 0 : whole(rows.get(0)[14]);
        List<String> userIds = rows.stream().map(r -> text(r[0])).filter(Objects::nonNull).toList();
        Details details = userIds.isEmpty() ? new Details() : details(userIds, filter.instituteId());
        List<Learner> content = rows.stream().map(row -> learner(row, details)).toList();
        return new LearnerPage(content, total, (int) ((total + size - 1) / size), page, size);
    }

    private static Learner learner(Object[] row, Details details) {
        String userId = text(row[0]);
        Contact contact = details.contacts.getOrDefault(userId, Contact.UNKNOWN);
        double paid = number(row[2]);
        double pending = number(row[3]);
        LocalDate since = date(row[7]);
        return new Learner(userId, contact.name(), contact.email(), contact.mobile(), contact.parentMobile(),
                details.enrollmentNumbers.get(userId), details.batches.getOrDefault(userId, List.of()),
                details.centres.getOrDefault(userId, List.of()), text(row[11]), text(row[12]), whole(row[10]),
                text(row[1]), paid + pending, paid, pending, number(row[4]), number(row[5]), since,
                since == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(since, LocalDate.now())), date(row[8]),
                row[9] == null ? null : number(row[9]), whole(row[6]), details.lastPayments.get(userId), text(row[13]));
    }

    private record Contact(String name, String email, String mobile, String parentMobile) {
        static final Contact UNKNOWN = new Contact(null, null, null, null);
    }

    private static final class Details {
        final Map<String, Contact> contacts = new HashMap<>();
        final Map<String, String> enrollmentNumbers = new HashMap<>();
        final Map<String, List<Batch>> batches = new HashMap<>();
        final Map<String, List<Named>> centres = new HashMap<>();
        final Map<String, LocalDate> lastPayments = new HashMap<>();
    }

    private Details details(List<String> userIds, String instituteId) {
        Details out = new Details();
        for (Object[] row : query.contacts(userIds)) {
            out.contacts.put(text(row[0]), new Contact(text(row[1]), text(row[2]), text(row[3]), text(row[4])));
        }
        fillFromAccounts(userIds, out);

        Map<String, Set<String>> batchIds = new HashMap<>();
        Map<String, Set<String>> centreIds = new HashMap<>();
        for (Object[] row : query.seats(userIds, instituteId)) {
            String userId = text(row[0]);
            batchIds.computeIfAbsent(userId, k -> new LinkedHashSet<>()).add(text(row[1]));
            if (StringUtils.hasText(text(row[2]))) {
                out.enrollmentNumbers.putIfAbsent(userId, text(row[2]));
            }
            addCentre(centreIds, userId, text(row[3]));
        }
        Map<String, String> centreNames = centreNames(instituteId);
        if (!centreNames.isEmpty()) {
            query.planCentres(userIds, instituteId).forEach(r -> addCentre(centreIds, text(r[0]), text(r[1])));
        }
        Map<String, String> names = batchNames(batchIds.values().stream().flatMap(Collection::stream).distinct().toList());
        batchIds.forEach((userId, ids) -> out.batches.put(userId,
                ids.stream().map(id -> new Batch(id, names.get(id))).toList()));
        centreIds.forEach((userId, ids) -> out.centres.put(userId,
                ids.stream().filter(centreNames::containsKey).map(id -> new Named(id, centreNames.get(id))).toList()));
        for (Object[] row : query.lastPayments(userIds, instituteId)) {
            out.lastPayments.put(text(row[0]), date(row[1]));
        }
        return out;
    }

    private static void addCentre(Map<String, Set<String>> centreIds, String userId, String centreId) {
        if (StringUtils.hasText(centreId)) {
            centreIds.computeIfAbsent(userId, k -> new LinkedHashSet<>()).add(centreId);
        }
    }

    /** A learner with no student row (or a nameless one) still has an account; a failed lookup leaves them unnamed. */
    private void fillFromAccounts(List<String> userIds, Details out) {
        List<String> nameless = userIds.stream()
                .filter(id -> !StringUtils.hasText(out.contacts.getOrDefault(id, Contact.UNKNOWN).name())).toList();
        if (nameless.isEmpty()) {
            return;
        }
        try {
            for (UserDTO user : authService.getUsersFromAuthServiceByUserIds(nameless)) {
                if (user == null || user.getId() == null) {
                    continue;
                }
                Contact known = out.contacts.getOrDefault(user.getId(), Contact.UNKNOWN);
                out.contacts.put(user.getId(), new Contact(user.getFullName(),
                        known.email() != null ? known.email() : user.getEmail(),
                        known.mobile() != null ? known.mobile() : user.getMobileNumber(), known.parentMobile()));
            }
        } catch (Exception e) {
            log.warn("student_fees.account_lookup_failed learners={}: {}", nameless.size(), e.getMessage());
        }
    }

    private Map<String, String> centreNames(String instituteId) {
        Map<String, String> out = new HashMap<>();
        query.centres(instituteId).forEach(row -> out.put(text(row[0]), text(row[1])));
        return out;
    }

    private Map<String, String> batchNames(List<String> ids) {
        Map<String, String> out = new HashMap<>();
        if (!ids.isEmpty()) {
            query.batchNames(ids).forEach(r -> out.put(text(r[0]),
                    batchName(text(r[1]), text(r[2]), text(r[3]), text(r[4]))));
        }
        return out;
    }

    /** "Course - Level - Session (batch)", leaving out the placeholder level and session. */
    static String batchName(String course, String level, String session, String batch) {
        List<String> parts = new ArrayList<>();
        for (String part : new String[] { course, level, session }) {
            if (StringUtils.hasText(part) && !"DEFAULT".equalsIgnoreCase(part.trim())) {
                parts.add(part.trim());
            }
        }
        String name = String.join(" - ", parts);
        return StringUtils.hasText(batch) && !"DEFAULT".equalsIgnoreCase(batch.trim())
                ? (name.isEmpty() ? batch.trim() : name + " (" + batch.trim() + ")") : name;
    }

    /** As the payment lists: only a search that looks like a phone number is matched against numbers. */
    static String phoneDigits(String search) {
        if (search == null || !search.trim().matches("[+0-9()\\s-]+")) {
            return "";
        }
        String digits = search.replaceAll("[^0-9]", "");
        if (digits.length() < 5) {
            return "";
        }
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static double number(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0;
    }

    private static long whole(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }

    private static LocalDate date(Object value) {
        if (value instanceof LocalDate d) {
            return d;
        }
        return value instanceof java.sql.Date d ? d.toLocalDate() : null;
    }
}
