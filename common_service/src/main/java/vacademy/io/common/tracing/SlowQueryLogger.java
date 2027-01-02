package vacademy.io.common.tracing;

import io.sentry.Breadcrumb;
import io.sentry.Sentry;
import io.sentry.SentryLevel;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.common.exceptions.ConflictException;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.exceptions.UserNotFoundException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.health.service.SlowQueryRegistry;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Aspect that automatically logs slow database queries from Spring Data JPA
 * repositories.
 * 
 * This intercepts all methods in Repository classes and logs timing
 * information.
 * Slow queries are logged as warnings and sent to Sentry for analysis.
 * 
 * Can be disabled via:
 * - vacademy.tracing.enabled=false (master toggle)
 * - vacademy.tracing.slow-query-logger-enabled=false (individual toggle)
 * 
 * Enable by adding @EnableAspectJAutoProxy to your Spring configuration.
 */
@Aspect
@Component
@Slf4j
public class SlowQueryLogger {

    /**
     * Names whose values are never printed: PINs, PAN fields, secrets, passwords, tokens, one-time
     * codes, sign-in challenges, keys and signatures.
     */
    private static final String SECRET_NAME = "\\w*(?:secret|password|passwd|token|otp|challenge|credential"
            + "|api_?key|authorization|cookie|signature)\\w*"
            + "|(?:raw|typed|entered|presented)_?(?:pin|code|key)|pin|pan(?:encrypted|hash)?"
            + "|\\w*(?:verification|recovery|login|sign_?in|auth|pairing|handoff|one_?time)_?code"
            + "|google_?key|auth_?header|jwt";

    /** An argument also counts with these names; in an error text they mean other things ("code":"E17"). */
    private static final String SENSITIVE_NAME = "(?:" + SECRET_NAME + "|code|ticket)";

    /** A parameter with such a name. */
    private static final Pattern SENSITIVE_PARAM = Pattern.compile("(?i)" + SENSITIVE_NAME);

    /** {@code name=} or {@code "name":} with such a name, inside an argument's own text. */
    private static final Pattern SENSITIVE_FIELD = Pattern.compile(
            "(?i)(?<!\\w)" + SENSITIVE_NAME + "\"?\\s*[=:]\\s*");

    /**
     * Names of what a person wrote: a chat reply, a mail body, a caption, a note ({@code text}, {@code messageBody},
     * {@code reply_text}). {@code messageId}, {@code contentType} or {@code context} are not such names, and the text of
     * an error prints as before.
     */
    private static final String WRITTEN_NAME = "(?!error|failure|rejection)(?:"
            + "(?:\\w*_)?(?:text|body|html|caption|content|message|notes?|comments?|remarks?|feedback|reply|transcript|prompt|answers?)"
            + "|\\w+(?:Text|Body|Html|Caption|Content|Message|Notes?|Comments?|Remarks?|Feedback|Reply|Transcript|Prompt|Answers?))";

    /** A parameter with such a name: only the length of its text is printed. */
    private static final Pattern WRITTEN_PARAM = Pattern.compile(WRITTEN_NAME);

    /** A field with such a name inside an argument's own text. */
    private static final Pattern WRITTEN_FIELD = Pattern.compile("(?<!\\w)" + WRITTEN_NAME + "\"?\\s*[=:]\\s*");

    /** The word itself in a sentence, with what follows it: "your password is ...", "Pwd - ...", "*Password*: ...". */
    private static final Pattern PASSWORD_IN_WORDS = Pattern.compile(
            "(?i)(?<![a-z0-9])(?:pass ?word|passwd|pwd)(?![a-z0-9])[*_~]*(?:\\s*[:=]|\\s)[\\s*_~]*(?=[^\\s*_~])");

    /** The same inside an error text, where a plain colon is part of a sentence ("Could not send the OTP: ..."). */
    private static final Pattern SECRET_IN_ERROR = Pattern.compile(
            "(?i)(?<!\\w)(?:" + SECRET_NAME + ")(?:\"\\s*:|\\s*=)\\s*");

    /** Databases quote values in their error text: the row, the key, the values of a batch. */
    private static final Pattern QUOTED_ROW = Pattern.compile("(?s)\\s*\\bDetail: .*");
    private static final Pattern BATCH_VALUES = Pattern.compile("(?s)(Batch entry \\d+) .*?( was aborted)");

