package vacademy.io.media_service.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.batik.transcoder.TranscoderException;
import org.apache.batik.transcoder.TranscoderInput;
import org.apache.batik.transcoder.TranscoderOutput;
import org.apache.batik.transcoder.wmf.tosvg.WMFTranscoder;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.zwobble.mammoth.DocumentConverter;
import org.zwobble.mammoth.Result;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.media_service.dto.*;
import vacademy.io.media_service.enums.NumericQuestionTypes;
import vacademy.io.media_service.enums.QuestionResponseType;
import vacademy.io.media_service.enums.QuestionTypes;
import vacademy.io.media_service.service.EvaluationJsonToMapConverter;
import vacademy.io.media_service.service.HtmlImageConverter;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.zwobble.mammoth.internal.util.Base64Encoding.streamToBase64;
import static vacademy.io.media_service.util.HtmlParsingUtils.extractBody;

@RestController
@RequestMapping("/media-service/convert")
public class DocxToHtmlController {

    @Autowired
    HtmlImageConverter htmlImageConverter;
    @Autowired
    private ObjectMapper objectMapper;

    public static String convertBase64WmfImagesToSvg(String htmlContent)
            throws TranscoderException, IOException {

        // Pattern to match WMF images in base64 format
        Pattern wmfPattern = Pattern.compile("data:image/x-wmf;base64,([^\"]+)");

        // Create a matcher to find all occurrences of WMF images
        Matcher matcher = wmfPattern.matcher(htmlContent);

        // Create a string buffer to store the modified HTML content
        StringBuffer result = new StringBuffer();

        // Iterate over all matches and replace WMF images with SVG images
        while (matcher.find()) {
            // Extract the base64-encoded WMF image
            String base64Wmf = matcher.group(1);

            // Convert the WMF image to an SVG image
            String base64Svg = convertBase64WmfToBase64Svg(base64Wmf);

            // Replace the WMF image with the SVG image
            matcher.appendReplacement(result, "data:image/svg+xml;base64," + base64Svg);
        }

        // Append the remaining HTML content
        matcher.appendTail(result);

        // Return the modified HTML content
        return result.toString();
    }

    public static String convertBase64WmfToBase64Svg(String base64Wmf) throws TranscoderException, IOException {
        byte[] wmfData = Base64.getDecoder().decode(base64Wmf);
        WMFTranscoder wmfTranscoder = new WMFTranscoder();
        ByteArrayInputStream wmfStream = new ByteArrayInputStream(wmfData);
        ByteArrayOutputStream svgStream = new ByteArrayOutputStream();
        TranscoderInput wmfInput = new TranscoderInput(wmfStream);
        TranscoderOutput svgOutput = new TranscoderOutput(svgStream);
        wmfTranscoder.transcode(wmfInput, svgOutput); // Encode the SVG byte array to Base64
        return Base64.getEncoder().encodeToString(svgStream.toByteArray());
    }

    public static int[] extractQuestionNumbers(String text) {
        // Updated regex: Matches both (1C1.) and (1 C1.)
        String regex = "\\((\\d+)\\s*C(\\d+)\\.\\)";
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(text);

        if (matcher.find()) {
            // Extract the numbers before and after 'C'
            int beforeC = Integer.parseInt(matcher.group(1)); // Number before 'C'
            int afterC = Integer.parseInt(matcher.group(2)); // Number after 'C'
            return new int[] { beforeC, afterC };
        }

        // Return -1 if no match is found or throw an error
        throw new IllegalArgumentException("Invalid question format: " + text);
    }

    @GetMapping("/test")
    public String index() {
        return "Hello World";
    }

    @PostMapping("/base64-to-network-images")
    public ResponseEntity<byte[]> htmlImageProcessing(@RequestParam("file") MultipartFile file) {
        try {
            String html = new String(file.getBytes(), StandardCharsets.UTF_8);
            String htmlBody = extractBody(html);
            String networkHtml = htmlImageConverter.convertBase64ToUrls(htmlBody);
            byte[] fileContent = networkHtml.getBytes(StandardCharsets.UTF_8);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentDisposition(ContentDisposition.attachment().filename("processed.html").build());
            headers.setContentType(MediaType.APPLICATION_OCTET_STREAM); // Ensures download

            return new ResponseEntity<>(fileContent, headers, HttpStatus.OK);
        } catch (IOException e) {
            throw new VacademyException(e.getMessage());
        }
    }

