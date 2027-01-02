package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The lookup of many people at once, {@link RecordInstituteResolver#ofPeople}, against an in-memory
 * database: it says of each person what {@link RecordInstituteResolver#ofPerson} says of that
 * person alone, and takes one statement for the whole list. Also
 * {@link RecordInstituteResolver#subOrgsLinkedUnder}.
 */
class PeopleInstitutesDbTest {

    private static final String HERE = "inst-here";
    private static final String ELSEWHERE = "inst-elsewhere";

    private PeopleStore store;
    private RecordInstituteResolver records;

    @BeforeEach
    void setUp() {
        store = new PeopleStore("people_institutes");
        records = store.records();
        store.form("form-here", HERE).form("form-elsewhere", ELSEWHERE).form("form-of-none", null);
        // Rows of people nobody asks about, in every table: never anybody else's.
        store.enrolled("person-9", "inst-9").form("form-9", "inst-9").response("form-9", "person-9", "person-8")
                .leadProfile("person-9", "inst-9");
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    @Test
    @DisplayName("each person is placed where the lookup of that person alone places them")
    void asTheLookupOfOnePerson() {
        Map<String, Set<String>> expected = new LinkedHashMap<>();

        store.enrolled("learner", HERE).enrolled("learner", HERE, "INACTIVE");
        expected.put("learner", Set.of(HERE));
        store.enrolled("left", ELSEWHERE, "DELETED");
        expected.put("left", Set.of(ELSEWHERE));
        // A form response places the person who gave it and the student it is about.
        store.response("form-here", "parent", "child");
        expected.put("parent", Set.of(HERE));
        expected.put("child", Set.of(HERE));
        store.enrolled("in-both", HERE).response("form-elsewhere", "in-both", null);
        expected.put("in-both", Set.of(HERE, ELSEWHERE));
        // A lead profile counts for someone with no other row, and adds nothing next to one.
        store.leadProfile("lead", HERE);
        expected.put("lead", Set.of(HERE));
        store.leadProfile("lead-who-enrolled", HERE).enrolled("lead-who-enrolled", ELSEWHERE, "INACTIVE");
        expected.put("lead-who-enrolled", Set.of(ELSEWHERE));
        store.leadProfile("lead-with-a-form", HERE).response("form-elsewhere", "lead-with-a-form", null);
        expected.put("lead-with-a-form", Set.of(ELSEWHERE));
        store.leadProfile("lead-a-form-is-about", HERE).response("form-elsewhere", "somebody", "lead-a-form-is-about");
        expected.put("lead-a-form-is-about", Set.of(ELSEWHERE));
        // Rows that name no institute place the person nowhere.
        store.enrolled("no-institute", "").enrolled("no-institute", null).response("form-of-none", "no-institute", null);
        expected.put("no-institute", Set.of());
        store.enrolled("no-institute-and-a-profile", " ").leadProfile("no-institute-and-a-profile", HERE);
        expected.put("no-institute-and-a-profile", Set.of(HERE));
        expected.put("nobody", Set.of());

        List<String> asked = new ArrayList<>(expected.keySet());
        Map<String, Set<String>> found = records.ofPeople(asked);

        assertEquals(expected, found);
        assertEquals(asked, new ArrayList<>(found.keySet()), "in the order asked");
        for (String person : asked) {
            assertEquals(new LinkedHashSet<>(records.ofPerson(person)), found.get(person), person);
        }
    }

    @Test
    @DisplayName("an id is asked about once, one without text is left out, and no ids ask nothing")
    void theIdsAsked() throws Exception {
        store.enrolled("learner", HERE);

        assertEquals(Map.of("learner", Set.of(HERE), "nobody", Set.of()),
                records.ofPeople(Arrays.asList("learner", null, "", " ", "learner", "nobody")));

        assertEquals(0, store.statementsDuring(() -> {
            assertEquals(Map.of(), records.ofPeople(null));
            assertEquals(Map.of(), records.ofPeople(List.of()));
            assertEquals(Map.of(), records.ofPeople(Arrays.asList(null, "", " ")));
        }));
    }

    @Test
    @DisplayName("one statement for the whole list, where one person at a time takes one or two each")
    void oneStatementForTheWholeList() throws Exception {
        List<String> people = new ArrayList<>();
        for (int n = 0; n < 40; n++) {
            String person = "asked-" + n;
            people.add(person);
            switch (n % 4) {
                case 0 -> store.enrolled(person, HERE);
                case 1 -> store.response("form-elsewhere", person, null);
                case 2 -> store.leadProfile(person, HERE);
                default -> {
                    // on record nowhere
                }
            }
        }

        Map<String, Set<String>> together = new LinkedHashMap<>();
        assertEquals(1, store.statementsDuring(() -> together.putAll(records.ofPeople(people))));

        // One at a time: one statement finds an enrolment or a form response, a second one asks for a lead profile.
        Map<String, Set<String>> oneByOne = new LinkedHashMap<>();
        assertEquals(10 + 10 + 20 + 20, store.statementsDuring(() -> people.forEach(
                person -> oneByOne.put(person, new LinkedHashSet<>(records.ofPerson(person))))));
        assertEquals(oneByOne, together);
        assertEquals(Set.of(HERE), together.get("asked-0"));
        assertEquals(Set.of(ELSEWHERE), together.get("asked-1"));
        assertEquals(Set.of(HERE), together.get("asked-2"));
        assertEquals(Set.of(), together.get("asked-3"));
    }

    @Test
    @DisplayName("a list longer than one statement asks about takes one statement for each part of it")
    void aListLongerThanOneStatementAsksAbout() throws Exception {
        int perStatement = RecordInstituteResolver.PEOPLE_PER_STATEMENT;
        String first = "asked-0";
        String ofTheSecondPart = "asked-" + perStatement;
        String last = "asked-" + 2 * perStatement;
        List<String> people = new ArrayList<>();
        for (int n = 0; n <= 2 * perStatement; n++) {
            people.add("asked-" + n);
        }
        store.enrolled(first, HERE).leadProfile(ofTheSecondPart, ELSEWHERE).response("form-here", "somebody", last);

        Map<String, Set<String>> found = new LinkedHashMap<>();
        assertEquals(3, store.statementsDuring(() -> found.putAll(records.ofPeople(people))));

        assertEquals(people, new ArrayList<>(found.keySet()));
        assertEquals(Set.of(HERE), found.get(first));
        assertEquals(Set.of(ELSEWHERE), found.get(ofTheSecondPart));
        assertEquals(Set.of(HERE), found.get(last));
        assertEquals(3, found.values().stream().filter(institutes -> !institutes.isEmpty()).count());
    }

    @Test
    @DisplayName("the sub-organizations linked under an institute: a link of any status, of that institute only")
    void subOrganizationsLinkedUnderAnInstitute() throws Exception {
        store.subOrg(HERE, "sub-1", "ACTIVE").subOrg(HERE, "sub-2", "INACTIVE").subOrg(ELSEWHERE, "sub-3", "ACTIVE");

        Set<String> linked = new LinkedHashSet<>();
        assertEquals(1, store.statementsDuring(() -> linked.addAll(records.subOrgsLinkedUnder(HERE,
                Arrays.asList("sub-1", "sub-2", "sub-3", "sub-nobody-has", HERE, ELSEWHERE, null, "")))));
        assertEquals(Set.of("sub-1", "sub-2"), linked);

        assertEquals(Set.of("sub-3"), records.subOrgsLinkedUnder(ELSEWHERE, List.of("sub-1", "sub-3")));
        // The link has a direction: an institute is not linked under its sub-organization.
        assertEquals(Set.of(), records.subOrgsLinkedUnder("sub-1", List.of(HERE)));

        assertEquals(0, store.statementsDuring(() -> {
            assertEquals(Set.of(), records.subOrgsLinkedUnder(HERE, List.of()));
            assertEquals(Set.of(), records.subOrgsLinkedUnder(HERE, null));
            assertEquals(Set.of(), records.subOrgsLinkedUnder(" ", List.of("sub-1")));
            assertEquals(Set.of(), records.subOrgsLinkedUnder(null, List.of("sub-1")));
        }));
    }
}