    private static final int MAX_ERROR_TEXT = 300;

    @Autowired
    private TracingProperties tracingProperties;

    @Autowired
    private SlowQueryRegistry slowQueryRegistry;

    /**
     * Intercept all Repository methods (Spring Data JPA) in vacademy.io packages
     * only
     */
    @Around("execution(* vacademy.io..*..*Repository.*(..))")
    public Object logRepositoryMethods(ProceedingJoinPoint joinPoint) throws Throwable {
        if (!tracingProperties.isSlowQueryLoggerEffectivelyEnabled()) {
            return joinPoint.proceed();
        }
        return logMethodExecution(joinPoint, "repository");
    }

    /**
     * Intercept all methods in Service classes in vacademy.io packages only
     * Excludes Spring framework services to prevent conflicts
     */
    @Around("execution(* vacademy.io..*..*Service.*(..))")
    public Object logServiceMethods(ProceedingJoinPoint joinPoint) throws Throwable {
        if (!tracingProperties.isSlowQueryLoggerEffectivelyEnabled()) {
            return joinPoint.proceed();
        }
        return logMethodExecution(joinPoint, "service");
    }

    /**
     * Intercept all methods in Manager classes in vacademy.io packages only
     * Excludes Spring framework managers (like AuthorizationManager) to prevent
     * conflicts
     */
    @Around("execution(* vacademy.io..*..*Manager.*(..))")
    public Object logManagerMethods(ProceedingJoinPoint joinPoint) throws Throwable {
        if (!tracingProperties.isSlowQueryLoggerEffectivelyEnabled()) {
            return joinPoint.proceed();
        }
        return logMethodExecution(joinPoint, "manager");
    }

    /**
     * Common method execution logging logic
     */
    private Object logMethodExecution(ProceedingJoinPoint joinPoint, String type) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        String className = signature.getDeclaringType().getSimpleName();
        String methodName = signature.getName();
        String fullMethodName = className + "." + methodName;

        long startTime = System.nanoTime();

