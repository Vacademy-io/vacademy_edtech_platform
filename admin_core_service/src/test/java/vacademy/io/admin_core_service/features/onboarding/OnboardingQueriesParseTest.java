package vacademy.io.admin_core_service.features.onboarding;

import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import vacademy.io.admin_core_service.features.onboarding.documents.OnboardingStepDocument;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingFlow;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingFlowRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** A typo in a repository query stops the whole service from starting, so parse them all here. */
class OnboardingQueriesParseTest {

    @Test
    void everyRepositoryQueryParsesAgainstTheEntities() {
        var registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false")
                .applySetting("hibernate.hbm2ddl.auto", "none")
                .build();
        int parsed = 0;
        try (SessionFactory sf = new MetadataSources(registry)
                .addAnnotatedClass(OnboardingFlow.class).addAnnotatedClass(OnboardingStep.class)
                .addAnnotatedClass(OnboardingInstance.class).addAnnotatedClass(OnboardingStepInstance.class)
                .addAnnotatedClass(OnboardingStepDocument.class)
                .buildMetadata().buildSessionFactory();
             var session = sf.openSession()) {
            for (Class<?> repo : List.of(OnboardingFlowRepository.class, OnboardingInstanceRepository.class,
                    OnboardingStepInstanceRepository.class)) {
                for (Method m : repo.getDeclaredMethods()) {
                    Query q = m.getAnnotation(Query.class);
                    if (q == null || q.nativeQuery()) continue;
                    if (m.isAnnotationPresent(Modifying.class)) {
                        session.createMutationQuery(q.value());
                    } else {
                        session.createSelectionQuery(q.value(), Object.class);
                    }
                    parsed++;
                }
            }
        }
        assertTrue(parsed >= 11, "expected the onboarding queries to be found, parsed " + parsed);
    }
}
