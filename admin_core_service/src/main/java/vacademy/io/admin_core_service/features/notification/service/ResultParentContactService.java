package vacademy.io.admin_core_service.features.notification.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;

import java.util.*;

/**
 * Who to tell about a learner's result besides the learner: the father, mother and guardian on the
 * learner's profile, with the mobile and email recorded for each. One learner may have several
 * profile rows; the first non-blank value of each field wins. A number or address that repeats
 * (e.g. the same mobile saved as father and guardian) is kept once.
 */
@Service
@RequiredArgsConstructor
public class ResultParentContactService {

    /** One parent's contact. Either mobile or email may be null, never both. */
    public record Contact(String relation, String name, String mobile, String email) {
    }

    public record LearnerParents(@JsonProperty("user_id") String userId, List<Contact> contacts) {
    }

    private final InstituteStudentRepository students;

    public List<LearnerParents> forLearners(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return List.of();
        }
        List<String> ids = userIds.stream().filter(StringUtils::hasText).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<String, List<Student>> byUser = new LinkedHashMap<>();
        for (Student s : students.findByUserIdIn(ids)) {
            if (s != null && StringUtils.hasText(s.getUserId())) {
                byUser.computeIfAbsent(s.getUserId(), k -> new ArrayList<>()).add(s);
            }
        }
        List<LearnerParents> out = new ArrayList<>();
        byUser.forEach((userId, rows) -> {
            List<Contact> contacts = contactsOf(rows);
            if (!contacts.isEmpty()) {
                out.add(new LearnerParents(userId, contacts));
            }
        });
        return out;
    }

    static List<Contact> contactsOf(List<Student> rows) {
        // Arrays.asList, not List.of: a relation with nothing on record is null.
        List<Contact> candidates = Arrays.asList(
                contact("FATHER", first(rows, Student::getFatherName), first(rows, Student::getParentsMobileNumber),
                        first(rows, Student::getParentsEmail)),
                contact("MOTHER", first(rows, Student::getMotherName), first(rows, Student::getParentToMotherMobileNumber),
                        first(rows, Student::getParentsToMotherEmail)),
                contact("GUARDIAN", first(rows, Student::getGuardianName), first(rows, Student::getGuardianMobile),
                        first(rows, Student::getGuardianEmail)));
        Set<String> seenMobiles = new HashSet<>();
        Set<String> seenEmails = new HashSet<>();
        List<Contact> out = new ArrayList<>();
        for (Contact c : candidates) {
            if (c == null) continue;
            String mobile = c.mobile() != null && seenMobiles.add(lastTenDigits(c.mobile())) ? c.mobile() : null;
            String email = c.email() != null && seenEmails.add(c.email().toLowerCase(Locale.ROOT)) ? c.email() : null;
            if (mobile != null || email != null) {
                out.add(new Contact(c.relation(), c.name(), mobile, email));
            }
        }
        return out;
    }

    private static Contact contact(String relation, String name, String mobile, String email) {
        String m = StringUtils.hasText(mobile) && lastTenDigits(mobile).length() >= 10 ? mobile.trim() : null;
        String e = StringUtils.hasText(email) && email.contains("@") ? email.trim() : null;
        if (m == null && e == null) return null;
        return new Contact(relation, StringUtils.hasText(name) ? name.trim() : null, m, e);
    }

    private static String first(List<Student> rows, java.util.function.Function<Student, String> field) {
        for (Student s : rows) {
            String v = field.apply(s);
            if (StringUtils.hasText(v)) return v;
        }
        return null;
    }

    /** Digits only, last ten: "+91 94140 39430" and "9414039430" are the same number. */
    static String lastTenDigits(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("\\D", "");
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }
}
