package vacademy.io.assessment_service.features.assessment.repository;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.query.parser.PartTree;
import vacademy.io.assessment_service.features.assessment.entity.AssessmentInstituteMapping;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * The queries of this repository are derived from the names of its methods. A name that does not
 * fit the entity stops the service at its start, so each one is read here as it is read there.
 */
class AssessmentInstituteMappingRepositoryTest {

    @Test
    void everyMethodNameIsAQueryOverFieldsOfTheEntity() {
        Method[] methods = AssessmentInstituteMappingRepository.class.getDeclaredMethods();
        assertThat(methods).isNotEmpty();
        for (Method method : methods) {
            assertThatCode(() -> new PartTree(method.getName(), AssessmentInstituteMapping.class))
                    .as(method.getName()).doesNotThrowAnyException();
        }
    }

    @Test
    void everyMappingOfATestIsReadByTheTestTheOldestFirst() throws Exception {
        Method method = AssessmentInstituteMappingRepository.class
                .getMethod("findByAssessmentIdOrderByCreatedAtAscIdAsc", String.class);
        PartTree query = new PartTree(method.getName(), AssessmentInstituteMapping.class);
        assertThat(query.getParts()).extracting(part -> part.getProperty().toDotPath()).containsExactly("assessment.id");
        assertThat(query.getSort()).isEqualTo(Sort.by("createdAt", "id"));
        assertThat(query.isLimiting()).isFalse();
    }
}
