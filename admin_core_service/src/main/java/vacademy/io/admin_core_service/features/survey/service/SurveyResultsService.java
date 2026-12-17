package vacademy.io.admin_core_service.features.survey.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.BreakdownResult;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.GroupResult;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Option;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.OptionCount;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Question;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.QuestionResult;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Results;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Section;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SectionResult;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.SectionScore;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a survey's responses add up to.
 *
 * <p>An anonymous survey reports nothing but the response count until it has at least
 * {@code min_group_size} responses, and a breakdown group smaller than that is withheld. Text
 * answers carry no name and come back in an order that says nothing about when they arrived.
 */
@Service
@RequiredArgsConstructor
public class SurveyResultsService {

    private static final int MAX_TEXTS = 200;

    private final NamedParameterJdbcTemplate jdbc;
    private final SurveyService surveyService;

    public Results results(String instituteId, String surveyId) {
        Survey s = surveyService.get(instituteId, surveyId);
        int total = responseCount(surveyId);
        boolean anonymous = Boolean.TRUE.equals(s.getAnonymous());
        int min = s.getMinGroupSize() == null ? 5 : s.getMinGroupSize();
        boolean shown = !anonymous || total >= min;

        Results.ResultsBuilder out = Results.builder().surveyId(s.getId()).title(s.getTitle()).anonymous(anonymous)
                .minGroupSize(min).responses(total).shown(shown);
        if (!shown || total == 0) {
            return out.sections(List.of()).breakdowns(List.of()).build();
        }

        Agg all = aggregate(surveyId);
        out.sections(sectionResults(s, all, true));

        List<BreakdownResult> breakdowns = new ArrayList<>();
        for (Section sec : s.getSections()) {
            for (Question q : sec.getQuestions()) {
                if (!Boolean.TRUE.equals(q.getBreakdown())) {
                    continue;
                }
                List<GroupResult> groups = new ArrayList<>();
                Map<String, Agg> byGroup = aggregateByGroup(surveyId, q.getId());
                Map<String, Integer> sizes = groupSizes(surveyId, q.getId());
                for (Option o : q.getOptions()) {
                    int n = sizes.getOrDefault(o.getId(), 0);
                    boolean groupShown = !anonymous || n >= min;
                    GroupResult.GroupResultBuilder g = GroupResult.builder().optionId(o.getId()).label(o.getLabel())
                            .responses(groupShown ? n : null).shown(groupShown);
                    if (groupShown && n > 0) {
                        List<SectionScore> scores = new ArrayList<>();
                        for (SectionResult sr : sectionResults(s, byGroup.getOrDefault(o.getId(), new Agg()), false)) {
                            scores.add(SectionScore.builder().sectionId(sr.getSectionId()).title(sr.getTitle())
                                    .mean(sr.getMean()).favourablePercent(sr.getFavourablePercent()).build());
                        }
                        g.sections(scores);
                    } else {
                        g.sections(List.of());
                    }
                    groups.add(g.build());
                }
                breakdowns.add(BreakdownResult.builder().questionId(q.getId()).title(q.getTitle()).groups(groups).build());
            }
        }
        return out.breakdowns(breakdowns).build();
    }

    // ------------------------------------------------------------------ aggregation

    /** Answers counted for one set of responses. */
    private static final class Agg {
        final Map<String, Map<String, Integer>> choices = new HashMap<>();
        final Map<String, Double> scaleSum = new HashMap<>();
        final Map<String, Integer> scaleN = new HashMap<>();
        final Map<String, Integer> answeredText = new HashMap<>();
        final Map<String, List<String>> texts = new HashMap<>();
    }

