package vacademy.io.community_service.feature.session.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Game Show scoring. Pure functions over each player's latest answer per asked question:
 * <ul>
 * <li>speed = 1 - 0.5 * clamp((t - 500) / (T*1000 - 500), 0, 1), or 1 in accuracy mode;</li>
 * <li>base = round(1000 * credit * speed); credit is 1/0, or partial for multi-select;</li>
 * <li>streak = consecutive fully correct scored answers (unscored questions pause it, anything
 * else resets it); bonus only on a fully correct answer: SMALL 50 * min(s-1, 3), SPICY 100 *
 * min(s-1, 3), OFF 0;</li>
 * <li>rank: total desc, then summed time of fully correct answers asc, equal = shared rank.</li>
 * </ul>
 * Points are never negative.
 */
public final class GameShowScoring {

    public static final int QUESTION_POINTS = 1000;
    public static final long SPEED_GRACE_MS = 500;

    public static final String CORRECT = "CORRECT";
    public static final String PARTIAL = "PARTIAL";
    public static final String WRONG = "WRONG";
    public static final String NO_ANSWER = "NO_ANSWER";
    public static final String UNSCORED = "UNSCORED";
    /** Learner result when the host hides right / wrong on phones: the answer was saved. */
    public static final String ANSWERED = "ANSWERED";

    private static final double FULL = 1.0 - 1e-9;

    private GameShowScoring() {
    }

    /**
     * 1.0 for an answer within the first 0.5 s, falling linearly to 0.5 at the time limit. 1.0 in
     * accuracy mode, and when the question has no time limit (nothing to measure speed against).
     */
    public static double speedFactor(long timeMs, Integer questionSeconds, boolean speedScoring) {
        if (!speedScoring || questionSeconds == null || questionSeconds <= 0) {
            return 1.0;
        }
        double window = questionSeconds * 1000.0 - SPEED_GRACE_MS;
        if (window <= 0) {
            return 1.0;
        }
        double x = (timeMs - SPEED_GRACE_MS) / window;
        x = Math.max(0.0, Math.min(1.0, x));
        return 1.0 - 0.5 * x;
    }

    public static int basePoints(double credit, long timeMs, Integer questionSeconds, boolean speedScoring) {
        double c = Math.max(0.0, Math.min(1.0, credit));
        if (c <= 0) {
            return 0;
        }
        return (int) Math.round(QUESTION_POINTS * c * speedFactor(timeMs, questionSeconds, speedScoring));
    }

    /** Bonus for a fully correct answer that makes the streak {@code streak} long. */
    public static int streakBonus(String streakMode, int streak) {
        if (streak < 2) {
            return 0;
        }
        int steps = Math.min(streak - 1, 3);
        if (GameShowSettings.STREAK_SPICY.equals(streakMode)) {
            return 100 * steps;
        }
        if (GameShowSettings.STREAK_OFF.equals(streakMode)) {
            return 0;
        }
        return 50 * steps;
    }

    /** max(0, (right picked - wrong picked) / total right); 0 when the key has no right option. */
    public static double multiSelectCredit(Set<String> correct, Collection<String> selected) {
        if (correct == null || correct.isEmpty() || selected == null) {
            return 0.0;
        }
        int right = 0;
        int wrong = 0;
        for (String id : new LinkedHashSet<>(selected)) {
            if (correct.contains(id)) {
                right++;
            } else {
                wrong++;
            }
        }
        return Math.max(0.0, (right - wrong) / (double) correct.size());
    }

    /** A player's latest gradable answer to a scored question. */
    public record Answer(double credit, long timeMs) {
    }

    /** An asked question, in asked order. Scored questions carry the answers of those who answered. */
    public record Question(String slideId, boolean scored, Map<String, Answer> answers) {
    }

    /** One player's result on one question. timeMs is null when they did not answer. */
    public record Outcome(String result, int basePoints, int streakBonus, int points, int streak, Long timeMs) {
        public boolean fullyCorrect() {
            return CORRECT.equals(result);
        }
    }

    /** A player's running totals over the asked questions. */
    public static final class Player {
        private final String username;
        private long total;
        private long correctTimeMs;
        private int correct;
        private int partial;
        private int wrong;
        private int unanswered;
        private int scored;
        private int streak;
        private int bestStreak;
        private int rank;

        Player(String username) {
            this.username = username;
        }

        public String getUsername() {
            return username;
        }

        public long getTotal() {
            return total;
        }

        public long getCorrectTimeMs() {
            return correctTimeMs;
        }

        public int getCorrect() {
            return correct;
        }

        public int getPartial() {
            return partial;
        }

        public int getWrong() {
            return wrong;
        }

        public int getUnanswered() {
            return unanswered;
        }

        public int getScored() {
            return scored;
        }

        public int getStreak() {
            return streak;
        }

        public int getBestStreak() {
            return bestStreak;
        }

        public int getRank() {
            return rank;
        }

        /** Fully correct answers as a whole percentage of scored questions. */
        public int getAccuracy() {
            return scored == 0 ? 0 : (int) Math.round(100.0 * correct / scored);
        }
    }

    /** The ranked players and every outcome. */
    public static final class Board {
        private final List<Player> ranked;
        private final Map<String, Player> players;
        private final Map<String, Map<String, Outcome>> outcomes;
        private final Set<String> scoredSlideIds;

        Board(List<Player> ranked, Map<String, Player> players, Map<String, Map<String, Outcome>> outcomes,
                Set<String> scoredSlideIds) {
            this.ranked = ranked;
            this.players = players;
            this.outcomes = outcomes;
            this.scoredSlideIds = scoredSlideIds;
        }

