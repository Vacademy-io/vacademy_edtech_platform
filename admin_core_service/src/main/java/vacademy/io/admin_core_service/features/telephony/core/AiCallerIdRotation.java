package vacademy.io.admin_core_service.features.telephony.core;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * S9: AI calls from a pool of caller-ID numbers instead of one. With one number, a "spam likely" label
 * on it cut pickup on every call and there was nothing to switch to.
 *
 * <ul>
 *   <li>Each lead always sees the same number of the pool (picked from their phone), so a lead who
 *       saves or recognises it is called from it again, and calls spread evenly over the pool.</li>
 *   <li>A number answered far less than the others is rested: at least {@link #MIN_CALLS} calls in the
 *       last {@link #WINDOW} and an answer rate under half of the best number's. Its leads move to the
 *       next number until it recovers. When every number would be rested, none is.</li>
 * </ul>
 * Answer rates come from telephony_call_log (status COMPLETED = answered), per number, cached a while.
 */
@Service
@Slf4j
public class AiCallerIdRotation {

    static final Duration WINDOW = Duration.ofDays(7);
    static final int MIN_CALLS = 30;
    private static final List<String> AI_PROVIDERS = List.of("AAVTAAR", "VACADEMY_AI", "MOCK");

    @PersistenceContext
    private EntityManager em;

    private final Cache<String, Map<String, NumberStats>> statsCache = Caffeine.newBuilder()
            .maximumSize(2000)
            .expireAfterWrite(Duration.ofMinutes(30))
            .build();

    /** Calls placed from one number in the window, and how many were answered. */
    public record NumberStats(String callerId, long calls, long answered) {
        public double answerRate() {
            return calls == 0 ? 0 : (double) answered / calls;
        }
    }

    /** The number to call this lead from; the only number when the pool has one. */
    public String pick(String instituteId, List<String> pool, String leadPhone) {
        List<String> numbers = distinct(pool);
        if (numbers.isEmpty()) return null;
        if (numbers.size() == 1) return numbers.get(0);
        List<String> usable = usable(numbers, stats(instituteId, numbers));
        return choose(usable, leadPhone);
    }

    /** The pool minus the rested numbers; the whole pool when all would be rested. */
    static List<String> usable(List<String> pool, Map<String, NumberStats> stats) {
        double best = 0;
        for (String n : pool) {
            NumberStats s = stats.get(n);
            if (s != null && s.calls() >= MIN_CALLS) best = Math.max(best, s.answerRate());
        }
        List<String> out = new ArrayList<>();
        for (String n : pool) {
            NumberStats s = stats.get(n);
            boolean rested = s != null && s.calls() >= MIN_CALLS && best > 0 && s.answerRate() < best / 2;
            if (!rested) out.add(n);
        }
        return out.isEmpty() ? pool : out;
    }

    /** The same number for the same lead: from their phone's last ten digits. */
    static String choose(List<String> usable, String leadPhone) {
        List<String> sorted = new ArrayList<>(usable);
        sorted.sort(Comparator.naturalOrder());
        String digits = leadPhone == null ? "" : leadPhone.replaceAll("[^0-9]", "");
        if (digits.length() > 10) digits = digits.substring(digits.length() - 10);
        return sorted.get(Math.floorMod(digits.hashCode(), sorted.size()));
    }

    /** Answer rates of the pool's numbers over the last week (cached). */
    public Map<String, NumberStats> stats(String instituteId, List<String> pool) {
        List<String> numbers = distinct(pool);
        if (instituteId == null || numbers.isEmpty()) return Map.of();
        String key = instituteId + "|" + String.join(",", numbers);
        Map<String, NumberStats> cached = statsCache.getIfPresent(key);
        if (cached != null) return cached;
        Map<String, NumberStats> out = new HashMap<>();
        try {
            List<?> rows = em.createNativeQuery("""
                    SELECT l.caller_id, count(*),
                           count(*) FILTER (WHERE UPPER(COALESCE(l.status, '')) = 'COMPLETED')
                    FROM telephony_call_log l
                    WHERE l.institute_id = :instituteId
                      AND l.caller_id IN (:numbers)
                      AND l.provider_type IN (:aiProviders)
                      AND UPPER(COALESCE(l.direction, '')) <> 'INBOUND'
                      AND l.created_at >= :since
                    GROUP BY l.caller_id
                    """)
                    .setParameter("instituteId", instituteId)
                    .setParameter("numbers", numbers)
                    .setParameter("aiProviders", AI_PROVIDERS)
                    .setParameter("since", Instant.now().minus(WINDOW))
                    .getResultList();
            for (Object row : rows) {
                Object[] r = (Object[]) row;
                String n = (String) r[0];
                out.put(n, new NumberStats(n, ((Number) r[1]).longValue(), ((Number) r[2]).longValue()));
            }
        } catch (Exception e) {
            // No statistics: every number stays in use, the rotation goes on.
            log.warn("ai-call: caller-ID statistics failed for institute {}: {}", instituteId, e.getMessage());
            return Map.of();
        }
        for (String n : numbers) out.putIfAbsent(n, new NumberStats(n, 0, 0));
        statsCache.put(key, out);
        return out;
    }

    /** For the AI line card: each number's calls, answers, answer rate, and whether it is rested now. */
    public List<Map<String, Object>> report(String instituteId, List<String> pool) {
        List<String> numbers = distinct(pool);
        Map<String, NumberStats> stats = stats(instituteId, numbers);
        List<String> usable = usable(numbers, stats);
        List<Map<String, Object>> out = new ArrayList<>();
        for (String n : numbers) {
            NumberStats s = stats.getOrDefault(n, new NumberStats(n, 0, 0));
            Map<String, Object> m = new HashMap<>();
            m.put("callerId", n);
            m.put("calls", s.calls());
            m.put("answered", s.answered());
            m.put("answerRate", Math.round(s.answerRate() * 1000) / 10.0);
            m.put("rested", numbers.size() > 1 && !usable.contains(n));
            out.add(m);
        }
        return out;
    }

    private static List<String> distinct(List<String> pool) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (pool != null) {
            for (String n : pool) if (n != null && !n.isBlank()) out.add(n.trim());
        }
        return new ArrayList<>(out);
    }
}