    private Agg aggregate(String surveyId) {
        Agg a = new Agg();
        MapSqlParameterSource p = new MapSqlParameterSource("sid", surveyId);
        jdbc.query("""
                SELECT question_id, option_id, count(*) AS n FROM survey_answer_choice
                WHERE survey_id = :sid GROUP BY question_id, option_id
                """, p, rs -> {
            a.choices.computeIfAbsent(rs.getString("question_id"), k -> new HashMap<>())
                    .put(rs.getString("option_id"), rs.getInt("n"));
        });
        jdbc.query("""
                SELECT question_id, sum(number_value) AS total, count(number_value) AS n, count(text_value) AS t
                FROM survey_answer WHERE survey_id = :sid GROUP BY question_id
                """, p, rs -> {
            a.scaleSum.put(rs.getString("question_id"), rs.getDouble("total"));
            a.scaleN.put(rs.getString("question_id"), rs.getInt("n"));
            a.answeredText.put(rs.getString("question_id"), rs.getInt("t"));
        });
        // md5(id): an order that is neither time nor insertion order.
        jdbc.query("""
                SELECT question_id, text_value FROM survey_answer
                WHERE survey_id = :sid AND text_value IS NOT NULL ORDER BY md5(id)
                """, p, rs -> {
            List<String> list = a.texts.computeIfAbsent(rs.getString("question_id"), k -> new ArrayList<>());
            if (list.size() < MAX_TEXTS) {
                list.add(rs.getString("text_value"));
            }
        });
        return a;
    }

    /** Choice counts per group of a breakdown question: group option id -> counts of the others. */
    private Map<String, Agg> aggregateByGroup(String surveyId, String groupQuestionId) {
        Map<String, Agg> groups = new HashMap<>();
        jdbc.query("""
                SELECT g.option_id AS grp, c.question_id, c.option_id, count(*) AS n
                FROM survey_answer_choice g
                JOIN survey_answer_choice c ON c.response_id = g.response_id
                WHERE g.survey_id = :sid AND g.question_id = :gq
                GROUP BY g.option_id, c.question_id, c.option_id
                """, new MapSqlParameterSource().addValue("sid", surveyId).addValue("gq", groupQuestionId), rs -> {
            groups.computeIfAbsent(rs.getString("grp"), k -> new Agg()).choices
                    .computeIfAbsent(rs.getString("question_id"), k -> new HashMap<>())
                    .put(rs.getString("option_id"), rs.getInt("n"));
        });
        return groups;
    }

    private Map<String, Integer> groupSizes(String surveyId, String groupQuestionId) {
        Map<String, Integer> out = new HashMap<>();
        jdbc.query("""
                SELECT option_id, count(*) AS n FROM survey_answer_choice
                WHERE survey_id = :sid AND question_id = :gq GROUP BY option_id
                """, new MapSqlParameterSource().addValue("sid", surveyId).addValue("gq", groupQuestionId),
                rs -> {
                    out.put(rs.getString("option_id"), rs.getInt("n"));
                });
        return out;
    }

