package in.devansh.heimdall.management.audit;

import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.Order;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import in.devansh.heimdall.management.config.TransactionConfig;
import in.devansh.heimdall.management.exception.ApiException;
import in.devansh.heimdall.management.security.ActiveUserTokenValidator;
import in.devansh.heimdall.management.service.AuditService;
import in.devansh.heimdall.management.web.CorrelationIdFilter;

/**
 * Writes the audit entry for {@link Audited} methods, timing each call.
 *
 * Ordered inside the transaction advice (see TransactionConfig): success is recorded in the
 * operation's transaction. Failure is recorded after that transaction completes, in a new one:
 * writing it while the failed transaction still holds row locks (say, on the organization the
 * audit row references) would deadlock it against itself.
 */
@Aspect
@Component
@Order(TransactionConfig.TRANSACTION_ORDER + 1)
public class AuditAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditAspect.class);

    private final AuditService auditService;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNames = new DefaultParameterNameDiscoverer();
    private final Map<String, Expression> expressions = new ConcurrentHashMap<String, Expression>();

    public AuditAspect(AuditService auditService) {
        this.auditService = auditService;
    }

    @Around("@annotation(audited)")
    public Object audit(ProceedingJoinPoint joinPoint, Audited audited) throws Throwable {
        long startedAt = System.nanoTime();
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();

        Object result;
        try {
            result = joinPoint.proceed();
        }
        catch(Throwable failure) {
            recordFailure(entry(audited, context(joinPoint, method, null), startedAt, AuditEntry.FAILURE,
                    failureDetails(failure)));
            throw failure;
        }

        MethodBasedEvaluationContext context = context(joinPoint, method, result);
        String details = audited.details().isEmpty() ? null : string(audited.details(), context);
        // Inside the operation's transaction: if this write fails, the change rolls back with it.
        auditService.record(entry(audited, context, startedAt, AuditEntry.SUCCESS, details));
        return result;
    }

    private void recordFailure(final AuditEntry entry) {
        if(TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    writeFailure(entry);
                }
            });
        }
        else {
            writeFailure(entry);
        }
    }

    private void writeFailure(AuditEntry entry) {
        try {
            auditService.recordInNewTransaction(entry);
        }
        catch(RuntimeException exception) {
            // Never let auditing replace the operation's own error.
            log.warn("Could not record failed {} on {} {}: {}", entry.getAction(), entry.getResourceType(),
                    entry.getResourceId(), exception.getMessage());
        }
    }

    private AuditEntry entry(Audited audited, MethodBasedEvaluationContext context, long startedAt,
                             String outcome, String details) {
        AuditEntry entry = new AuditEntry();
        entry.setAction(audited.action());
        entry.setResourceType(audited.resourceType());
        String resourceId = string(audited.resourceId(), context);
        entry.setResourceId(resourceId == null ? "-" : resourceId);
        entry.setOrganizationId(audited.organization().isEmpty() ? callerOrganization()
                : toLong(evaluate(audited.organization(), context)));
        String actor = audited.actor().isEmpty() ? null : string(audited.actor(), context);
        entry.setActor(actor == null ? callerName() : actor);
        entry.setCorrelationId(correlationId());
        entry.setDurationMs((System.nanoTime() - startedAt) / 1_000_000);
        entry.setResult(outcome);
        entry.setDetails(details);
        return entry;
    }

    private MethodBasedEvaluationContext context(ProceedingJoinPoint joinPoint, Method method, Object result) {
        MethodBasedEvaluationContext context = new MethodBasedEvaluationContext(joinPoint.getTarget(), method,
                joinPoint.getArgs(), parameterNames);
        context.setVariable("result", result);
        return context;
    }

    private Object evaluate(String expression, MethodBasedEvaluationContext context) {
        try {
            Expression parsed = expressions.computeIfAbsent(expression, parser::parseExpression);
            return parsed.getValue(context);
        }
        catch(RuntimeException exception) {
            log.debug("Audit expression '{}' failed: {}", expression, exception.getMessage());
            return null;
        }
    }

    private String string(String expression, MethodBasedEvaluationContext context) {
        Object value = evaluate(expression, context);
        return value == null ? null : value.toString();
    }

    private static String failureDetails(Throwable failure) {
        // ApiException messages are written for clients; anything else may hold internals.
        if(failure instanceof ApiException) {
            return ((ApiException) failure).getStatus().value() + " " + failure.getMessage();
        }
        return "Unexpected error: " + failure.getClass().getSimpleName();
    }

    private static Long toLong(Object value) {
        return value instanceof Number ? Long.valueOf(((Number) value).longValue()) : null;
    }

    private static Long callerOrganization() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if(authentication instanceof JwtAuthenticationToken) {
            return toLong(((JwtAuthenticationToken) authentication).getToken()
                    .getClaim(ActiveUserTokenValidator.ORGANIZATION_CLAIM));
        }
        return null;
    }

    private static String callerName() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if(authentication == null || authentication instanceof AnonymousAuthenticationToken) {
            return "anonymous";
        }
        return authentication.getName();
    }

    private static String correlationId() {
        if(!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes)) {
            return null;
        }
        HttpServletRequest request = ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes())
                .getRequest();
        // Only the validated ID set by CorrelationIdFilter, never the raw header.
        return CorrelationIdFilter.get(request);
    }
}