    @PostMapping("/doc-to-html")
    public List<QuestionDTO> docToHtml(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "questionIdentifier", required = false) String questionIdentifier,
            @RequestParam(value = "optionIdentifier", required = false) String optionIdentifier,
            @RequestParam(value = "answerIdentifier", required = false) String answerIdentifier,
            @RequestParam(value = "explanationIdentifier", required = false) String explanationIdentifier,
            @RequestParam(value = "numericQuestionIdentifier", required = false) String numericQuestionIdentifier) {

        questionIdentifier = "(\\d+\\.|\\d+|Q\\d+)";
        optionIdentifier = "\\([a-zA-Z]\\.)";
        answerIdentifier = "Ans";
        explanationIdentifier = "Exp";

        // Check if the uploaded file is HTML
        if (isHtmlFile(file)) {
            return extractQuestionsFromHtml(file, questionIdentifier, optionIdentifier, answerIdentifier,
                    explanationIdentifier);
        }

        // Process DOCX file to HTML
        String html = convertDocxToHtml(file);
        try {

            String htmlBody = extractBody(html);
            String networkHtml = htmlImageConverter.convertBase64ToUrls(htmlBody);
            return extractQuestions(networkHtml, questionIdentifier, optionIdentifier, answerIdentifier,
                    explanationIdentifier);

        } catch (IOException e) {
            throw new VacademyException(e.getMessage());
        }
    }

    private String convertDocxToHtml(MultipartFile file) {
        DocumentConverter converter = createDocumentConverter();
        String html = "";

        try {
            File tempFile = convertMultiPartToFile(file);
            Result<String> result = converter.convertToHtml(tempFile);
            html = convertBase64WmfImagesToSvg(result.getValue());
            tempFile.delete(); // Clean up temporary file
        } catch (Exception e) {
            e.printStackTrace();
            throw new VacademyException("Failed to process question settings " + e.getMessage());
        }

        return html;
    }

    private DocumentConverter createDocumentConverter() {
        return new DocumentConverter()
                .imageConverter(image -> {
                    String base64;
                    String src;
                    if ("image/x-wmf".equals(image.getContentType()) || "image/x-emf".equals(image.getContentType())) {
                        try {
                            base64 = convertWmfToSvg(image.getInputStream().readAllBytes());
                            src = "data:image/svg+xml;base64," + base64;
                        } catch (TranscoderException e) {
                            throw new RuntimeException(e);
                        }
                    } else {
                        base64 = streamToBase64(image::getInputStream);
                        src = "data:" + image.getContentType() + ";base64," + base64;
                    }
                    Map<String, String> attributes = new HashMap<>();
                    attributes.put("src", src);
                    return attributes;
                });
    }

    private String convertWmfToSvg(byte[] wmfData) throws TranscoderException, IOException {
        // Convert WMF to SVG
        WMFTranscoder wmfTranscoder = new WMFTranscoder();
        ByteArrayInputStream wmfStream = new ByteArrayInputStream(wmfData);
        ByteArrayOutputStream svgStream = new ByteArrayOutputStream();
        TranscoderInput wmfInput = new TranscoderInput(wmfStream);
        TranscoderOutput svgOutput = new TranscoderOutput(svgStream);
        wmfTranscoder.transcode(wmfInput, svgOutput);
        return Base64.getEncoder().encodeToString(svgStream.toByteArray());
    }

    private boolean isHtmlFile(MultipartFile file) {
        if ("text/html".equals(file.getContentType())) {
            return true;
        }
        // Some clients send .html as application/octet-stream; without this it would be
        // handed to the DOCX converter and fail with a 500 instead of parsing.
        String name = file.getOriginalFilename();
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".html") || lower.endsWith(".htm");
    }

    private List<QuestionDTO> extractQuestionsFromHtml(MultipartFile file, String questionIdentifier,
            String optionIdentifier, String answerIdentifier, String explanationIdentifier) {
        try {
            String html = new String(file.getBytes(), StandardCharsets.UTF_8);
            String htmlBody = extractBody(html);
            String networkHtml = htmlImageConverter.convertBase64ToUrls(htmlBody);
            return extractQuestions(networkHtml, questionIdentifier, optionIdentifier, answerIdentifier,
                    explanationIdentifier);
        } catch (IOException e) {
            e.printStackTrace();
            throw new RuntimeException("Error reading HTML file", e);
        }
    }

    // Regular question marker: "(1.)" or "1.)" — leading parenthesis optional.
    // cleanHtmlTags strips the surrounding <p> tags, so each extra Word paragraph appended to a question stem or
    // explanation needs an explicit line break, otherwise the lines run together.
    private static final String PARAGRAPH_BREAK = "<br>";

    private static final Pattern REGULAR_QUESTION_PATTERN = Pattern.compile("^\\s*\\(?\\d+\\.\\)\\s?.*");
    // Option marker: "(a.)", "(A.)", "(a)" or "(A)" — single letter, dot optional, any case.
    private static final Pattern OPTION_LINE_PATTERN = Pattern.compile("^\\s*\\([a-zA-Z]\\.?\\)\\s?.*");
    // Tag marker: "Tag:" or "Tags:" (case-insensitive).
    private static final Pattern TAG_LINE_PATTERN = Pattern.compile("(?i)^\\s*tags?:.*");

    private boolean isRegularQuestionLine(String text) {
        return REGULAR_QUESTION_PATTERN.matcher(text).matches();
    }

    private boolean isOptionLine(String text) {
        return OPTION_LINE_PATTERN.matcher(text).matches();
    }

    private boolean isTagLine(String text) {
        return TAG_LINE_PATTERN.matcher(text).matches();
    }

    // Parse a "Tag:/Tags: a, b, c" line into the question's subjectTags (deduped, case-sensitive values).
    private void addQuestionTags(QuestionDTO question, String lineText) {
        String content = lineText.replaceFirst("(?i)^\\s*tags?:\\s*", "").trim();
        for (String tag : content.split(",")) {
            String trimmed = tag.trim();
            if (!trimmed.isEmpty() && !question.getSubjectTags().contains(trimmed)) {
                question.getSubjectTags().add(trimmed);
            }
        }
    }

    // Consume consecutive tag lines after position i; tags can appear before options or after the explanation.
    private int consumeTagLines(Elements paragraphs, int i, QuestionDTO question) {
        while (i + 1 < paragraphs.size() && isTagLine(paragraphs.get(i + 1).text().trim())) {
            i++;
            addQuestionTags(question, paragraphs.get(i).text().trim());
        }
        return i;
    }

    // The walk below reads <p> elements only, because that is what mammoth emits for
    // every DOCX line. Hand-authored HTML uploads rarely look like that — a whole paper
    // inside one <pre>, or lines separated by <br>/<div> — and used to parse as zero
    // questions. Reshape those into <p> lines first so one line still means one line.
    private static Document parseAndNormalizeParagraphs(String htmlContent) {
        Document doc = Jsoup.parse(htmlContent);

        // <pre> keeps its line breaks as real newlines. Mammoth never emits <pre>, so
        // splitting these cannot change how an existing DOCX upload parses.
        for (Element pre : doc.select("pre")) {
            replaceWithParagraphs(pre, pre.html().split("\\r?\\n"));
        }

        if (!doc.select("p").isEmpty()) {
            return doc;
        }

        // Everything below only runs for documents that would otherwise yield zero
        // questions. Turn pretty-printing off first so html() gives back the source
        // markup rather than jsoup's re-indentation, which would add phantom lines.
        doc.outputSettings().prettyPrint(false);

        // No paragraphs to walk: promote leaf blocks, splitting <br>-separated runs.
        String blockSelector = "div, li, td, h1, h2, h3, h4, h5, h6";
        for (Element block : doc.select(blockSelector)) {
            // Element.select() matches the element itself, so ask the children instead.
            if (block.children().select(blockSelector + ", p").isEmpty()) {
                replaceWithParagraphs(block, block.html().split(BR_SPLIT_REGEX));
            }
        }

        // Still nothing — a body of bare text and <br>s. Treat the body as one block.
        if (doc.select("p").isEmpty() && doc.body() != null) {
            replaceWithParagraphs(doc.body(), doc.body().html().split(BR_SPLIT_REGEX + "|\\r?\\n"));
        }

        return doc;
    }

    private static final String BR_SPLIT_REGEX = "(?i)<br\\s*/?>";

    // Swap a node for one <p> per non-blank line, keeping each line's inline markup.
    private static void replaceWithParagraphs(Element source, String[] lines) {
        Element container = new Element("div");
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                container.appendChild(new Element("p").append(trimmed));
            }
        }
        if (container.children().isEmpty()) {
            return; // nothing usable in there — leave the original node untouched
        }
        if ("body".equals(source.tagName())) {
            source.empty();
            source.appendChild(container);
        } else {
            source.replaceWith(container);
        }
    }

    public List<QuestionDTO> extractQuestions(String htmlContent, String questionIdentifier, String optionIdentifier,
            String answerIdentifier, String explanationIdentifier) {

        Document doc = parseAndNormalizeParagraphs(htmlContent);
        Elements paragraphs = doc.select("p");

        List<QuestionDTO> questions = new ArrayList<>();

        String questionUpdateRegex = "\\(?\\d+\\.\\)"; // strips "(1.)" or "1.)"
        String comprehensionQuestionUpdateRegex = "\\(C\\d+\\.\\)";
        String subQuestionUpdateRegex = "\\(\\d+\\sC\\d+\\.\\)";

        String questionRegex = "^\\s*\\(\\d+\\.\\)\\s?.*";
        String comprehensionQuestionRegex = "^\\s*\\(C\\d+\\.\\)\\s?.*";
        String subQuestionRegexWithSpace = "^\\s*\\(\\d+\\sC\\d+\\.\\)\\s?.*"; // (1 C1.)
        String subQuestionRegex = "^\\s*\\(\\d+C\\d+\\.\\)\\s?.*"; // (1C1.)
        String optionRegex = "^\\s*\\([a-zA-Z]\\.\\)\\s?.*";
        String optionUpdateRegex = "\\([a-zA-Z]\\.?\\)"; // strips "(a.)" or "(A)"
        String ansRegex = "Ans:";
        String explanationRegex = "Exp:";

        AssessmentRichTextDataDTO comprehensionRichText = null;

        for (int i = 0; i < paragraphs.size(); i++) {
            Element paragraph = paragraphs.get(i);
            String text = paragraph.text().trim();
            boolean isValidQuestion = true;
            QuestionDTO question = null;

            // Detect questions using "startsWith" for "(C${number}.)" format
            if (text.matches(comprehensionQuestionRegex)) {
                AssessmentRichTextDataDTO assessmentRichTextDataDTO = new AssessmentRichTextDataDTO();
                assessmentRichTextDataDTO.setType("HTML");
                assessmentRichTextDataDTO.setContent(cleanHtmlTags(paragraph.html(), comprehensionQuestionUpdateRegex));

                // Handle multi-line questions
                while (i + 1 < paragraphs.size() && !paragraphs.get(i + 1).text().matches(subQuestionRegexWithSpace)
                        && !paragraphs.get(i + 1).text().matches(subQuestionRegex)
                        && !paragraphs.get(i + 1).text().matches(questionRegex)
                        && !paragraphs.get(i + 1).text().startsWith("(a.)")
                        && !paragraphs.get(i + 1).text().startsWith("Ans:")) {
                    i++;
                    Element multiLineParagraph = paragraphs.get(i);

                    assessmentRichTextDataDTO.appendContent(
                            cleanHtmlTags(multiLineParagraph.outerHtml(), comprehensionQuestionUpdateRegex));
                }
                comprehensionRichText = assessmentRichTextDataDTO;
            }

            // Detect questions using "startsWith" for "(1C1.)" or "(1 C1.)" format
            if (text.matches(subQuestionRegex) || text.matches(subQuestionRegexWithSpace)) {

                int[] questionNumbers = extractQuestionNumbers(text);
                question = new QuestionDTO(String.valueOf(questionNumbers[0]));
                // Regex pattern to match
                question.setSectionId("1");
                question.setText(new AssessmentRichTextDataDTO(null, "HTML",
                        cleanHtmlTags(paragraph.html(), subQuestionUpdateRegex)));
                question.setAccessLevel("PRIVATE");
                question.setQuestionResponseType(QuestionResponseType.OPTION.name());
                if (comprehensionRichText != null) {
                    question.setParentRichText(comprehensionRichText);
                }
                // Handle multi-line questions
                while (i + 1 < paragraphs.size() && !paragraphs.get(i + 1).text().startsWith("(a.)")
                        && !isTagLine(paragraphs.get(i + 1).text().trim())
                        && !paragraphs.get(i + 1).text().startsWith("Ans:")) {
                    i++;
                    Element multiLineParagraph = paragraphs.get(i);
                    String multiLineText = multiLineParagraph.text().trim();

                    // Check for unexpected start patterns in multi-line questions
                    if (multiLineText.matches(questionRegex)) {
                        question.getErrors().add("Unexpected new question comes" + multiLineText);
                        isValidQuestion = false;
                        break;
                    } else if (multiLineText.startsWith("(b.)") || multiLineText.startsWith("(c.)")
                            || multiLineText.startsWith("(d.)")) {
                        question.getErrors().add("Unexpected new question comes" + multiLineText);
                        isValidQuestion = false;
                        break;
                    } else if (multiLineText.startsWith("Ans:")) {
                        question.getErrors().add("Unexpected answer format in multi-line question:" + multiLineText);
                        isValidQuestion = false;
                        break;
                    } else if (multiLineText.startsWith("Exp:")) {
                        question.getErrors()
                                .add("Unexpected explanation format in multi-line question:" + multiLineText);
                        isValidQuestion = false;
                        break;
                    }

                    question.appendQuestionHtml(PARAGRAPH_BREAK + cleanHtmlTags(multiLineParagraph.outerHtml(), subQuestionUpdateRegex));
                }

                if (!isValidQuestion) {
                    // Skip storing the invalid question and move to the next iteration
                    continue; // Moves to the next iteration of the 'for' loop
                }

                // Tags may sit right after the stem, before options.
                i = consumeTagLines(paragraphs, i, question);

                // Extract options
                while (i + 1 < paragraphs.size() && !paragraphs.get(i + 1).text().startsWith("Ans:")
                        && !paragraphs.get(i + 1).text().startsWith("Exp:")
                        && !paragraphs.get(i + 1).text().matches("^\\(\\d+\\.\\)\\s?.*")) {
                    i++;
                    Element optionParagraph = paragraphs.get(i);

                    if (optionParagraph.text().startsWith("(a.)") || optionParagraph.text().startsWith("(b.)")
                            || optionParagraph.text().startsWith("(c.)") || optionParagraph.text().startsWith("(d.)")) {
                        question.getOptions()
                                .add(new OptionDTO(String.valueOf(question.getOptions().size()),
                                        new AssessmentRichTextDataDTO(null, "HTML",
                                                cleanHtmlTags(optionParagraph.html(), optionUpdateRegex))));
                    } else if (isTagLine(optionParagraph.text().trim())) {
                        addQuestionTags(question, optionParagraph.text().trim());
                    }
                }

                // Extract answer
                if (i + 1 < paragraphs.size() && paragraphs.get(i + 1).text().startsWith("Ans:")) {
                    i++;
                    // if options are empty then it is a numeric type question
                    if (question.getOptions().isEmpty()) {
                        question.setQuestionResponseType(QuestionResponseType.INTEGER.name());
                        String answerText = paragraphs.get(i).text();
                        String contentAfterAns = answerText.substring(ansRegex.length()).trim();
                        NumericalEvaluationDto numericalEvaluation = new NumericalEvaluationDto();
                        numericalEvaluation.setType(QuestionTypes.NUMERIC.name());
                        question.setQuestionType(QuestionTypes.NUMERIC.name());
                        OptionsJsonDto optionsJsonDto = new OptionsJsonDto();
                        optionsJsonDto.setNumericType(NumericQuestionTypes.INTEGER.name());
                        optionsJsonDto.setDecimals(2);

                        NumericalEvaluationDto.NumericalData numericalQuestionData = new NumericalEvaluationDto.NumericalData();
                        try {
                            question.setOptionsJson(setOptionsJson(optionsJsonDto));
                            // Convert String to Double before adding to the List
                            numericalQuestionData.setValidAnswers(List.of((RoundOff(2, contentAfterAns))));

                            numericalEvaluation.setData(numericalQuestionData);

                            question.setAutoEvaluationJson(setEvaluationJson(numericalEvaluation));
                            question.setParsedEvaluationObject(
                                    EvaluationJsonToMapConverter.convertJsonToMap(question.getAutoEvaluationJson()));
                        } catch (JsonProcessingException e) {
                            throw new VacademyException(e.getMessage());
                        }
                    } else {

                        String answerText = paragraphs.get(i).text();
                        String contentAfterAns = answerText.substring(ansRegex.length()).trim();
                        MCQEvaluationDTO mcqEvaluation = new MCQEvaluationDTO();
                        mcqEvaluation.setType(QuestionTypes.MCQS.name());
                        question.setQuestionType(QuestionTypes.MCQS.name());
                        MCQEvaluationDTO.MCQData mcqData = new MCQEvaluationDTO.MCQData();

                        try {
                            Integer answerId = getAnswerId(contentAfterAns);
                            if (answerId != null) {
                                mcqData.setCorrectOptionIds(List.of(answerId.toString()));
                                mcqEvaluation.setData(mcqData);

                                question.setAutoEvaluationJson(setEvaluationJson(mcqEvaluation));
                                question.setParsedEvaluationObject(
                                        EvaluationJsonToMapConverter.convertJsonToMap(question.getAutoEvaluationJson()));
                            }
                        } catch (JsonProcessingException e) {
                            throw new VacademyException(e.getMessage());
                        }
                    }
                }

                // Tags may also sit between the answer and the explanation.
                i = consumeTagLines(paragraphs, i, question);

                // Extract explanation
                if (i + 1 < paragraphs.size() && paragraphs.get(i + 1).text().startsWith("Exp:")) {
                    i++;

                    String filteredText = paragraphs.get(i).html().replaceAll(explanationRegex, "").trim();
                    question.setExplanationText(
                            new AssessmentRichTextDataDTO(null, "HTML", cleanHtmlTags(filteredText, explanationRegex)));
                    while (i + 1 < paragraphs.size()
                            && !isTagLine(paragraphs.get(i + 1).text().trim())
                            && !(paragraphs.get(i + 1).text().startsWith("(")
                                    && Character.isDigit(paragraphs.get(i + 1).text().charAt(1)))) {
                        i++;
                        String filteredInternalText = paragraphs.get(i).outerHtml().replaceAll(explanationRegex, "")
                                .trim();

                        question.appendExplanationHtml(PARAGRAPH_BREAK + cleanHtmlTags(filteredInternalText, explanationRegex));
                    }
                }

                // Tags at the end, after the explanation.
                i = consumeTagLines(paragraphs, i, question);
            }

            // Detect questions: "(1.)" or "1.)" (leading parenthesis optional)
            if (isRegularQuestionLine(text)) {

                int questionNumber = extractQuestionNumber(text);
                question = new QuestionDTO(String.valueOf(questionNumber));
                question.setSectionId("1");
                question.setText(new AssessmentRichTextDataDTO(null, "HTML",
                        cleanHtmlTags(paragraph.html(), questionUpdateRegex)));
                question.setAccessLevel("PRIVATE");
                question.setQuestionResponseType(QuestionResponseType.OPTION.name());

                // Multi-line question stem: append until any known marker (option/tag/answer/explanation/next question).
                // A table (e.g. "match the following") is kept whole: its cells are paragraphs too, and labels
                // like "(A)" or "(1)" inside it must not be mistaken for option / question markers.
                Element questionTable = outermostTable(paragraph);
                while (i + 1 < paragraphs.size()) {
                    Element nextParagraph = paragraphs.get(i + 1);
                    Element stemTable = outermostTable(nextParagraph);
                    if (stemTable != null && stemTable != questionTable) {
                        i = lastParagraphInside(paragraphs, i + 1, stemTable);
                        question.appendQuestionHtml(tableHtml(stemTable));
                        continue;
                    }
                    String nextText = nextParagraph.text().trim();
                    if (isOptionLine(nextText) || isTagLine(nextText) || nextText.startsWith("Ans:")
                            || nextText.startsWith("Exp:") || isRegularQuestionLine(nextText)) {
                        break;
                    }
                    i++;
                    question.appendQuestionHtml(PARAGRAPH_BREAK + cleanHtmlTags(paragraphs.get(i).outerHtml(), questionUpdateRegex));
                }

                // Tags may sit right after the stem, before options (e.g. "Tag: Graph Theory").
                i = consumeTagLines(paragraphs, i, question);

                // Extract options (accepts "(a.)" and "(A)" styles); capture any stray tag line too.
                while (i + 1 < paragraphs.size()) {
                    String nextText = paragraphs.get(i + 1).text().trim();
                    if (nextText.startsWith("Ans:") || nextText.startsWith("Exp:") || isRegularQuestionLine(nextText)) {
                        break;
                    }
                    i++;
                    if (isOptionLine(nextText)) {
                        question.getOptions()
                                .add(new OptionDTO(String.valueOf(question.getOptions().size()),
                                        new AssessmentRichTextDataDTO(null, "HTML",
                                                cleanHtmlTags(paragraphs.get(i).html(), optionUpdateRegex))));
                    } else if (isTagLine(nextText)) {
                        addQuestionTags(question, nextText);
                    }
                }

                // Extract answer
                if (i + 1 < paragraphs.size() && paragraphs.get(i + 1).text().startsWith("Ans:")) {
                    i++;
                    // if options are empty then it is a numeric type question
                    if (question.getOptions().isEmpty()) {

                        String answerText = paragraphs.get(i).text();
                        StringBuilder answerBuilder = new StringBuilder(answerText);

                        // multiple line ans for long answer type
                        while (i + 1 < paragraphs.size() && !paragraphs.get(i + 1).text().matches("Ans:")
                                && !paragraphs.get(i + 1).text().matches("Exp:")
                                && !paragraphs.get(i + 1).text().matches(subQuestionRegexWithSpace)
                                && !paragraphs.get(i + 1).text().matches(subQuestionRegex)
                                && !isRegularQuestionLine(paragraphs.get(i + 1).text().trim())
                                && !paragraphs.get(i + 1).text().matches(explanationRegex)
                                && !paragraphs.get(i + 1).text().matches(comprehensionQuestionRegex)
                                && !isTagLine(paragraphs.get(i + 1).text().trim())
                                && !paragraphs.get(i + 1).text().startsWith("(a.)")
                                && !paragraphs.get(i + 1).text().startsWith("Exp:")
                                && !paragraphs.get(i + 1).text().startsWith("Ans:")) {
                            i++;
                            String filteredInternalText = paragraphs.get(i).outerHtml().replaceAll(ansRegex, "").trim();
                            answerBuilder.append(cleanHtmlTags(filteredInternalText, ansRegex));

                        }
                        String ans = answerBuilder.substring(ansRegex.length()).trim();
                        getAnswerType(ans, question);
                        setEvaluation(ans, question);

                    } else {

                        String answerText = paragraphs.get(i).text();
                        String contentAfterAns = answerText.substring(ansRegex.length()).trim();
                        MCQEvaluationDTO mcqEvaluation = new MCQEvaluationDTO();
                        mcqEvaluation.setType(QuestionTypes.MCQS.name());
                        question.setQuestionType(QuestionTypes.MCQS.name());
                        MCQEvaluationDTO.MCQData mcqData = new MCQEvaluationDTO.MCQData();

                        try {
                            List<String> correctOptionIds = Arrays.stream(contentAfterAns.split(","))
                                    .map(String::trim)
                                    .map(this::getAnswerId)
                                    .filter(Objects::nonNull)
                                    .map(Object::toString)
                                    .toList();
                            if (!correctOptionIds.isEmpty()) {
                                if (correctOptionIds.size() > 1) {
                                    mcqEvaluation.setType(QuestionTypes.MCQM.name());
                                    question.setQuestionType(QuestionTypes.MCQM.name());
                                }
                                mcqData.setCorrectOptionIds(correctOptionIds);
                                mcqEvaluation.setData(mcqData);

                                question.setAutoEvaluationJson(setEvaluationJson(mcqEvaluation));
                                question.setParsedEvaluationObject(
                                        EvaluationJsonToMapConverter.convertJsonToMap(question.getAutoEvaluationJson()));
                            }
                        } catch (JsonProcessingException e) {
                            throw new VacademyException(e.getMessage());
                        }
                    }
                }

                // Tags may also sit between the answer and the explanation.
                i = consumeTagLines(paragraphs, i, question);

                // Extract explanation
                if (i + 1 < paragraphs.size() && paragraphs.get(i + 1).text().startsWith("Exp:")) {
                    i++;

                    String filteredText = paragraphs.get(i).html().replaceAll(explanationRegex, "")
                            .replaceFirst("^(?:\\s|&nbsp;|\\u00A0)*", "").trim();
                    question.setExplanationText(
                            new AssessmentRichTextDataDTO(null, "HTML", cleanHtmlTags(filteredText, explanationRegex)));
                    while (i + 1 < paragraphs.size()
                            && !isTagLine(paragraphs.get(i + 1).text().trim())
                            && !isRegularQuestionLine(paragraphs.get(i + 1).text().trim())
                            && !paragraphs.get(i + 1).text().matches(comprehensionQuestionRegex)
                            && !paragraphs.get(i + 1).text().matches(subQuestionRegex)
                            && !paragraphs.get(i + 1).text().matches(subQuestionRegexWithSpace)) {
                        Element explanationTable = outermostTable(paragraphs.get(i + 1));
                        if (explanationTable != null) {
                            i = lastParagraphInside(paragraphs, i + 1, explanationTable);
                            question.appendExplanationHtml(tableHtml(explanationTable));
                            continue;
                        }
                        i++;
                        String filteredInternalText = paragraphs.get(i).outerHtml().replaceAll(explanationRegex, "")
                                .trim();

                        question.appendExplanationHtml(PARAGRAPH_BREAK + cleanHtmlTags(filteredInternalText, explanationRegex));
                    }
                }

                // Tags at the end, after the explanation.
                i = consumeTagLines(paragraphs, i, question);
            }

            if (question != null)
                questions.add(question);
        }

        // Return combined data
        return questions;
    }

    // Outermost table that contains this paragraph, or null when the paragraph is not inside a table.
    private static Element outermostTable(Element paragraph) {
        Element found = null;
        for (Element parent : paragraph.parents()) {
            if ("table".equalsIgnoreCase(parent.tagName())) {
                found = parent;
            }
        }
        return found;
    }

    // Index of the last paragraph (from "from" onwards) that still sits inside the given table.
    private static int lastParagraphInside(Elements paragraphs, int from, Element table) {
        int last = from;
        while (last + 1 < paragraphs.size() && paragraphs.get(last + 1).parents().contains(table)) {
            last++;
        }
        return last;
    }

    // Table markup with visible borders, since the converted HTML carries no styling of its own.
    private static String tableHtml(Element table) {
        Element copy = table.clone();
        copy.attr("border", "1");
        copy.attr("cellpadding", "6");
        copy.attr("style", "border-collapse:collapse");
        return copy.outerHtml();
    }

    private void setEvaluation(String ans, QuestionDTO question) {
        switch (question.getQuestionType()) {
            case "NUMERIC":
                // Handle numeric question type
                NumericalEvaluationDto numericalEvaluation = new NumericalEvaluationDto();
                numericalEvaluation.setType(QuestionTypes.NUMERIC.name());
                question.setQuestionType(QuestionTypes.NUMERIC.name());
                question.setQuestionResponseType(QuestionResponseType.INTEGER.name());
                OptionsJsonDto optionsJsonDto = new OptionsJsonDto();
                optionsJsonDto.setNumericType(NumericQuestionTypes.INTEGER.name());
                optionsJsonDto.setDecimals(2);

                NumericalEvaluationDto.NumericalData numericalQuestionData = new NumericalEvaluationDto.NumericalData();
                try {
                    question.setOptionsJson(setOptionsJson(optionsJsonDto));
                    // Convert String to Double before adding to the List
                    numericalQuestionData.setValidAnswers(List.of((RoundOff(2, ans))));

                    numericalEvaluation.setData(numericalQuestionData);

                    question.setAutoEvaluationJson(setEvaluationJson(numericalEvaluation));
                    question.setParsedEvaluationObject(
                            EvaluationJsonToMapConverter.convertJsonToMap(question.getAutoEvaluationJson()));
                } catch (JsonProcessingException e) {
                    throw new VacademyException(e.getMessage());
                }
                break;
            case "ONE_WORD":
                // Handle one-word question type
                try {
                    OneWordEvaluationDTO oneWordEvaluationDTO = new OneWordEvaluationDTO();
                    oneWordEvaluationDTO.setType(QuestionTypes.ONE_WORD.name());
                    question.setQuestionResponseType(QuestionResponseType.ONE_WORD.name());
                    OneWordEvaluationDTO.OneWordEvaluationData oneWordEvaluationData = new OneWordEvaluationDTO.OneWordEvaluationData();
                    oneWordEvaluationData.setAnswer(ans);
                    oneWordEvaluationDTO.setData(oneWordEvaluationData);
                    question.setAutoEvaluationJson(setEvaluationJson(oneWordEvaluationDTO));
                } catch (JsonProcessingException e) {
                    throw new VacademyException(e.getMessage());
                }
                break;
            case "LONG_ANSWER":
                // Handle long-answer question type
                try {
                    LongAnswerEvaluationDTO longAnswerEvaluationDTO = new LongAnswerEvaluationDTO();
                    longAnswerEvaluationDTO.setType(QuestionTypes.LONG_ANSWER.name());
                    question.setQuestionResponseType(QuestionResponseType.LONG_ANSWER.name());
                    LongAnswerEvaluationDTO.LongAnswerEvaluationData longAnswerEvaluationData = new LongAnswerEvaluationDTO.LongAnswerEvaluationData();
                    AssessmentRichTextDataDTO assessmentRichTextDataDTO = new AssessmentRichTextDataDTO();
                    assessmentRichTextDataDTO.setType("HTML");
                    assessmentRichTextDataDTO.setContent(ans);
                    longAnswerEvaluationData.setAnswer(assessmentRichTextDataDTO);
                    longAnswerEvaluationDTO.setData(longAnswerEvaluationData);
                    question.setAutoEvaluationJson(setEvaluationJson(longAnswerEvaluationDTO));
                } catch (JsonProcessingException e) {
                    throw new VacademyException(e.getMessage());
                }
                break;
            default:
                // Handle unknown or unexpected question types
                throw new IllegalArgumentException("Unsupported question type: " + question.getQuestionType());
        }
    }

    private void getAnswerType(String answer, QuestionDTO question) {
        Pattern INTEGER_PATTERN = Pattern.compile("^\\d+$"); // Matches whole numbers
        Pattern DECIMAL_PATTERN = Pattern.compile("^\\d+\\.\\d+$"); // Matches decimal numbers
        Pattern ONE_WORD_PATTERN = Pattern.compile("^[a-zA-Z0-9]+$"); // Matches a single word (letters/numbers)

        if (INTEGER_PATTERN.matcher(answer).matches()) {
            question.setQuestionType(QuestionTypes.NUMERIC.name());
        } else if (DECIMAL_PATTERN.matcher(answer).matches()) {
            question.setQuestionType(QuestionTypes.NUMERIC.name());
        } else if (ONE_WORD_PATTERN.matcher(answer).matches()) {
            question.setQuestionType(QuestionTypes.ONE_WORD.name());
        } else {
            question.setQuestionType(QuestionTypes.LONG_ANSWER.name());
        }
    }

    private int extractQuestionNumber(String text) {
        // Define a regex pattern to match the question number formats
        String regex = "(\\d+)|(?:Q(\\d+))|(?:C(\\d+))";
        Pattern pattern = Pattern.compile(regex);
        Matcher matcher = pattern.matcher(text);

        if (matcher.find()) {
            // If a match is found, return the first capturing group as an integer
            String numberStr = matcher.group(1); // This captures the number
            if (numberStr != null) {
                return Integer.parseInt(numberStr);
            }

            String qNumberStr = matcher.group(2); // This captures the Q number if present
            if (qNumberStr != null) {
                return Integer.parseInt(qNumberStr);
            }
            qNumberStr = matcher.group(3); // This captures the Q number if present
            if (qNumberStr != null) {
                return Integer.parseInt(qNumberStr);
            }
        }

        // Return -1 or throw an exception if no valid number is found
        throw new IllegalArgumentException("Invalid question format: " + text);
    }

    private String cleanHtmlTags(String input, String regex) {
        if (input == null)
            return null;
        return input.replaceAll("(?i)</?(p|strong)>", "").replaceAll(regex, "");
    }

    private Integer getAnswerId(String text) {
        if (text == null) return null;
        String normalized = text.replaceAll("[^a-zA-Z]", "").toLowerCase();
        if (normalized.isEmpty()) return null;
        char c = normalized.charAt(0);
        return (c >= 'a' && c <= 'd') ? c - 'a' : null;
    }

    public File convertMultiPartToFile(MultipartFile file) throws IOException {
        File convFile = File.createTempFile("uploaded", ".docx");
        try (FileOutputStream fos = new FileOutputStream(convFile)) {
            fos.write(file.getBytes());
        }
        return convFile;
    }

    public String setEvaluationJson(MCQEvaluationDTO mcqEvaluationDTO) throws JsonProcessingException {
        // Convert DTO to JSON string
        String jsonString = objectMapper.writeValueAsString(mcqEvaluationDTO);

        // Here you would save jsonString to your database (not shown)
        // For example: question.setAutoEvaluationJson(jsonString);

        return jsonString; // Return the JSON string for confirmation or further processing
    }

    // function for numeric json
    public String setEvaluationJson(NumericalEvaluationDto numericalEvaluationDTO) throws JsonProcessingException {
        // Convert DTO to JSON string
        String jsonString = objectMapper.writeValueAsString(numericalEvaluationDTO);

        // Here you would save jsonString to your database (not shown)
        // For example: question.setAutoEvaluationJson(jsonString);

        return jsonString; // Return the JSON string for confirmation or further processing
    }

    public String setEvaluationJson(OneWordEvaluationDTO oneWordEvaluationDTO) throws JsonProcessingException {
        // Convert DTO to JSON string
        String jsonString = objectMapper.writeValueAsString(oneWordEvaluationDTO);

        // Here you would save jsonString to your database (not shown)
        // For example: question.setAutoEvaluationJson(jsonString);

        return jsonString; // Return the JSON string for confirmation or further processing
    }

    public String setEvaluationJson(LongAnswerEvaluationDTO longAnswerEvaluationDTO) throws JsonProcessingException {
        // Convert DTO to JSON string
        String jsonString = objectMapper.writeValueAsString(longAnswerEvaluationDTO);

        // Here you would save jsonString to your database (not shown)
        // For example: question.setAutoEvaluationJson(jsonString);

        return jsonString; // Return the JSON string for confirmation or further processing
    }

    public String setOptionsJson(OptionsJsonDto optionsJsonDto) throws JsonProcessingException {
        String jsonString = objectMapper.writeValueAsString(optionsJsonDto);

        // Here you would save jsonString to your database (not shown)
        // For example: question.setAutoEvaluationJson(jsonString);

        return jsonString;
    }

    // Method to get evaluation JSON as DTO based on question type
    public MCQEvaluationDTO getEvaluationJson(String jsonString) throws JsonProcessingException {
        // Deserialize JSON string to DTO
        return objectMapper.readValue(jsonString, MCQEvaluationDTO.class);
    }

    public Double RoundOff(Number decimals, String value) {
        // int decimalPlaces = decimals.intValue();
        return Double.parseDouble(value);
        // double rawValue = Double.parseDouble(value);
        // return rawValue // Returns rounded value with correct decimal places
    }

}
