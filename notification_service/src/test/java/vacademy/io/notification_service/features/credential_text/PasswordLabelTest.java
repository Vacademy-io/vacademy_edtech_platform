package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Which words of a mail say that a password follows, and what of the text is that password. */
class PasswordLabelTest {

    /** A row as a mail builder writes it: each of its two cells in tables of its own, 25 tags from label to value. */
    private static final String TO_THE_NEXT_CELL = "</div></td></tr></tbody></table></td></tr></tbody></table></div>"
            + "<!--[if (mso)|(IE)]></td><td align=\"center\" width=\"290\" style=\"width:290px;padding:0\"><![endif]-->\n"
            + "<div class=\"col\" style=\"min-width:290px\"><table role=\"presentation\" width=\"100%\"><tbody><tr>"
            + "<td style=\"padding:0\"><table width=\"100%\"><tbody><tr><td style=\"padding:10px\">"
            + "<div style=\"font-size:14px\"><strong>";
    private static final String CELL = "<td style=\"padding:10px;font-family:arial,helvetica,sans-serif\" align=\"left\">\n"
            + "  <div style=\"font-size:14px;line-height:140%\">";
    private static final String AFTER_THE_ROW = "</strong></div></td></tr></tbody></table></td></tr></tbody></table></div>";

    // ==================== The label ====================

    @ParameterizedTest
    @EnumSource
    @DisplayName("the label of the sample mail counts in every language; the note under it does not")
    void theSampleMail(SampleMail sample) {
        assertTrue(PasswordLabel.in(sample.html("kestrel-42")));
        assertTrue(PasswordLabel.in(sample.passwordLabel.toUpperCase() + " kestrel-42"));
        assertEquals(sample.html("[not kept]"), PasswordLabel.withoutValues(sample.html("kestrel-42")));

        assertTrue(sample.html("kestrel-42").contains(sample.note));
        assertFalse(PasswordLabel.in(sample.noteHtml()));
        assertSame(sample.note, PasswordLabel.withoutValues(sample.note));
    }

