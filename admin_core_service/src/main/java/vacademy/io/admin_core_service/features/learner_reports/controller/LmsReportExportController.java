package vacademy.io.admin_core_service.features.learner_reports.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.features.learner_reports.dto.ReportFilterDTO;
import vacademy.io.admin_core_service.features.learner_reports.service.LmsReportExportService;
import vacademy.io.common.auth.model.CustomUserDetails;

@RestController
@RequestMapping("/admin-core-service/learner-management/export")
public class LmsReportExportController {

    @Autowired
    private LmsReportExportService lmsReportExportService;

    /** Report exports are for institute staff. */
    @Autowired
    private vacademy.io.admin_core_service.core.security.StaffRouteGuard staffRouteGuard;

    @PostMapping("/batch-report")
    public ResponseEntity<byte[]> getLearnerProgressReport(@RequestBody ReportFilterDTO filterDTO,
                                                           @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSession("reportExports.batch", userDetails,
                filterDTO == null ? null : filterDTO.getPackageSessionId());
        byte[] pdfBytes = lmsReportExportService.generateLmsReport(filterDTO, userDetails);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.builder("attachment")
                .filename("Progress_Report.pdf")
                .build());
        headers.setContentLength(pdfBytes.length);

        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }


    @PostMapping(value = "/learner-report", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadLearnerReport(@RequestBody ReportFilterDTO reportFilterDTO,
                                                        @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSession("reportExports.learner", userDetails,
                reportFilterDTO == null ? null : reportFilterDTO.getPackageSessionId());
        byte[] pdfBytes = lmsReportExportService.generateLearnerReport(reportFilterDTO, userDetails);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition
                .builder("attachment")
                .filename("Learner_Report.pdf")
                .build());

        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }

    /**
     * Exports Subject-wise Progress Report as PDF.
     * - If payload has only package_session_id: returns Batch Subject-wise Progress.
     * - If payload has package_session_id AND user_id: returns full learner Subject-wise Progress with all columns.
     */
    @PostMapping(value = "/learner-subject-wise-report", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadSubjectWiseProgress(@RequestBody ReportFilterDTO reportFilterDTO,
                                                              @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSession("reportExports.learnerSubjectWise", userDetails,
                reportFilterDTO == null ? null : reportFilterDTO.getPackageSessionId());
        byte[] pdfBytes;
        String filename;
        if (reportFilterDTO.getUserId() != null && !reportFilterDTO.getUserId().isBlank()) {
            pdfBytes = lmsReportExportService.generateLearnerSubjectWiseProgressReportFull(reportFilterDTO, userDetails);
            filename = "Subject_Wise_Progress_Report.pdf";
        } else {
            pdfBytes = lmsReportExportService.generateSubjectWiseLearnerProgressReport(reportFilterDTO, userDetails);
            filename = "Batch_Subject_Wise_Progress.pdf";
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition
                .builder("attachment")
                .filename(filename)
                .build());

        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }

    @PostMapping(value = "/learner-module-progress-report", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadSubjectWiseProgress(@RequestParam String userId,
                                                              @RequestParam String moduleId,
                                                              @RequestParam String packageSessionId,
                                                              @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSession("reportExports.learnerModule", userDetails, packageSessionId);
        byte[] pdfBytes = lmsReportExportService.generateModuleProgressReport(moduleId, userId, packageSessionId, userDetails);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition
                .builder("attachment")
                .filename("Learner_Report.pdf")
                .build());

        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }

    @PostMapping(value = "/chapter-wise-batch-report", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadChapterWiseBatchReport(@RequestBody ReportFilterDTO reportFilterDTO,
                                                                 @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSession("reportExports.chapterWiseBatch", userDetails,
                reportFilterDTO == null ? null : reportFilterDTO.getPackageSessionId());
        byte[] pdfBytes = lmsReportExportService.generateChapterWiseBatchReport(reportFilterDTO, userDetails);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition
                .builder("attachment")
                .filename("Chapter_Wise_Batch_Report.pdf")
                .build());

        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }

    @PostMapping(value = "/chapter-wise-learners-report", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadChapterWiseLearnersReport(@RequestBody ReportFilterDTO reportFilterDTO,
                                                                    @RequestAttribute("user") CustomUserDetails userDetails) {
        staffRouteGuard.staffOfPackageSession("reportExports.chapterWiseLearners", userDetails,
                reportFilterDTO == null ? null : reportFilterDTO.getPackageSessionId());
        // Reuse the existing module-wise learner report generator which already builds
        // the "Module Detail Report" PDF matching the desired layout.
        byte[] pdfBytes = lmsReportExportService.generateModuleProgressReport(
                reportFilterDTO.getModuleId(),
                reportFilterDTO.getUserId(),
                reportFilterDTO.getPackageSessionId(),
                userDetails
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition
                .builder("attachment")
                .filename("Module_Detail_Report.pdf")
                .build());

        return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
    }

}
