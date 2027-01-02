package vacademy.io.assessment_service.features.content_library;

import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.content_library.service.LibraryPlace;
import vacademy.io.assessment_service.features.content_library.service.SearchWords;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SearchWordsTest {

    private static final Map<String, Integer> USES = Map.of("photosynthesis", 400, "trigonometry", 900, "trignometry", 20,
            "cell", 3000, "boyle", 12, "electricity", 800, "प्रकाश", 90);

    @Test
    void theSameThingWrittenDifferentlyIsTheSameWords() {
        assertThat(SearchWords.of("Newton’s Laws of Motion")).isEqualTo(SearchWords.of("newtons law motion"));
        assertThat(SearchWords.of("Ohm's law")).isEqualTo(SearchWords.of("ohms laws"));
        assertThat(SearchWords.of("Maths")).isEqualTo(SearchWords.of("Mathematics")).isEqualTo(SearchWords.of("math"));
        assertThat(SearchWords.of("CBSE")).isEqualTo(SearchWords.of("ncert"));
        assertThat(SearchWords.of("gas glass virus batteries")).containsExactly("gas", "glass", "virus", "battery");
        assertThat(SearchWords.of("प्रकाश-संश्लेषण")).containsExactly("प्रकाश", "संश्लेषण");
        assertThat(SearchWords.ofHtml("<p>Find the <b>area</b>&nbsp;of a circle</p>")).containsExactly("find", "area", "circle");
    }

    @Test
    void classAndTypeAreTakenOutOfTheText() {
        for (String text : List.of("electricity class 10", "Class X electricity", "10th class electricity", "electricity 10th", "std-10 electricity")) {
            var q = SearchWords.parse(text);
            assertThat(q.value("CLASS")).as(text).isEqualTo("10");
            assertThat(q.words()).as(text).containsExactly("electricity");
        }
        var video = SearchWords.parse("electricity class 10 videos");
        assertThat(video.value("KIND")).isEqualTo("VIDEO");
        assertThat(video.found()).extracting(SearchWords.Found::phrase).containsExactly("class 10", "videos");
        assertThat(SearchWords.parse("newton 3rd law").found()).isEmpty();
        assertThat(SearchWords.parse("class 99").value("CLASS")).isNull();
        assertThat(SearchWords.parse("videos").words()).containsExactly("video");
        assertThat(SearchWords.parse(null).words()).isEmpty();
    }

    @Test
    void spellingIsCorrectedWithoutLosingRareWords() {
        assertThat(SearchWords.check("fotosynthesis", true, USES)).extracting(SearchWords.Spelling::word, SearchWords.Spelling::replaced)
                .containsExactly("photosynthesis", true);
        // Also misspelt inside the library: both spellings are searched.
        assertThat(SearchWords.check("trignometry", true, USES)).extracting(SearchWords.Spelling::word, SearchWords.Spelling::alsoTry)
                .containsExactly("trignometry", "trigonometry");
        assertThat(SearchWords.check("boyle", true, USES)).extracting(SearchWords.Spelling::word, SearchWords.Spelling::alsoTry)
                .containsExactly("boyle", null);
        assertThat(SearchWords.check("photosy", true, USES).prefix()).isTrue();
        assertThat(SearchWords.check("zzzzzz", false, USES).word()).isEqualTo("zzzzzz");
        assertThat(SearchWords.check("electrcity", false, Map.of()).word()).isEqualTo("electrcity");
    }

    @Test
    void nothingTypedCanBreakOutOfTheQuery() {
        var words = SearchWords.parse("a' | !x:* & (cell) \\ <-> 'b").words().stream().map(w -> SearchWords.check(w, false, USES)).toList();
        assertThat(SearchWords.tsQuery(words, List.of("class10x"), false)).isEqualTo("('cell') & 'class10x'");
    }

    @Test
    void aPlaceGivesBoardClassSubjectAndTopic() {
        var p = LibraryPlace.of("NCERT › Class 10 › Science (Hindi medium) › Electricity");
        assertThat(List.of(p.board(), p.classNumber(), p.subject(), p.topic())).containsExactly("NCERT", "10", "Science", "Electricity");
        var stem = LibraryPlace.of("STEM › Physics › Motion and forces");
        assertThat(stem.classNumber()).isNull();
        assertThat(List.of(stem.board(), stem.subject(), stem.topic())).containsExactly("STEM", "Physics", "Motion and forces");
        assertThat(LibraryPlace.of("NIOS › Secondary › Hindi").subject()).isEqualTo("Hindi");
        assertThat(LibraryPlace.of("UPSC").subject()).isNull();
    }

    @Test
    void theLanguageOfAQuestionComesFromItsScript() {
        assertThat(SearchWords.languageOf("<p>Find the area of a circle</p>", "NCERT")).isEqualTo("English");
        assertThat(SearchWords.languageOf("वृत्त का क्षेत्रफल ज्ञात कीजिए (area)", "NCERT")).isEqualTo("Hindi");
        assertThat(SearchWords.languageOf("वर्तुळाचे क्षेत्रफळ", "Maharashtra Board › Class 8 › Mathematics (Marathi medium)")).isEqualTo("Marathi");
        assertThat(SearchWords.languageOf("2+2=?", "NCERT")).isNull();
    }
}