        public List<Player> ranked() {
            return ranked;
        }

        public Player player(String username) {
            return players.get(username);
        }

        public Outcome outcome(String slideId, String username) {
            Map<String, Outcome> bySlide = outcomes.get(slideId);
            return bySlide == null ? null : bySlide.get(username);
        }

        public boolean isScored(String slideId) {
            return scoredSlideIds.contains(slideId);
        }

        public int scoredQuestionCount() {
            return scoredSlideIds.size();
        }

        /**
         * Ranks as they were over only these questions (points as earned in the full game, so
         * streak bonuses do not change). Players not ranked are absent.
         */
        public Map<String, Integer> ranksOver(Collection<String> slideIds) {
            Map<String, long[]> sums = new LinkedHashMap<>(); // username -> {total, correct time}
            for (Player p : ranked) {
                sums.put(p.username, new long[2]);
            }
            for (String slideId : new LinkedHashSet<>(slideIds)) {
                Map<String, Outcome> bySlide = outcomes.get(slideId);
                if (bySlide == null) {
                    continue;
                }
                for (Map.Entry<String, Outcome> e : bySlide.entrySet()) {
                    long[] sum = sums.get(e.getKey());
                    if (sum == null) {
                        continue;
                    }
                    sum[0] += e.getValue().points();
                    if (e.getValue().fullyCorrect() && e.getValue().timeMs() != null) {
                        sum[1] += e.getValue().timeMs();
                    }
                }
            }
            List<String> names = new ArrayList<>(sums.keySet());
            names.sort(Comparator.<String>comparingLong(n -> -sums.get(n)[0])
                    .thenComparingLong(n -> sums.get(n)[1])
                    .thenComparing(String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(Comparator.naturalOrder()));
            Map<String, Integer> ranks = new HashMap<>();
            for (int i = 0; i < names.size(); i++) {
                long[] here = sums.get(names.get(i));
                if (i > 0) {
                    long[] above = sums.get(names.get(i - 1));
                    if (here[0] == above[0] && here[1] == above[1]) {
                        ranks.put(names.get(i), ranks.get(names.get(i - 1)));
                        continue;
                    }
                }
                ranks.put(names.get(i), i + 1);
            }
            return ranks;
        }
    }

    /**
     * Scores the asked questions in order for these players (anyone who answered is added).
     *
     * @param questionSeconds the session's time limit T; null or 0 = no limit (speed factor 1)
     */
    public static Board compute(List<Question> asked, Collection<String> playerNames, Integer questionSeconds,
            boolean speedScoring, String streakMode) {
        Map<String, Player> players = new LinkedHashMap<>();
        if (playerNames != null) {
            for (String name : playerNames) {
                if (name != null) {
                    players.putIfAbsent(name, new Player(name));
                }
            }
        }
        for (Question q : asked) {
            if (q.answers() != null) {
                for (String name : q.answers().keySet()) {
                    players.putIfAbsent(name, new Player(name));
                }
            }
        }

        Map<String, Map<String, Outcome>> outcomes = new HashMap<>();
        Set<String> scoredSlideIds = new HashSet<>();
        for (Question q : asked) {
            Map<String, Outcome> bySlide = new HashMap<>();
            if (q.scored()) {
                scoredSlideIds.add(q.slideId());
            }
            for (Player p : players.values()) {
                if (!q.scored()) {
                    bySlide.put(p.username, new Outcome(UNSCORED, 0, 0, 0, p.streak, null));
                    continue;
                }
                p.scored++;
                Answer answer = q.answers() != null ? q.answers().get(p.username) : null;
                if (answer == null) {
                    p.unanswered++;
                    p.streak = 0;
                    bySlide.put(p.username, new Outcome(NO_ANSWER, 0, 0, 0, 0, null));
                    continue;
                }
                double credit = Math.max(0.0, Math.min(1.0, answer.credit()));
                long time = Math.max(0L, answer.timeMs());
                int base = basePoints(credit, time, questionSeconds, speedScoring);
                String result;
                int bonus = 0;
                if (credit >= FULL) {
                    p.streak++;
                    p.bestStreak = Math.max(p.bestStreak, p.streak);
                    bonus = streakBonus(streakMode, p.streak);
                    p.correct++;
                    p.correctTimeMs += time;
                    result = CORRECT;
                } else {
                    p.streak = 0;
                    if (credit > 0) {
                        p.partial++;
                        result = PARTIAL;
                    } else {
                        p.wrong++;
                        result = WRONG;
                    }
                }
                int points = base + bonus;
                p.total += points;
                bySlide.put(p.username, new Outcome(result, base, bonus, points, p.streak, time));
            }
            outcomes.put(q.slideId(), bySlide);
        }

        List<Player> ranked = new ArrayList<>(players.values());
        ranked.sort(Comparator.comparingLong((Player p) -> -p.total)
                .thenComparingLong(p -> p.correctTimeMs)
                .thenComparing(p -> p.username, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(p -> p.username));
        for (int i = 0; i < ranked.size(); i++) {
            Player p = ranked.get(i);
            Player above = i > 0 ? ranked.get(i - 1) : null;
            p.rank = above != null && above.total == p.total && above.correctTimeMs == p.correctTimeMs
                    ? above.rank
                    : i + 1;
        }
        return new Board(Collections.unmodifiableList(ranked), players, outcomes, scoredSlideIds);
    }
}
