package in.devansh.heimdall.management.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Collections;

import in.devansh.heimdall.management.dto.requestDto.HeaderRuleRequest;
import in.devansh.heimdall.management.exception.ApiException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HeaderRuleValidatorTest {

    private final HeaderRuleValidator validator = new HeaderRuleValidator();

    @Test
    void acceptsOrdinaryRules() {
        assertThatCode(() -> validator.validate(Collections.singletonList(
                rule("request", "add", "Authorization", "Bearer upstream-key")))).doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(Collections.singletonList(
                rule("RESPONSE", "REMOVE", "Server", null)))).doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(Collections.singletonList(
                rule("REQUEST", "ADD", "X-Tenant-Plan", "gold\tplus")))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({
            "REQUEST, ADD, Host, evil.example.com",
            "REQUEST, ADD, Transfer-Encoding, chunked",
            "REQUEST, REMOVE, Content-Length, ",
            "REQUEST, ADD, X-Forwarded-For, 1.2.3.4",
            "REQUEST, ADD, X-Correlation-ID, fixed",
            "REQUEST, REMOVE, X-Api-Key, ",
            "RESPONSE, REMOVE, X-RateLimit-Remaining, ",
            "RESPONSE, ADD, Retry-After, 0",
            "RESPONSE, ADD, Connection, close",
            "SIDEWAYS, ADD, X-Test, value",
            "REQUEST, REPLACE, X-Test, value",
            "REQUEST, ADD, X-Test, ",
            "REQUEST, ADD, Bad Header, value",
            "REQUEST, ADD, X-Test:, value"
    })
    void rejectsDangerousOrInvalidRules(String direction, String action, String name, String value) {
        assertThatThrownBy(() -> validator.validate(Collections.singletonList(
                rule(direction, action, name, value)))).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsHeaderValuesWithLineBreaks() {
        assertThatThrownBy(() -> validator.validate(Collections.singletonList(
                rule("REQUEST", "ADD", "X-Test", "ok\r\nX-Injected: yes"))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("control characters");
    }

    private HeaderRuleRequest rule(String direction, String action, String name, String value) {
        HeaderRuleRequest rule = new HeaderRuleRequest();
        rule.setDirection(direction);
        rule.setAction(action);
        rule.setHeaderName(name);
        rule.setHeaderValue(value);
        return rule;
    }
}
