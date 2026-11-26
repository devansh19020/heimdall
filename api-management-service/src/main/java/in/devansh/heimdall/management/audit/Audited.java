package in.devansh.heimdall.management.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Records a control-plane audit entry for every call of the annotated service method.
 *
 * Expressions are SpEL, evaluated after the call. Method parameters are available by name
 * (#request, #id) and the return value as #result, which is null when the call failed, so
 * expressions used on failure should fall back: {@code #result?.routeId ?: #request.routeId}.
 *
 * A successful call is recorded in the method's own transaction, so the change and its audit
 * entry commit or roll back together. A failed call is recorded as FAILURE, with the error
 * message as details, in a new transaction after the failed one has rolled back.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Audited {

    String action();

    String resourceType();

    /** The audited resource's id. Falls back to "-" when it evaluates to null. */
    String resourceId();

    /**
     * The organization the entry belongs to (tenants see their organization's entries).
     * Empty means the caller's own organization from the token, or none for platform users.
     */
    String organization() default "";

    /** Who acted. Empty means the authenticated user, or "anonymous". */
    String actor() default "";

    /** Details recorded on success. */
    String details() default "";
}
