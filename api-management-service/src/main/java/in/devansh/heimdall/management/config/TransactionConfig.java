package in.devansh.heimdall.management.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * Pins the transaction advice's order so that AuditAspect runs inside the transaction: a
 * successful operation's audit entry is written in the same transaction as the change.
 * (Replaces Spring Boot's default @EnableTransactionManagement, which leaves the order unset.)
 */
@Configuration
@EnableTransactionManagement(proxyTargetClass = true, order = TransactionConfig.TRANSACTION_ORDER)
public class TransactionConfig {

    public static final int TRANSACTION_ORDER = Ordered.LOWEST_PRECEDENCE - 100;
}
