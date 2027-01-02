package vacademy.io.assessment_service.features.learner_assessment.scope;

import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.assessment.controller.AdminReattemptRequestController;
import vacademy.io.assessment_service.features.assessment.controller.LearnerReattemptRequestController;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentParticipantsManager;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentReattemptRequestManager;
import vacademy.io.assessment_service.features.assessment_folder.controller.AssessmentFolderController;
import vacademy.io.assessment_service.features.assessment_folder.service.AssessmentFolderService;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerAssessmentController;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerChatInternalController;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;
import vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentGetManager;
import vacademy.io.assessment_service.features.learner_assessment.service.LearnerChatInternalService;
import vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportService;
import vacademy.io.assessment_service.features.learner_assessment.service.StudentAnalysisInternalService;
import vacademy.io.assessment_service.features.open_registration.controller.GetPageDetailsController;
import vacademy.io.assessment_service.features.open_registration.manager.AssessmentPublicPageManager;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The rules of this package are asked by the six learner and staff routes they are about, and by
 * nothing behind them: the internal routes (the learner chat, the student analysis) and the
 * managers and services they share with the routes are built without any of the rules, so no
 * switch changes what they answer. No other class of the service is built with one either: the
 * routes that save and hand in a paper read nothing and write no line for these rules.
 */
class RulesLiveInTheLearnerRoutesTest {

    private static final Set<Class<?>> RULES = Set.of(ParticipantStatusOwn.class, LearnerFolderScope.class,
            LearnerReportListFilter.class, ReattemptRequestParticipant.class, StaffOfInstitute.class, ScopeReads.class,
            ScopeLines.class);

    /** The rules a class is built with: its fields and what its constructors take. */
    private static Set<Class<?>> rulesHeldBy(Class<?> type) {
        Set<Class<?>> held = new HashSet<>();
        for (Field field : type.getDeclaredFields()) {
            held.add(field.getType());
        }
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            held.addAll(List.of(constructor.getParameterTypes()));
        }
        held.retainAll(RULES);
        return held;
    }

    @Test
    void eachRouteAsksItsOwnRule() {
        assertThat(rulesHeldBy(GetPageDetailsController.class)).containsExactly(ParticipantStatusOwn.class);
        assertThat(rulesHeldBy(AssessmentFolderController.class)).containsExactly(LearnerFolderScope.class);
        assertThat(rulesHeldBy(LearnerAssessmentController.class)).containsExactly(LearnerFolderScope.class);
        assertThat(rulesHeldBy(LearnerReportController.class)).containsExactly(LearnerReportListFilter.class);
        assertThat(rulesHeldBy(LearnerReattemptRequestController.class)).containsExactly(ReattemptRequestParticipant.class);
        assertThat(rulesHeldBy(AdminReattemptRequestController.class)).containsExactly(ReattemptRequestParticipant.class);
    }

    @Test
    void theInternalRoutesAndWhatLiesBehindTheRoutesHoldNoRule() {
        for (Class<?> type : List.of(LearnerChatInternalController.class, LearnerChatInternalService.class,
                StudentAnalysisInternalService.class, LearnerAssessmentGetManager.class, LearnerReportService.class,
                AssessmentPublicPageManager.class, AssessmentFolderService.class, AssessmentParticipantsManager.class,
                AssessmentReattemptRequestManager.class)) {
            assertThat(rulesHeldBy(type)).as(type.getSimpleName()).isEmpty();
        }
    }

    /** Every compiled class of the service, read without being initialised. */
    @Test
    void outsideThisPackageOnlyTheSixRouteClassesAreBuiltWithARule() throws Exception {
        Path classes = Path.of(AssessmentFolderController.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String rulesPackage = ScopeLines.class.getPackageName();
        Set<String> holders = new TreeSet<>();
        Set<String> read = new HashSet<>();
        try (Stream<Path> files = Files.walk(classes)) {
            for (Path file : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator) {
                String name = classes.relativize(file).toString().replace(File.separatorChar, '.').replaceAll("\\.class$", "");
                Class<?> type = Class.forName(name, false, getClass().getClassLoader());
                read.add(name);
                if (!type.getPackageName().equals(rulesPackage) && !rulesHeldBy(type).isEmpty()) {
                    holders.add(type.getSimpleName());
                }
            }
        }
        assertThat(read).hasSizeGreaterThan(1000).contains(
                "vacademy.io.assessment_service.features.learner_assessment.controller.StudentAssessmentStatusController",
                "vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentAttemptStatusManager",
                "vacademy.io.assessment_service.features.learner_assessment.manager.LearnerAssessmentManualStatusManager");
        assertThat(holders).containsExactly("AdminReattemptRequestController", "AssessmentFolderController",
                "GetPageDetailsController", "LearnerAssessmentController", "LearnerReattemptRequestController",
                "LearnerReportController");
    }
}
