package vacademy.io.assessment_service.features.open_evaluation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.assessment_service.features.open_evaluation.OpenApiPaths;
import vacademy.io.assessment_service.features.open_evaluation.auth.OpenApiCaller;
import vacademy.io.assessment_service.features.open_evaluation.report.OpenAiReportService;

import java.util.Map;

/**
 * AI reports (spec 7.12): one report per child, the reports of every graded copy of an exam in one
 * call, and one report for the whole class. Starting a report spends the institute's AI credits
 * and needs {@code evaluation:write}; status calls and downloads are free and need
 * {@code evaluation:read}. A start answers {@code 200} when the report already exists and
 * {@code 202} while it is being made.
 */
@RestController
@RequestMapping(OpenApiPaths.BASE)
@Tag(name = "AI reports", description = "AI analysis of each child and of the whole class")
public class OpenAiReportController {

    private final OpenAiReportService reports;

    public OpenAiReportController(OpenAiReportService reports) {
        this.reports = reports;
    }

    // ------------------------------------------------------------------ one child

    @Operation(summary = "Where one child's AI report is: not_generated, generating, ready or failed")
    @GetMapping("/submissions/{submissionId}/ai-report")
    @PreAuthorize("@apiScopes.has('evaluation:read')")
    public ResponseEntity<Map<String, Object>> studentStatus(@PathVariable String submissionId) {
        return json(HttpStatus.OK, reports.studentStatus(OpenApiCaller.require(), submissionId));
    }

    @Operation(summary = "Start one child's AI report (uses AI credits); poll the status until ready")
    @PostMapping("/submissions/{submissionId}/ai-report")
    @PreAuthorize("@apiScopes.has('evaluation:write')")
    public ResponseEntity<Map<String, Object>> studentStart(@PathVariable String submissionId) {
        OpenAiReportService.Result r = reports.startStudent(OpenApiCaller.require(), submissionId);
        return json(r.running() ? HttpStatus.ACCEPTED : HttpStatus.OK, r.body());
    }

    @Operation(summary = "Download one child's AI report as a PDF (free; 409 ai_report_not_ready until it is ready)")
    @GetMapping("/submissions/{submissionId}/ai-report/pdf")
    @PreAuthorize("@apiScopes.has('evaluation:read')")
    public ResponseEntity<byte[]> studentPdf(@PathVariable String submissionId) {
        return pdf(reports.studentPdf(OpenApiCaller.require(), submissionId), "ai-report-" + submissionId + ".pdf");
    }

    // ------------------------------------------------------------------ every child of an exam

    @Operation(summary = "How many copies are graded, how many children's AI reports are made, and the class report state")
    @GetMapping("/exams/{examId}/ai-reports")
    @PreAuthorize("@apiScopes.has('evaluation:read')")
    public ResponseEntity<Map<String, Object>> examStatus(@PathVariable String examId) {
        return json(HttpStatus.OK, reports.examStatus(OpenApiCaller.require(), examId));
    }

    @Operation(summary = "Start the AI reports of every graded copy that has none (uses AI credits; each copy once)")
    @PostMapping("/exams/{examId}/ai-reports")
    @PreAuthorize("@apiScopes.has('evaluation:write')")
    public ResponseEntity<Map<String, Object>> startAllStudents(@PathVariable String examId) {
        return json(HttpStatus.ACCEPTED, reports.startAllStudents(OpenApiCaller.require(), examId));
    }

    // ------------------------------------------------------------------ the whole class

    @Operation(summary = "The class AI report: state, price and balance")
    @GetMapping("/exams/{examId}/class-ai-report")
    @PreAuthorize("@apiScopes.has('evaluation:read')")
    public ResponseEntity<Map<String, Object>> classStatus(@PathVariable String examId) {
        return json(HttpStatus.OK, reports.classStatus(OpenApiCaller.require(), examId));
    }

    @Operation(summary = "Start the class AI report (uses AI credits once; later downloads are free); "
            + "regenerate=true is a deliberate paid refresh")
    @PostMapping("/exams/{examId}/class-ai-report")
    @PreAuthorize("@apiScopes.has('evaluation:write')")
    public ResponseEntity<Map<String, Object>> classStart(@PathVariable String examId,
            @RequestParam(value = "regenerate", required = false, defaultValue = "false") boolean regenerate) {
        OpenAiReportService.Result r = reports.startClass(OpenApiCaller.require(), examId, regenerate);
        return json(r.running() ? HttpStatus.ACCEPTED : HttpStatus.OK, r.body());
    }

    @Operation(summary = "Download the class AI report as a PDF (free; 409 ai_report_not_ready until it is ready)")
    @GetMapping("/exams/{examId}/class-ai-report/pdf")
    @PreAuthorize("@apiScopes.has('evaluation:read')")
    public ResponseEntity<byte[]> classPdf(@PathVariable String examId) {
        return pdf(reports.classPdf(OpenApiCaller.require(), examId), "class-ai-report-" + examId + ".pdf");
    }

    // ------------------------------------------------------------------ helpers

    private static ResponseEntity<Map<String, Object>> json(HttpStatus status, Map<String, Object> body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseEntity<byte[]> pdf(byte[] bytes, String filename) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename).build().toString())
                .body(bytes);
    }
}
