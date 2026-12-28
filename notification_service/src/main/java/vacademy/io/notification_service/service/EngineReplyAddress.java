package vacademy.io.notification_service.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * D1: the Reply-To of the engagement engine's emails. A reply to an engine email went to the sender's
 * own mailbox, and only mail that SES inbound receives reaches us, so on most institute domains (Google
 * Workspace, Zoho, Outlook) the engine never saw the reply. With a reply domain set, every engine email
 * carries {@code Reply-To: replies+<institute id>@<domain>}; the visible From stays the institute's
 * own address. The institute id in the address maps the reply to its institute with no mapping row.
 *
 * <p>Off until {@code engagement.reply-to.domain} is set: that domain's MX must point to SES inbound,
 * and the SES receipt rule must store its mail in the inbound bucket like the other inbound domains.
 */
@Component
public class EngineReplyAddress {

    private static final Pattern INSTITUTE_ID = Pattern.compile("[A-Za-z0-9-]{1,50}");

    private final String domain;
    private final String localPart;

    public EngineReplyAddress(@Value("${engagement.reply-to.domain:}") String domain,
                              @Value("${engagement.reply-to.local-part:replies}") String localPart) {
        this.domain = domain == null ? "" : domain.trim().toLowerCase(Locale.ROOT);
        this.localPart = localPart == null || localPart.isBlank() ? "replies" : localPart.trim().toLowerCase(Locale.ROOT);
    }

    public boolean enabled() {
        return !domain.isEmpty();
    }

    /** The Reply-To for this institute's engine emails, or null when off or the id can't be used. */
    public String forInstitute(String instituteId) {
        if (!enabled() || instituteId == null || !INSTITUTE_ID.matcher(instituteId).matches()) return null;
        return localPart + "+" + instituteId.toLowerCase(Locale.ROOT) + "@" + domain;
    }

    /** The institute a reply was addressed to through its Reply-To, from the To/CC addresses; null when none. */
    public String instituteOf(Collection<String> addresses) {
        if (!enabled() || addresses == null) return null;
        Pattern p = Pattern.compile("^" + Pattern.quote(localPart) + "\\+([a-z0-9-]{1,50})@" + Pattern.quote(domain) + "$");
        for (String a : addresses) {
            if (a == null) continue;
            Matcher m = p.matcher(bare(a));
            if (m.matches()) return m.group(1);
        }
        return null;
    }

    /** True when this is one of our reply addresses (not an institute's own mailbox). */
    public boolean isReplyAddress(String address) {
        return address != null && instituteOf(java.util.List.of(address)) != null;
    }

    private static String bare(String address) {
        String s = address.trim();
        int lt = s.lastIndexOf('<');
        int gt = s.lastIndexOf('>');
        if (lt >= 0 && gt > lt) s = s.substring(lt + 1, gt);
        return s.trim().toLowerCase(Locale.ROOT);
    }
}