        try {
            // Execute the actual method
            Object result = joinPoint.proceed();

            // Calculate duration
            long durationNanos = System.nanoTime() - startTime;
            long durationMs = TimeUnit.NANOSECONDS.toMillis(durationNanos);

            // Log if slow
            logIfSlow(fullMethodName, type, durationMs, joinPoint.getArgs(), signature, null);

            return result;

        } catch (Throwable throwable) {
            // Calculate duration even for errors
            long durationNanos = System.nanoTime() - startTime;
            long durationMs = TimeUnit.NANOSECONDS.toMillis(durationNanos);

            // Log the error with timing
            logIfSlow(fullMethodName, type, durationMs, joinPoint.getArgs(), signature, throwable);

            throw throwable;
        }
    }

    /**
     * Log method execution if it exceeded the slow threshold
     */
    private void logIfSlow(String methodName, String type, long durationMs, Object[] args,
            MethodSignature signature, Throwable thrown) {
        // A deliberate 4xx is the method doing its job -- rejecting a request the rules forbid --
        // not a failure. Treating it as one made every business rule (chat's CHAT_DISABLED for an
        // institute that never enabled chat, a missing required field, a 404) an ERROR log, and
        // error logs become Sentry issues. Drop it back to the normal path so it is still reported
        // when SLOW, never as an error. RequestTracingFilter already applies this rule to statuses.
        Throwable error = isExpectedClientError(thrown) ? null : thrown;

        if (durationMs < tracingProperties.getSlowQueryThresholdMs() && error == null) {
            return;
        }

        String argsString = formatArgs(args, parameterNames(signature));

        if (error != null) {
            String errorText = errorText(error);
            log.error("❌ {} [{}] FAILED after {}ms | Args: {} | Error: {}",
                    type.toUpperCase(), methodName, durationMs, argsString, errorText);
            addSentryBreadcrumb(methodName, type, durationMs, true, errorText);
            // Served by the health page: the kind of error is enough there.
            slowQueryRegistry.record(methodName, type, durationMs, "error", error.getClass().getSimpleName());

        } else if (durationMs >= tracingProperties.getCriticalQueryThresholdMs()) {
            log.error("🔴 CRITICAL SLOW {} [{}] took {}ms | Args: {}",
                    type.toUpperCase(), methodName, durationMs, argsString);
            addSentryBreadcrumb(methodName, type, durationMs, false, null);
            captureSlowMethodEvent(methodName, type, durationMs, argsString, "critical");
            slowQueryRegistry.record(methodName, type, durationMs, "critical", null);

        } else if (durationMs >= tracingProperties.getSlowQueryThresholdMs()) {
            log.warn("🟡 SLOW {} [{}] took {}ms | Args: {}",
                    type.toUpperCase(), methodName, durationMs, argsString);
            addSentryBreadcrumb(methodName, type, durationMs, false, null);
            captureSlowMethodEvent(methodName, type, durationMs, argsString, "warning");
            slowQueryRegistry.record(methodName, type, durationMs, "warning", null);
        }
    }

    /**
     * Is this throwable a business rejection the endpoint chose to return (a 4xx), rather than
     * something that went wrong? Covers the four ways this codebase declares one: a
     * {@link ResponseStatusException}, a {@link VacademyException} carrying its own status, one of
     * the shared exceptions GlobalExceptionHandler maps to a fixed 4xx, and a custom exception
     * annotated {@code @ResponseStatus}. 5xx keeps its error treatment in every case -- including
     * EnrollmentConflictException, which deliberately keeps VacademyException's 510.
     */
    private boolean isExpectedClientError(Throwable error) {
        if (error == null) {
            return false;
        }
        if (error instanceof ResponseStatusException rse) {
            return rse.getStatusCode().is4xxClientError();
        }
        if (error instanceof VacademyException ve) {
            return ve.getStatus() != null && ve.getStatus().is4xxClientError();
        }
        if (error instanceof UserNotFoundException
                || error instanceof AuthenticationException // wrong password / unknown user / bad OTP
                || error instanceof ResourceNotFoundException
                || error instanceof ForbiddenException
                || error instanceof ConflictException
                || error instanceof InvalidRequestException) {
            return true;
        }
        ResponseStatus annotation = AnnotatedElementUtils.findMergedAnnotation(error.getClass(), ResponseStatus.class);
        return annotation != null && annotation.value().is4xxClientError();
    }

    /** Parameter names of the intercepted method, or null when the class file does not carry them. */
    private static String[] parameterNames(MethodSignature signature) {
        try {
            return signature == null ? null : signature.getParameterNames();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Format method arguments for logging (truncated to avoid huge logs). An argument whose
     * parameter name is sensitive is shown as "***", a text somebody wrote by its length; an object
     * is cut at its first field of either kind.
     */
    String formatArgs(Object[] args, String[] names) {
        if (args == null || args.length == 0) {
            return "[]";
        }

        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < args.length; i++) {
            if (i > 0)
                sb.append(", ");
            String name = names != null && i < names.length && names[i] != null ? names[i] : "";
            if (SENSITIVE_PARAM.matcher(name).matches()) {
                sb.append("\"***\"");
            } else if (args[i] instanceof CharSequence text && WRITTEN_PARAM.matcher(name).matches()) {
                sb.append("(").append(text.length()).append(" characters)");
            } else {
                sb.append(formatArg(args[i]));
            }

            // Limit total length
            if (sb.length() > 200) {
                sb.append("...(truncated)");
                break;
            }
        }
        sb.append("]");
        return sb.toString();
    }

    /**
     * Format a single argument, truncating if necessary
     */
    String formatArg(Object arg) {
        if (arg == null)
            return "null";

        String str;
        if (arg instanceof String && looksLikeSecret((String) arg)) {
            str = "\"***\"";
        } else if (arg instanceof String) {
            str = "\"" + arg + "\"";
        } else if (arg.getClass().isArray()) {
            // Primitive arrays (byte[], int[]...) cannot be cast to Object[] —
            // doing so threw ClassCastException from inside the aspect's error
            // path, REPLACING the intercepted method's real exception. Print a
            // compact descriptor instead of the contents.
            if (arg.getClass().getComponentType().isPrimitive()) {
                str = arg.getClass().getComponentType().getSimpleName()
                        + "[](length=" + java.lang.reflect.Array.getLength(arg) + ")";
            } else {
                str = textOf(Arrays.asList((Object[]) arg));
            }
        } else if (arg instanceof java.util.Collection) {
            java.util.Collection<?> col = (java.util.Collection<?>) arg;
            str = "Collection(size=" + col.size() + ")";
        } else if (arg instanceof java.util.Map) {
            // Maps often carry credentials (e.g. a payment gateway's key id + secret). The
            // truncation below keeps the first ~47 characters, and map order is not fixed, so
            // a secret could be printed (and sent to Sentry). Never print map contents.
            str = "Map(size=" + ((java.util.Map<?, ?>) arg).size() + ")";
        } else {
            str = textOf(arg);
        }

        // Truncate long values
        str = str.length() > 50 ? str.substring(0, 47) + "..." : str;
        return cutAt(PASSWORD_IN_WORDS, cutAt(WRITTEN_FIELD, cutAt(SENSITIVE_FIELD, str)));
    }

    /**
     * An argument's own text, or its class name when it cannot print itself: a detached entity
     * throws on its lazy fields, and logging a call must never fail the call.
     */
    private static String textOf(Object arg) {
        try {
            return String.valueOf(arg);
        } catch (RuntimeException e) {
            return arg.getClass().getSimpleName();
        }
    }

    /**
     * An object prints its fields ({@code LoginRequest(userName=a, password=b)}), so its text is cut
     * at the first sensitive one. Everything after the name goes, not just the value: a value may
     * itself hold a comma or a bracket. Only called on text that was already shortened.
     */
    private static String cutAt(Pattern sensitive, String text) {
        Matcher field = sensitive.matcher(text);
        return field.find() ? text.substring(0, field.end()) + "***" : text;
    }

    /** What an exception says, without the values a database quotes in it, and not longer than a line. */
    static String errorText(Throwable error) {
        String kind = error.getClass().getSimpleName();
        String text = error.getMessage();
        if (text == null || text.isBlank()) {
            return kind;
        }
        text = QUOTED_ROW.matcher(BATCH_VALUES.matcher(text).replaceAll("$1$2")).replaceFirst("");
        text = text.length() > MAX_ERROR_TEXT ? text.substring(0, MAX_ERROR_TEXT - 3) + "..." : text;
        return kind + ": " + cutAt(SECRET_IN_ERROR, text);
    }

    /** Key, secret and token shapes that must never reach a log line. */
    static boolean looksLikeSecret(String s) {
        String v = s.trim();
        return v.startsWith("rzp_live_") || v.startsWith("rzp_test_") || v.startsWith("sk-") || v.startsWith("sk_live_")
                || v.startsWith("sk_test_") || v.startsWith("Bearer ")
                || v.startsWith("vak_") // institute API keys
                || v.startsWith("eyJ") // signed tokens
                || v.startsWith("cfc1:"); // commerce field-cipher values
    }

    /**
     * Add a breadcrumb to Sentry for slow method execution
     */
    private void addSentryBreadcrumb(String methodName, String type, long durationMs, boolean isError,
            String errorMessage) {
        try {
            Breadcrumb breadcrumb = new Breadcrumb();
            breadcrumb.setCategory(type + ".slow");
            breadcrumb.setMessage(methodName + " took " + durationMs + "ms");
            breadcrumb.setData("method", methodName);
            breadcrumb.setData("duration_ms", durationMs);
            breadcrumb.setData("type", type);

            if (isError) {
                breadcrumb.setLevel(SentryLevel.ERROR);
                breadcrumb.setData("error", errorMessage);
            } else if (durationMs >= tracingProperties.getCriticalQueryThresholdMs()) {
                breadcrumb.setLevel(SentryLevel.ERROR);
            } else {
                breadcrumb.setLevel(SentryLevel.WARNING);
            }

            Sentry.addBreadcrumb(breadcrumb);
        } catch (Exception e) {
            // Silently ignore Sentry errors
        }
    }

    /**
     * Capture slow method as a Sentry event for alerting
     */
    private void captureSlowMethodEvent(String methodName, String type, long durationMs, String args, String severity) {
        try {
            Sentry.configureScope(scope -> {
                scope.setTag("slow_" + type, "true");
                scope.setTag("slow_" + type + "_severity", severity);
                scope.setExtra(type + "_duration_ms", String.valueOf(durationMs));
                scope.setExtra(type + "_method", methodName);
                scope.setExtra(type + "_args", args);
            });
        } catch (Exception e) {
            // Silently ignore
        }
    }
}