    private int responseCount(String surveyId) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM survey_response WHERE survey_id = :sid",
                new MapSqlParameterSource("sid", surveyId), Integer.class);
        return n == null ? 0 : n;
    }

    // ------------------------------------------------------------------ scoring

    private List<SectionResult> sectionResults(Survey s, Agg a, boolean withDetail) {
        List<SectionResult> out = new ArrayList<>();
        for (Section sec : s.getSections()) {
            List<QuestionResult> questions = new ArrayList<>();
            double meanSum = 0;
            int meanN = 0;
            long fav = 0;
            long scored = 0;
            for (Question q : sec.getQuestions()) {
                // A group's numbers are section scores only: its non-rating questions are not computed.
                if (!withDetail && !"RATING".equals(q.getType())) {
                    continue;
                }
                QuestionResult qr = questionResult(q, a, withDetail);
                if ("RATING".equals(q.getType()) && qr.getMean() != null) {
                    meanSum += qr.getMean();
                    meanN++;
                    long[] pooled = pooledFavourable(q, a);
                    fav += pooled[0];
                    scored += pooled[1];
                }
                questions.add(qr);
            }
            out.add(SectionResult.builder().sectionId(sec.getId()).title(sec.getTitle())
                    .mean(meanN == 0 ? null : round(meanSum / meanN))
                    .favourablePercent(scored == 0 ? null : round(100.0 * fav / scored))
                    .questions(withDetail ? questions : List.of()).build());
        }
        return out;
    }

    private QuestionResult questionResult(Question q, Agg a, boolean withDetail) {
        QuestionResult.QuestionResultBuilder r = QuestionResult.builder().questionId(q.getId()).type(q.getType())
                .title(q.getTitle());
        Map<String, Integer> counts = a.choices.getOrDefault(q.getId(), Map.of());
        switch (q.getType()) {
            case "SINGLE_CHOICE", "MULTI_CHOICE", "DROPDOWN", "RATING" -> {
                int answered = distinctAnswered(q, counts);
                List<OptionCount> options = new ArrayList<>();
                for (Option o : q.getOptions()) {
                    int n = counts.getOrDefault(o.getId(), 0);
                    options.add(OptionCount.builder().optionId(o.getId()).label(o.getLabel()).count(n)
                            .percent(answered == 0 ? 0.0 : round(100.0 * n / answered)).build());
                }
                r.answered(answered).options(options).texts(List.of());
                if ("RATING".equals(q.getType())) {
                    double[] m = ratingMeanAndFavourable(q, counts);
                    r.mean(Double.isNaN(m[0]) ? null : round(m[0]));
                    r.favourablePercent(Double.isNaN(m[1]) ? null : round(m[1]));
                }
            }
            case "SCALE" -> {
                int n = a.scaleN.getOrDefault(q.getId(), 0);
                r.answered(n).options(List.of()).texts(List.of());
                if (n > 0) {
                    double mean = a.scaleSum.getOrDefault(q.getId(), 0.0) / n;
                    if (Boolean.TRUE.equals(q.getReverseScored())) {
                        mean = q.getScaleMin() + q.getScaleMax() - mean;
                    }
                    r.mean(round(mean));
                }
            }
            default -> {
                r.answered(a.answeredText.getOrDefault(q.getId(), 0)).options(List.of());
                r.texts(withDetail ? a.texts.getOrDefault(q.getId(), List.of()) : List.of());
            }
        }
        return r.build();
    }

    /** People who answered a choice question: each single-choice answer is one pick; multi picks are not people. */
    private int distinctAnswered(Question q, Map<String, Integer> counts) {
        if ("MULTI_CHOICE".equals(q.getType())) {
            Integer n = jdbc.queryForObject("""
                    SELECT count(DISTINCT response_id) FROM survey_answer_choice WHERE question_id = :qid
                    """, new MapSqlParameterSource("qid", q.getId()), Integer.class);
            return n == null ? 0 : n;
        }
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** [mean, favourable %] over the scored options of a RATING question, after reverse scoring. NaN = none. */
    private static double[] ratingMeanAndFavourable(Question q, Map<String, Integer> counts) {
        long[] f = pooledFavourable(q, counts);
        double sum = scoredSum(q, counts);
        long n = f[1];
        if (n == 0) {
            return new double[] { Double.NaN, Double.NaN };
        }
        return new double[] { sum / n, 100.0 * f[0] / n };
    }

    private static long[] pooledFavourable(Question q, Agg a) {
        return pooledFavourable(q, a.choices.getOrDefault(q.getId(), Map.of()));
    }

    /** [favourable answers, scored answers]. Favourable = in the top two scores. */
    private static long[] pooledFavourable(Question q, Map<String, Integer> counts) {
        int[] range = scoreRange(q);
        if (range == null) {
            return new long[] { 0, 0 };
        }
        long fav = 0;
        long n = 0;
        for (Option o : q.getOptions()) {
            if (o.getScore() == null) {
                continue;
            }
            int c = counts.getOrDefault(o.getId(), 0);
            int score = adjusted(q, o.getScore(), range);
            n += c;
            if (score >= range[1] - 1) {
                fav += c;
            }
        }
        return new long[] { fav, n };
    }

    private static double scoredSum(Question q, Map<String, Integer> counts) {
        int[] range = scoreRange(q);
        double sum = 0;
        if (range == null) {
            return 0;
        }
        for (Option o : q.getOptions()) {
            if (o.getScore() != null) {
                sum += (double) counts.getOrDefault(o.getId(), 0) * adjusted(q, o.getScore(), range);
            }
        }
        return sum;
    }

    private static int adjusted(Question q, int score, int[] range) {
        return Boolean.TRUE.equals(q.getReverseScored()) ? range[0] + range[1] - score : score;
    }

    /** [lowest, highest] score among the question's scored options, or null when none. */
    private static int[] scoreRange(Question q) {
        Integer lo = null;
        Integer hi = null;
        for (Option o : q.getOptions()) {
            if (o.getScore() == null) {
                continue;
            }
            lo = lo == null ? o.getScore() : Math.min(lo, o.getScore());
            hi = hi == null ? o.getScore() : Math.max(hi, o.getScore());
        }
        return lo == null ? null : new int[] { lo, hi };
    }

    private static double round(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    // ------------------------------------------------------------------ export

    /** CSV of the responses. Refused for an anonymous survey below its minimum group size. */
    public String exportCsv(String instituteId, String surveyId) {
        Survey s = surveyService.get(instituteId, surveyId);
        int total = responseCount(surveyId);
        boolean anonymous = Boolean.TRUE.equals(s.getAnonymous());
        int min = s.getMinGroupSize() == null ? 5 : s.getMinGroupSize();
        if (anonymous && total < min) {
            throw new VacademyException(HttpStatus.FORBIDDEN,
                    "An anonymous survey can be exported once it has at least " + min + " responses.");
        }
        List<Question> questions = new ArrayList<>();
        for (Section sec : s.getSections()) {
            questions.addAll(sec.getQuestions());
        }
        Map<String, String> optionLabels = new HashMap<>();
        for (Question q : questions) {
            for (Option o : q.getOptions()) {
                optionLabels.put(o.getId(), o.getLabel());
            }
        }
        Map<String, Map<String, List<String>>> cells = new LinkedHashMap<>();
        Map<String, String[]> meta = new LinkedHashMap<>();
        MapSqlParameterSource p = new MapSqlParameterSource("sid", surveyId);
        jdbc.query("SELECT id, respondent_kind, user_id, submitted_on FROM survey_response WHERE survey_id = :sid ORDER BY md5(id)",
                p, rs -> {
                    cells.put(rs.getString("id"), new HashMap<>());
                    meta.put(rs.getString("id"), new String[] { rs.getString("respondent_kind"),
                            anonymous ? "" : nz(rs.getString("user_id")), rs.getString("submitted_on") });
                });
        jdbc.query("SELECT response_id, question_id, option_id FROM survey_answer_choice WHERE survey_id = :sid", p,
                rs -> {
                    Map<String, List<String>> row = cells.get(rs.getString("response_id"));
                    if (row != null) {
                        row.computeIfAbsent(rs.getString("question_id"), k -> new ArrayList<>())
                                .add(optionLabels.getOrDefault(rs.getString("option_id"), ""));
                    }
                });
        jdbc.query("""
                SELECT response_id, question_id, text_value, number_value FROM survey_answer WHERE survey_id = :sid
                """, p, rs -> {
            Map<String, List<String>> row = cells.get(rs.getString("response_id"));
            if (row != null) {
                String v = rs.getString("text_value");
                if (v == null && rs.getObject("number_value") != null) {
                    v = String.valueOf(rs.getBigDecimal("number_value").stripTrailingZeros().toPlainString());
                }
                row.computeIfAbsent(rs.getString("question_id"), k -> new ArrayList<>()).add(v == null ? "" : v);
            }
        });

        StringBuilder csv = new StringBuilder();
        List<String> header = new ArrayList<>(List.of("Respondent type", "Respondent id", "Date"));
        for (Question q : questions) {
            header.add(q.getTitle());
        }
        csv.append(csvLine(header));
        for (Map.Entry<String, Map<String, List<String>>> e : cells.entrySet()) {
            String[] m = meta.get(e.getKey());
            List<String> line = new ArrayList<>(List.of(m[0], m[1], m[2]));
            for (Question q : questions) {
                line.add(String.join("; ", e.getValue().getOrDefault(q.getId(), List.of())));
            }
            csv.append(csvLine(line));
        }
        return csv.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String csvLine(List<String> cells) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                b.append(',');
            }
            String c = cells.get(i) == null ? "" : cells.get(i);
            // A cell that starts like a formula is read as one by a spreadsheet.
            if (!c.isEmpty() && "=+-@\t\r".indexOf(c.charAt(0)) >= 0) {
                c = "'" + c;
            }
            b.append('"').append(c.replace("\"", "\"\"")).append('"');
        }
        return b.append("\r\n").toString();
    }
}
