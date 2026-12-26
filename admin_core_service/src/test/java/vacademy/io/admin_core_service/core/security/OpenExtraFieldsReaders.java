package vacademy.io.admin_core_service.core.security;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * Test support for the classes that read {@code open.extra-fields.answer}: builds one of them the
 * way the service does, around the objects a test hands in, and sets the value it reads.
 */
public final class OpenExtraFieldsReaders {

    private OpenExtraFieldsReaders() {
    }

    /**
     * A new {@code reader} built by Spring from {@code collaborators}, with {@code answer} as the
     * only {@link OpenExtraFieldsAnswer} there is to hand to it. Nothing else is in the context.
     */
    public static <T> T built(Class<T> reader, OpenExtraFieldsAnswer answer, Object... collaborators) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getBeanFactory().registerSingleton("openExtraFieldsAnswer", answer);
        for (int i = 0; i < collaborators.length; i++) {
            context.getBeanFactory().registerSingleton("collaborator" + i, collaborators[i]);
        }
        context.register(reader);
        context.refresh();
        return context.getBean(reader);
    }

    /** Puts {@code value} where the property puts it when the service starts. */
    public static void set(OpenExtraFieldsAnswer answer, String value) {
        answer.answer = value;
    }
}
