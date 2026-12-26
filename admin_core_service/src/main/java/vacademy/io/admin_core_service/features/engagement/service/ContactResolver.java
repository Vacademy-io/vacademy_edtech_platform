package vacademy.io.admin_core_service.features.engagement.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.audience.service.PlaceholderEmailService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementMember;
import vacademy.io.admin_core_service.features.engagement.spi.Subject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Batch-resolves member identities into Subjects (name/phone/email) once per cohort.
 * Learners resolve from the student table; leads from audience_response.parent_* fields
 * (the same contact source the campaign-send path uses). A lead that also has a user_id
 * (converted) prefers the student row and falls back to lead contact fields.
 *
 * <p>Synthesized "name+phone@vacademy.com" addresses (leads that came in without an email) are
 * treated as no email: the brain must not pick a channel nobody can receive, and a send to one
 * is dropped by notification-service anyway.
 */
@Service
@RequiredArgsConstructor
public class ContactResolver {

    private static final java.util.regex.Pattern TEMPLATE_DOMAIN = java.util.regex.Pattern.compile(
            "^(?:(?:my|your)-?(?:site|domain|website|company|business|email|mail)|example|sample|test|sitename|website|"
            + "company)\\.[a-z.]{2,10}$|^example\\.|(?:^|\\.)(?:godaddy|secureserver|wix|wixpress|squarespace|weebly|webflow|jimdo|"
            + "strikingly|site123|zyro|hostinger)\\.(?:com|net|io)$");
    private static final java.util.Set<String> TEMPLATE_LOCALS = java.util.Set.of("filler", "test", "testing", "tester",
            "sample", "dummy", "youremail", "yourmail", "yourname", "your", "email", "username", "name", "someone",
            "johndoe", "janedoe", "user");

    private final EngagementReadDao dao;
    private final PlaceholderEmailService placeholderEmailService;

    public List<Subject> resolve(List<EngagementMember> members) {
        List<String> userIds = members.stream()
                .map(EngagementMember::getUserId).filter(Objects::nonNull).distinct().toList();
        List<String> leadIds = members.stream()
                .map(EngagementMember::getAudienceResponseId).filter(Objects::nonNull).distinct().toList();

        Map<String, String[]> students = dao.studentContactsByUserIds(userIds);
        Map<String, String[]> leads = dao.leadContactsByResponseIds(leadIds);

        List<Subject> subjects = new ArrayList<>(members.size());
        for (EngagementMember m : members) {
            String[] s = m.getUserId() != null ? students.get(m.getUserId()) : null;
            String[] l = m.getAudienceResponseId() != null ? leads.get(m.getAudienceResponseId()) : null;
            subjects.add(Subject.builder()
                    .memberId(m.getId())
                    .userId(m.getUserId())
                    .audienceResponseId(m.getAudienceResponseId())
                    .name(first(s, 0, l, 0))
                    .phone(firstNonNull(usablePhone(s != null ? s[1] : null), usablePhone(l != null ? l[1] : null)))
                    .email(first(realEmail(s), 2, realEmail(l), 2))
                    .build());
        }
        return subjects;
    }

    private static String firstNonNull(String a, String b) {
        return a != null && !a.isBlank() ? a : b != null && !b.isBlank() ? b : null;
    }

    /**
     * P10: a number with fewer than 10 digits ("12345", a landline extension) reaches nobody on
     * WhatsApp or by an AI call, so the engine treats it as no phone (and tries the other record).
     */
    static String usablePhone(String phone) {
        if (phone == null) return null;
        return phone.replaceAll("[^0-9]", "").length() >= 10 ? phone : null;
    }

    /** The contact row with a placeholder email blanked, so first() falls through to the other source. */
    private String[] realEmail(String[] row) {
        if (row == null || row[2] == null) return row;
        if (!placeholderEmailService.isPlaceholder(row[2]) && !isTemplateAddress(row[2])) return row;
        return new String[]{row[0], row[1], null};
    }

    /**
     * What a website template or site builder prints until someone replaces it (contact@mysite.com,
     * filler@godaddy.com). The Lead Agent stops collecting these (ai_service research/contacts.py,
     * same rules); this also covers leads delivered before that, and any other source.
     */
    static boolean isTemplateAddress(String email) {
        String e = email.trim().toLowerCase(java.util.Locale.ROOT);
        int at = e.lastIndexOf('@');
        if (at <= 0) return false;
        return TEMPLATE_LOCALS.contains(e.substring(0, at)) || TEMPLATE_DOMAIN.matcher(e.substring(at + 1)).find();
    }

    private static String first(String[] a, int ai, String[] b, int bi) {
        if (a != null && a[ai] != null && !a[ai].isBlank()) return a[ai];
        if (b != null && b[bi] != null && !b[bi].isBlank()) return b[bi];
        return null;
    }
}
