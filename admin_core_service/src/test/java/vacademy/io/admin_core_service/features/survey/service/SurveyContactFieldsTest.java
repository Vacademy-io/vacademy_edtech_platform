package vacademy.io.admin_core_service.features.survey.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Question;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Section;
import vacademy.io.admin_core_service.features.survey.dto.SurveyDTO.Survey;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SurveyContactFieldsTest {

    private static Question question(String id, String type, String title) {
        return Question.builder().id(id).type(type).title(title).required(false).build();
    }

    private static Section section(String id, String kind, Question... questions) {
        return Section.builder().id(id).title(id).kind(kind).questions(List.of(questions)).build();
    }

    private static Survey survey(boolean anonymous, Section... sections) {
        return Survey.builder().id("s1").anonymous(anonymous).sections(List.of(sections)).build();
    }

    private static List<String> titles(List<Section> sections) {
        return sections.stream().flatMap(s -> s.getQuestions().stream()).map(Question::getTitle).toList();
    }

    @Test
    void publicLinkAsksNameEmailPhoneFirstWhenTheSurveyHasNone() {
        Survey s = survey(false, section("feedback", null, question("q1", "SINGLE_CHOICE", "How was it?")));

        List<Section> asked = SurveyContactFields.forPublicLink(s);

        assertThat(titles(asked)).containsExactly("Full Name", "Email", "Phone Number", "How was it?");
        assertThat(asked.get(0).getQuestions()).allMatch(Question::getRequired);
        // The same ids on every read, so what the page was given still matches at submit.
        assertThat(asked.get(0).getQuestions()).extracting(Question::getId)
                .isEqualTo(SurveyContactFields.forPublicLink(s).get(0).getQuestions().stream()
                        .map(Question::getId).toList());
    }

    @Test
    void anonymousSurveyIsLeftAlone() {
        Survey s = survey(true, section("feedback", null, question("q1", "SINGLE_CHOICE", "How was it?")));

        assertThat(titles(SurveyContactFields.forPublicLink(s))).containsExactly("How was it?");
    }

    @Test
    void onlyWhatIsMissingIsAddedIntoTheRegistrationBlock() {
        Survey s = survey(false, section("details", "DETAILS",
                question("n", "SHORT_TEXT", "Student name"), question("e", "EMAIL", "Work email")));

        List<Section> asked = SurveyContactFields.forPublicLink(s);

        assertThat(asked).hasSize(1);
        assertThat(titles(asked)).containsExactly("Phone Number", "Student name", "Work email");
    }

    @Test
    void someoneElsesDetailsDoNotCountAsTheRespondentsOwn() {
        Survey s = survey(false, section("details", "DETAILS",
                question("a", "SHORT_TEXT", "School name"), question("b", "SHORT_TEXT", "Father's name"),
                question("c", "EMAIL", "Friend's email"), question("d", "PHONE", "Parent phone number"),
                question("e", "SHORT_TEXT", "पिता का Name")));

        assertThat(SurveyContactFields.missing(s)).extracting(Question::getTitle)
                .containsExactly("Full Name", "Email", "Phone Number");
    }

    @Test
    void theUsualWaysOfWritingTheirOwnDetailsAreNotAskedTwice() {
        Survey s = survey(false, section("feedback", null, question("a", "SHORT_TEXT", "* Student's Name:"),
                question("b", "SHORT_TEXT", "E-mail ID"), question("c", "NUMBER", "WhatsApp No.")));

        assertThat(SurveyContactFields.missing(s)).isEmpty();
    }

    @Test
    void someoneSignedInIsNotAskedWhatThePublicLinkSaved() {
        Survey bare = survey(false, section("feedback", null, question("q1", "SINGLE_CHOICE", "How was it?")));
        // What loadSurvey returns once a public response has saved the added questions.
        Survey saved = survey(false, SurveyContactFields.forPublicLink(bare).toArray(Section[]::new));

        List<Section> signedIn = SurveyContactFields.forSignedIn(saved);

        assertThat(signedIn).extracting(Section::getId).containsExactly("feedback");
        assertThat(SurveyContactFields.missing(saved)).isEmpty();
    }

    @Test
    void theBuildersOwnFieldsAreStillAskedOfSomeoneSignedIn() {
        Survey s = survey(false, section("details", "DETAILS", question("e", "EMAIL", "Email")));

        assertThat(titles(SurveyContactFields.forSignedIn(s))).containsExactly("Email");
    }
}