    @Test
    @DisplayName("no language of the dashboard has a sample mail with another label")
    void everyLanguageOfTheDashboard() throws Exception {
        Path locales = Path.of("../frontend-admin-dashboard/public/locales");
        assumeTrue(Files.isDirectory(locales), "the dashboard is not beside this service");
        List<Path> samples;
        try (Stream<Path> languages = Files.list(locales)) {
            samples = languages.map(language -> language.resolve("workflowSampleEmailTemplates.json"))
                    .filter(Files::exists).toList();
        }
        assertTrue(samples.size() >= SampleMail.values().length, samples::toString);
        for (Path file : samples) {
            JsonNode sample = MailRig.JSON.readTree(file.toFile()).get("welcomeEnrolledStudent");
            assertTrue(PasswordLabel.in(sample.get("passwordLabel").asText() + " kestrel-42"), file::toString);
            assertFalse(PasswordLabel.in(sample.get("credentialsNote").asText()), file::toString);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Password : x", "PASSWORD: x", "password=x", "Your password is x", "Password&nbsp;&nbsp;: x",
            "<b>Password</b>: x", "<td class=\"label\">Password</td>\n<td>x</td>", "<span>Password</span> x",
            "Mot de passe\u00a0: x", "Mot de passe\u202f: x", "Mot\nde passe : x",
            // without a sign, where the next word reads like a password
            "Password - kestrel-42\nThanks", "<p>Username - name-1<br>Password \u2013 kestrel-42</p>", "Password\nkestrel-42\n",
            "اسم المستخدم name-1 وكلمة المرور: x", "\u200fكلمة المرور: x",
            // a word for a meeting that is not the one before it on its line, or only a part of one
            "Join on Zoom\nPassword: x", "<td>Class</td><td>Password</td><td>x</td>", "Class 10 Password: x",
            "Classroom password: x", "Superzoom password: x"})
    @DisplayName("a label, however it is written")
    void aLabel(String text) {
        assertTrue(PasswordLabel.in(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Contraseña", "contraseña", "CONTRASEÑA", "Passwd", "passwd", "PASSWD", "Pwd",
            "pwd", "PWD"})
    @DisplayName("the word in Spanish and the two short forms are labels")
    void theSpanishWordAndTheShortForms(String word) {
        assertTrue(PasswordLabel.in(word + ": kestrel-42"));
        assertTrue(PasswordLabel.in("<td>" + word + "</td><td>kestrel-42</td>"));
        assertEquals("Usuario: name-1\n" + word + ": [not kept]\nBye",
                PasswordLabel.withoutValues("Usuario: name-1\n" + word + ": kestrel-42\nBye"));
        // As a part of a longer word, or of a meeting, it is none.
        assertFalse(PasswordLabel.in("x" + word + ": kestrel-42"));
        assertFalse(PasswordLabel.in(word + "s: kestrel-42"));
        assertFalse(PasswordLabel.in("Zoom " + word + ": kestrel-42"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<td>Temporary Password</td><td>x</td>", "<td>TEMPORARY PASSWORD</td>\n<td> <span>x</span> </td>",
            "<td style=\"padding:8px 12px\">Temporary&nbsp;Password</td> <td style=\"padding:8px 12px\">x</td>",
            "<th>Your new password</th><td>x</td>", "<TD>Your new login password</TD><TD>x</TD>",
            "<td>Auto-generated password</td><td>x</td>", "<td>System generated password</td><td>x</td>",
            // inside the few tags that open in the cell
            "<td><p>Temporary Password</p></td><td><p>x</p></td>", "<td>\n  <b>Temporary Password</b>\n</td>\n<td>x</td>",
            "<td style=\"width:40%\"><span style=\"color:#555\"><strong>Temporary Password</strong></span></td><td>x</td>",
            "Temporary password\tkestrel\nBye", "Your password\nkestrel-42\nBye", "> *Temporary Password*\n> kestrel\n> Bye",
            "<td>Временный пароль</td><td>x</td>", "<td>Уақытша құпиясөз</td><td>x</td>",
            "<td>अस्थायी पासवर्ड</td><td>x</td>", "<td>Votre mot de passe</td><td>x</td>",
            "<td>Nueva contraseña</td><td>x</td>", "<td>Tu contraseña</td><td>x</td>"})
    @DisplayName("a label with the words that belong to it, in a cell of a table or on a line of a plain text")
    void aLabelWithWordsBeforeIt(String text) {
        assertTrue(PasswordLabel.in(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Temporary Password:", "Temporary Password", "Password", "Password :", "PASSWORD",
            "Your new password", "<strong>Password:</strong>", "<b>Temporary Password</b>", "Mot de passe", "Пароль:"})
    @DisplayName("a row of a mail builder: the label in its cell, the password alone in the next, many tags between")
    void theRowOfAMailBuilder(String label) {
        String row = CELL + label + TO_THE_NEXT_CELL + "kestrel" + AFTER_THE_ROW;
        assertTrue(PasswordLabel.in(row), row);
        assertTrue(PasswordLabel.showsAValue(row), row);
        assertEquals(row.replace("kestrel", "[not kept]"), PasswordLabel.withoutValues(row));
        // Once left out, it is not looked for again.
        assertEquals(row.replace("kestrel", "[not kept]"), PasswordLabel.withoutValues(PasswordLabel.withoutValues(row)));
    }

    /** Each row has its password in guillemets. */
    @ParameterizedTest
    @ValueSource(strings = {
            // the size, the colour and the weight of the label, a tag each
            "<td><div><p><span><strong>Password:</strong></span></p></div></td></tr></tbody></table></div>"
                    + "<!--[if mso | IE]></td><td><![endif]--><div><table><tbody><tr><td><div>«kestrel-42»</div></td>",
            "<td><div><p><span><font><b>Temporary Password</b></font></span></p></div></td></tr></tbody></table></div>"
                    + "<!--[if mso | IE]></td><td><![endif]--><div><table><tbody><tr><td><div>«kestrel-42»</div></td>",
            // the distance between the two columns, an empty cell for one mail program
            "<table class=\"left\" align=\"left\"><tr><td align=\"left\" style=\"padding:0;width:270px\">"
                    + "<table width=\"100%\" role=\"presentation\"><tr><td align=\"left\" style=\"padding:0\"><p>Password:</p></td></tr></table>"
                    + "</td></tr></table><!--[if mso]></td><td style=\"width:20px\"></td><td style=\"width:270px\" valign=\"top\"><![endif]-->"
                    + "<table class=\"right\" align=\"right\"><tr><td align=\"left\" style=\"padding:0;width:270px\">"
                    + "<table width=\"100%\" role=\"presentation\"><tr><td align=\"left\" style=\"padding:0\"><p>«kestrel-42»</p></td></tr></table>",
            // an empty paragraph after the label
            "<td><div><p>Password:</p><p>&nbsp;</p></div></td></tr></tbody></table></div><!--[if mso | IE]></td><td><![endif]-->"
                    + "<div><table><tbody><tr><td><div>«kestrel-42»</div></td>",
            // a space of the page after the password, and between the tags
            "<td><div>Password:</div></td></tr></tbody></table></div><!--[if mso | IE]></td><td><![endif]-->"
                    + "<div><table><tbody><tr><td><div>«kestrel-42»&nbsp;</div></td>",
            "<td><div>Password:</div>&nbsp;</td>&nbsp;</tr>\n</tbody> </table></div><!--[if mso | IE]></td>\n<td><![endif]-->"
                    + "<div><table><tbody><tr><td>&#160;<div>«kestrel-42» \n</div></td>",
            // in capitals, and one column a real cell of the row
            "<TD><DIV>Password:</DIV></TD></TR></TBODY></TABLE></TD><TD CLASS=\"column\"><TABLE><TBODY><TR><TD><DIV><P><SPAN>"
                    + "<STRONG>«kestrel-42»</STRONG>",
            "<th><p>Temporary Password</p></th></tr></table></td><td class=\"column column-2\" width=\"50%\"><table><tr><th>"
                    + "<div><p><span><b>«kestrel-42»</b></span></p></div></th>",
            // a heading with its sign
            "<td><h3>Password:</h3></td></tr></tbody></table></div><!--[if mso | IE]></td><td><![endif]-->"
                    + "<div><table><tbody><tr><td><div>«kestrel-42»</div></td>"})
    @DisplayName("a row of a mail builder, as each of them writes it")
    void theRowsOfMailBuilders(String row) {
        String text = row.replaceAll("[«»]", "");
        assertEquals(row.replaceAll("«[^»]*»", "[not kept]"), PasswordLabel.withoutValues(text));
        assertTrue(PasswordLabel.showsAValue(text));
        assertTrue(PasswordLabel.in(text));
    }

    @Test
    @DisplayName("a row of a mail builder: what is no label and its password there")
    void notTheRowOfAMailBuilder() {
        String valueAndEnd = "kestrel" + AFTER_THE_ROW;
        for (String row : List.of(
                // more than one word in the next cell
                CELL + "Temporary Password:" + TO_THE_NEXT_CELL + "Sent by text message" + AFTER_THE_ROW,
                CELL + "Temporary Password" + TO_THE_NEXT_CELL + "the same as before" + AFTER_THE_ROW,
                // the label is not the first text of its cell
                CELL + "Keep it safe. Password:" + TO_THE_NEXT_CELL + valueAndEnd,
                CELL + "Keep your password" + TO_THE_NEXT_CELL + valueAndEnd,
                "<p>Password:" + TO_THE_NEXT_CELL + valueAndEnd,
                // a cell between the two: tags close again after the first that opens
                CELL + "Password:" + TO_THE_NEXT_CELL.replace("<![endif]-->", "<![endif]--><div></div>") + valueAndEnd,
                CELL + "Temporary Password" + TO_THE_NEXT_CELL.replace("<![endif]-->", "<![endif]--><div></div>") + valueAndEnd,
                // no cell closes, or none opens
                "<td><p><b>Password:</b></p>" + "</div>".repeat(13) + "<div><p>" + valueAndEnd,
                CELL + "Password:" + "</div></td></tr></tbody></table>" + "</div>".repeat(9) + "<div><div><p>" + valueAndEnd,
                // farther than a row is
                CELL + "Password:" + "</div>".repeat(21) + "</td><td>" + "<div>".repeat(20) + valueAndEnd,
                // nothing, or what is no password, in the next cell
                CELL + "Password:" + TO_THE_NEXT_CELL + AFTER_THE_ROW,
                CELL + "Password:" + TO_THE_NEXT_CELL + "********" + AFTER_THE_ROW,
                CELL + "Password:" + TO_THE_NEXT_CELL + "https://learner.example.com/login" + AFTER_THE_ROW,
                CELL + "Password:" + TO_THE_NEXT_CELL + "[not kept]" + AFTER_THE_ROW,
                // the label of a meeting
                CELL + "Meeting Password:" + TO_THE_NEXT_CELL + valueAndEnd,
                CELL + "Zoom password" + TO_THE_NEXT_CELL + valueAndEnd,
                // "password is" and the next cell
                CELL + "Your password is" + TO_THE_NEXT_CELL + valueAndEnd,
                // a heading, and the part of the mail after it starts with one word
                "<table><tbody><tr><td><table><tr><td class=\"pad\"><h1>New password</h1></td></tr></table></td></tr></tbody></table>"
                        + "</td></tr></tbody></table><table class=\"row row-2\"><tbody><tr><td><table><tbody><tr><td><table><tr><td>"
                        + "<div><p>Hello,</p></div></td></tr></table>",
                // the same in the next cell of its row
                "<td><h2>Your password</h2>" + TO_THE_NEXT_CELL + valueAndEnd,
                CELL + "Your password" + TO_THE_NEXT_CELL + "Hello," + AFTER_THE_ROW,
                CELL + "Password:" + TO_THE_NEXT_CELL + "Priya," + AFTER_THE_ROW,
                // the next row, or the next table, is not the next cell
                CELL + "Password:" + "</div></td></tr></tbody></table></td></tr></tbody></table></div></td></tr>"
                        + "<tr><td><div><table><tbody><tr><td><div><strong>" + valueAndEnd,
                CELL + "Password:" + "</div></td></tr></tbody></table></td></tr></tbody></table></div></td></tr></table>"
                        + "<table><tr><td><div><table><tbody><tr><td><div><strong>" + valueAndEnd,
                // an empty cell that every mail program shows
                CELL + "Password:" + "</div></td></tr></tbody></table></td></tr></tbody></table></div></td><td></td>"
                        + "<td><div><table><tbody><tr><td><div><strong>" + valueAndEnd,
                // a table inside the cell of the label
                CELL + "Password:" + "<table><tr><td></td></tr></table></div></td></tr></tbody></table></td></tr></tbody></table></div></td>"
                        + "<td><div><table><tbody><tr><td><div><strong>" + valueAndEnd,
                // more than one word after the space of the page
                CELL + "Password:" + TO_THE_NEXT_CELL + "kestrel-42&nbsp;or ask" + AFTER_THE_ROW,
                // the text ends in the start of a tag
                "<td>Password:</b></p></div></td></tr></tbody></table></td><td><table><tbody><tr><td><div><p><div")) {
            assertSame(row, PasswordLabel.withoutValues(row), row);
            assertFalse(PasswordLabel.showsAValue(row), row);
        }
    }

    @Test
    @DisplayName("a row of a mail builder has 40 tags at most between its label and its password")
    void asManyTagsAsARowHas() {
        // 19 tags that close, 19 that open, the tag of the bold text, and the comments between the two cells
        String closes = "</td>" + "</tr></table></td>".repeat(6);
        String opens = "<td>" + "<table><tr><td>".repeat(6) + "<b>";
        String forty = "<td>Password:" + closes + "<!-- c -->" + opens + "kestrel</b>";
        String fortyOne = "<td>Password:" + closes + "<!-- c --><!-- c -->" + opens + "kestrel</b>";
        String thirteen = "<td>Password:</td></tr></table></td></tr></table></td><td><table><tr><td><table><tr><td><b>kestrel</b>";

        assertEquals(forty.replace("kestrel", "[not kept]"), PasswordLabel.withoutValues(forty));
        assertSame(fortyOne, PasswordLabel.withoutValues(fortyOne));
        // From 13 tags on, where the row of 12 tags and fewer ends.
        assertEquals(thirteen.replace("kestrel", "[not kept]"), PasswordLabel.withoutValues(thirteen));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // what a link or a button is named for
            "<a href=\"https://learner.example.com/r\">Reset password</a>", "<td>Forgot password</td><td>Click</td>",
            "<button>Change password</button>", "<td>Set your password</td><td>here</td>",
            // a meeting's, whatever stands around its word
            "<td>Your meeting password</td><td>x</td>", "<td>Zoom new password</td><td>x</td>",
            // only a part of the word before it, or more words than a label has
            "<td>Contemporary password</td><td>x</td>", "<td>new_account password</td><td>x</td>",
            "<td>Your new temporary login password</td><td>x</td>",
            // on a line that something else starts
            "Use your temporary password\nkestrel-42\n", "Ask for a new password\tkestrel\n",
            // nothing that reads like a password follows
            "Your password\nThanks", "New password required\n", "Your account password reset\nplease",
            // the name of a link, a heading, words in bold: one word after them is not their value
            "<a href=\"https://learner.example.com/p\">New password</a>",
            "You can choose a <a href=\"https://learner.example.com/p\">new password</a> here.",
            "Set a <b>new password</b> at the first login.", "<p>Set a <b>new password</b> today.</p>",
            "<h2>Your password</h2><p>Reset it here.</p>", "<h2>Your account password</h2><p>was changed today.</p>",
            "<h2>Your password</h2><p>Security</p>", "<p>Your new login password</p><p>x</p>",
            "<li><a href=\"https://learner.example.com/p\">Your password</a></li><li><a href=\"https://learner.example.com/h\">Help</a></li>",
            "<p>You can change\nyour password <a href=\"https://learner.example.com/p\">here</a>.</p>",
            // in a table too: the text of a link, a cell that other words start, more tags than a cell opens with
            "<td><a href=\"https://learner.example.com/p\">Your password</a></td><td><a href=\"https://learner.example.com/h\">Help</a></td>",
            "<td>Go to <b>your password</b></td><td>now</td>", "<td><b>Note</b> your password</td><td>now</td>",
            "<td><div><p><span><b>Temporary Password</b></span></p></div></td><td>x</td>"})
    @DisplayName("words before the word make no label of what is none")
    void wordsBeforeItThatMakeNoLabel(String text) {
        assertFalse(PasswordLabel.in(text));
        assertSame(text, PasswordLabel.withoutValues(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Passcode: 4411", "Meeting ID: 123 456\nPasscode: 4411", "<p>Passcode: 4411</p>",
            "<td>Passcode</td><td>4411</td>", "passcode is 4411"})
    @DisplayName("the passcode of an invitation is not a label")
    void thePasscodeOfAnInvitation(String text) {
        assertFalse(PasswordLabel.in(text));
        assertSame(text, PasswordLabel.withoutValues(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<a href=\"https://us02web.zoom.us/j/8123?pwd=AbC123xyz\">Join class</a>",
            "Join the class: https://us02web.zoom.us/j/8123?pwd=AbC123xyz\nSee you there",
            "<p>Class at 5: <a href=\"https://zoom.us/j/8123?pwd=AbC123xyz\">https://zoom.us/j/8123?pwd=AbC123xyz</a></p>",
            "https://us06web.zoom.us/w/8123?tk=a1B2c3&pwd=AbC123xyz", "https://us06web.zoom.us/w/8123?tk=a1B2c3&amp;pwd=AbC123xyz",
            "HTTPS://SCHOOL.ZOOM.US/J/8123?PWD=AbC123xyz", "https://school.zoomgov.com/j/8123?pwd=AbC123xyz#success",
            "zoom.us/j/8123?pwd=AbC123xyz", "zoommtg://zoom.us/join?confno=8123&pwd=AbC123xyz",
            "https://zoom.us:443/j/8123?pwd=AbC123xyz", "(https://zoom.us/j/8123?pwd=AbC123xyz)",
            // through a page that sends the reader on
            "https://learn.example.com/go?to=https://zoom.us/j/8123?pwd=AbC123xyz",
            // two links, and words between them
            "https://zoom.us/j/1?pwd=AbC123xyz or https://us02web.zoom.us/j/2?pwd=DeF456uvw",
            "https://meet.example.webex.com/j.php?MTID=m1&password=AbC123xyz"})
    @DisplayName("the password in the link to a meeting opens the meeting, and is not a label")
    void theLinkToAMeeting(String text) {
        assertFalse(PasswordLabel.in(text));
        assertFalse(PasswordLabel.showsAValue(text));
        assertSame(text, PasswordLabel.withoutValues(text));
    }

    /** Each link has the part that is left out in guillemets. */
    @ParameterizedTest
    @ValueSource(strings = {
            "https://learn.example.com/login?username=a&pwd=«kestrel-42»",
            // a host that only has the word of a meeting in its name, or in what follows the host
            "https://zoom.example.com/login?user=a&pwd=«kestrel-42»", "https://myzoom.us/login?pwd=«kestrel-42»",
            "https://zoom.us.example.com/login?pwd=«kestrel-42»", "https://learn.example.com/zoom.us/login?pwd=«kestrel-42»",
            "Zoom:https://learn.example.com/login?pwd=«kestrel-42»",
            // the page a link to a meeting sends the reader on to
            "https://zoom.us/go?to=https://learn.example.com/login?user=a&password=«kestrel-42»",
            // after the link to a meeting, a login of its own
            "https://zoom.us/j/8123?pwd=AbC123xyz\nUsername: name-1\nPassword: «kestrel-42»\n",
            "<a href=\"https://zoom.us/j/8123?pwd=AbC123xyz\">Join</a> <a href=\"https://learn.example.com/login?user=a&amp;pwd=«kestrel-42»\">Log in</a>"})
    @DisplayName("the password in any other link, and after a label beside the link to a meeting, is one")
    void otherLinks(String mail) {
        String text = mail.replaceAll("[«»]", "");
        assertTrue(PasswordLabel.in(text));
        assertEquals(mail.replaceAll("«[^»]*»", "[not kept]"), PasswordLabel.withoutValues(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Meeting password: x", "Class password: x", "Zoom password: x", "Webinar password: x",
            "Session password: x", "Room password: x", "Live class password: x", "ZOOM PASSWORD : x",
            "Meeting&nbsp;password: x", "zoom-password: x", "Zoom password is x", "<b>Meeting password:</b> x",
            "<td>Meeting password</td><td>x</td>", "मीटिंग पासवर्ड: x"})
    @DisplayName("the label of a meeting's password does not count")
    void theLabelOfAMeeting(String text) {
        assertFalse(PasswordLabel.in(text));
        assertSame(text, PasswordLabel.withoutValues(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Choose a password later.", "Forgot your password? Ask us.", "Reset password", "",
            "Password reset\nplease", "Password - please ask the office\n", "<h2>Password help</h2>",
            // part of a longer word, whatever the script
            "passwords: x", "mypassword: x", "password_hint: x", "парольный: x", "құпиясөзіңізді: x",
            "पासवर्डों: x", "नयापासवर्ड: x", "كلمة المرورية: x", "سكلمة المرور: x"})
    @DisplayName("a word about passwords is not a label")
    void otherWords(String text) {
        assertFalse(PasswordLabel.in(text));
        assertSame(text, PasswordLabel.withoutValues(text));
    }

    // ==================== The value after it ====================

    /** Each mail has the part that is left out in guillemets. */
    @ParameterizedTest
    @ValueSource(strings = {
            // the mails of the platform
            "<p><strong>Password:</strong> «kestrel-42»</p>",
            "<p><strong>Password:</strong> <span class=\"highlight\">«kestrel-42»</span></p>",
            "<div class='cred-row'>Password: <span class='cred-val'>«kestrel»</span></div>",
            "<td class=\"label\" style=\"color:#777\">Password</td>\n<td style=\"padding: 4px 0\">«kestrel»</td></tr>",
            "<span class=\"credential-label\">Password</span>\n      «kestrel»\n   </div>",
            "<p>Username is name-1 and password is <b>«kestrel»</b></p>",
            // a label with words before it
            "<tr><td style=\"color:#555\">Temporary Password</td> <td style=\"padding:8px\"> <span style=\"font-family:monospace\">«kestrel»</span> </td> </tr>",
            "<td>Your new password</td><td>«kestrel»</td>", "Temporary password\t«kestrel»\nBye",
            "> *Temporary Password*\n> «kestrel»\n> Bye", "Your password\n«kestrel-42»\nBye",
            // a mail quoted as plain text
            "On Monday, School wrote:\n> *Username:* name-1\n> *Password:* «kestrel»\n> Please change",
            "> *Password*: «kestrel»\n", "> *Password:*\n> «kestrel»\n> Bye", "> Password\n> «kestrel»\n> Bye now",
            "> Password «kestrel»\n> Bye now", "Username\tname-1\nPassword\t«kestrel»\nBye",
            "Password\n\n«kestrel-42»\n\nBye", "Password «kestrel-42»\nBye",
            // what mail programs make of a number or an address
            "Password: «9800000000<tel:9800000000>»\nBye",
            "<b>Password:</b> <a href=\"tel:«9800000000»\" dir=\"ltr\">«9800000000»</a><br>",
            // in a link
            "<a href=\"https://learn.example.com/login?username=a&amp;password=«kestrel-42»&amp;next=/home\">Go</a>",
            "Go to https://learn.example.com/login?username=a&password=«kestrel-42» now",
            // written by a person
            "My password is «kestrel-42,» please look", "my password is «\"kestrel\"»", "my password is «*kestrel*»",
            "my password is: «kestrel»", "Password - «kestrel-42»\nThanks", "User ID :- name-1\nPassword :- «kestrel»\n",
            "Password:«-kestrel»", "Password: «ab<12»\nBye", "Password: «kestrel»&nbsp;&nbsp;Please",
            "Password: «kestrel» Password: «heron»"})
    @DisplayName("the password after a label is left out, and nothing else")
    void thePasswordIsLeftOut(String mail) {
        String text = mail.replaceAll("[«»]", "");
        assertEquals(mail.replaceAll("«[^»]*»", "[not kept]"), PasswordLabel.withoutValues(text));
        assertTrue(PasswordLabel.showsAValue(text));
        // Once left out, it is not looked for again.
        assertEquals(mail.replaceAll("«[^»]*»", "[not kept]"),
                PasswordLabel.withoutValues(PasswordLabel.withoutValues(text)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "My password is not working", "my password is wrong.", "My password is *not* working",
            "My password isn't accepted", "I forgot my password\nPlease help", "Password reset\nplease",
            "My password is something I forgot", "Your password is safe with us",
            "Username: ok, password: wrong", "I cannot open the password e-mail", "Password sign-in",
            "Reset password: https://learner.example.com/r", "https://learner.example.com/reset-password?token=abc",
            "Password: ********", "Password: [not kept]", "Password: ", "Password: -", "Password:\n\n-- \n",
            "<p>Forgot your password? <a href=\"https://learner.example.com/r\">Reset</a></p>",
            "<input type=\"password\" name=\"p\">", "<a href=\"https://learner.example.com/?password=\" class=\"b\">x</a>"})
    @DisplayName("what a person writes about a password stays")
    void whatAPersonWritesStays(String text) {
        assertSame(text, PasswordLabel.withoutValues(text));
        assertFalse(PasswordLabel.showsAValue(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<a href=\"https://learn.example.com/login?user=a&amp;password=«kestrel-42»\">Go</a>",
            "<a href=\"https://learn.example.com/login?password = «kestrel-42»&amp;user=a\">Go</a>",
            "<img alt=\"the password is «kestrel-42»\" src=\"https://learn.example.com/i.png\">",
            "<img alt=\"password is: «kestrel-42»\" src=\"https://learn.example.com/i.png\">"})
    @DisplayName("inside a tag a word has its value after its sign, or after \"is\"")
    void aWordInsideATag(String tag) {
        String text = tag.replaceAll("[«»]", "");
        assertEquals(tag.replaceAll("«[^»]*»", "[not kept]"), PasswordLabel.withoutValues(text));
        assertTrue(PasswordLabel.in(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // what follows the tag is not what the word inside it names
            "<td class=\"password\">kestrel-42</td>", "<span data-kind=\"password\"></span><b>kestrel-42</b>",
            "<a title=\"password<b>\">: kestrel-42</a>", "<a password<b>: kestrel-42</b>>x</a>",
            "<img alt=password\n>kestrel-42"})
    @DisplayName("from a word inside a tag no other tag is passed")
    void fromInsideATag(String text) {
        assertFalse(PasswordLabel.in(text), text);
        assertSame(text, PasswordLabel.withoutValues(text), text);
    }

    @Test
    void noText() {
        assertFalse(PasswordLabel.in(null));
        assertFalse(PasswordLabel.showsAValue(null));
        assertNull(PasswordLabel.withoutValues(null));
    }

    // ==================== Long mails ====================

    @Test
    @DisplayName("of a very long word only the first characters are taken for a password")
    void aVeryLongWord() {
        assertEquals("Password: [not kept]" + "x".repeat(100) + " Bye",
                PasswordLabel.withoutValues("Password: " + "x".repeat(300) + " Bye"));
        // It is not cut inside a character.
        String face = "\ud83d\ude00";
        assertEquals("Password: [not kept]" + face.repeat(9), PasswordLabel.withoutValues("Password: x" + face.repeat(109)));
    }

    @Test
    @DisplayName("the time goes with the length of a mail, whatever it holds")
    void longMails() {
        String end = "\n<p><strong>Password:</strong> kestrel-42</p>";
        for (String part : List.of("<p>Class at 5 in room 12.</p>\n", " ", "<", "<b", "<b>", "</b> ", "&nbsp;", "*", ">",
                "password", "password ", "password: ", "password\n> ", "password <", "password <b>", "meeting ",
                "meeting password: x ", "mot de ", "mot    ", "password is ", "<a href=\"password=", "[not kept]",
                "passwd ", "pwd: ", "contraseña\n> ",
                "temporary ", "new new new password ", "your&nbsp;", "temporary" + " ".repeat(40) + "password ", "-",
                "&pwd=", "?pwd=x&", "https://zoom.us/j/1?pwd=x&pwd=y ", "://a?pwd=", "zoom.us?pwd=x://",
                "<td><b><i><u>your password</u></i></b></td><td></td>", "<p " + "a".repeat(390) + ">your password\tx ",
                ">your password <b>", "<td>your password</td><td>",
                // rows of a mail builder: tags that close and open again after each label
                "<td>password:</td></tr></table></td><td><table><tr><td>", "<td>your password" + "</div>".repeat(13) + "</td><td>",
                "<td>password:" + "</td>".repeat(45), "<td>password" + "</p></td>" + "<td><p>".repeat(30),
                "<td>password:</td><td><!-- " + "c".repeat(300) + " --></td>", "<td><b>temporary password</b></td>" + "<br>".repeat(50),
                // words inside one long tag, which each of them would pass again
                "password<a ", "password <a x", "password:<a ", "password is<a ",
                // no space between the words, so that all of the mail stands after each label
                "password\u200bis\u200b", "password\u200b>", "password: x<")) {
            String mail = part.repeat(500_000 / part.length()) + end;
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                PasswordLabel.in(mail);
                PasswordLabel.withoutValues(mail);
            }, () -> "a mail of " + part);
        }
        // Words inside one tag, and after it the tags and the spaces that each of them would read again.
        for (String word : List.of("password<a ", "password <!-- ", "pwd<td ", "password:<a ", "<td>password</td><a ")) {
            String mail = word.repeat(40_000) + ">" + (" ".repeat(20_000) + "</td>").repeat(13) + end;
            assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
                PasswordLabel.in(mail);
                PasswordLabel.withoutValues(mail);
            }, () -> "words inside a tag: " + word);
        }
        // Passwords that each could have a link after them, which would only end with the mail.
        String values = IntStream.range(0, 60_000).mapToObj(i -> "password: w" + i + "x<").collect(Collectors.joining());
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> PasswordLabel.withoutValues(values + end));

        String ordinary = "<p>Class at 5 in room 12.</p>\n".repeat(17_000);
        assertTrue(PasswordLabel.in(ordinary + end));
        assertEquals(ordinary + end.replace("kestrel-42", "[not kept]"), PasswordLabel.withoutValues(ordinary + end));
    }
}
