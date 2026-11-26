package in.devansh.heimdall.management.dto.responseDto;

import in.devansh.heimdall.management.entity.RouteHeaderRule;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * A header rule as tenants see it. REQUEST/ADD values are where upstream credentials go, so
 * they are never shown back (headerValue null, valueMasked true), not even in version history.
 * Only the gateway's feed carries them. On update, such a rule sent without a value keeps its
 * current one.
 */
@Getter
@AllArgsConstructor
public class HeaderRuleResponse {

    private Long id;
    private String direction;
    private String action;
    private String headerName;
    private String headerValue;
    private boolean valueMasked;

    public static HeaderRuleResponse from(RouteHeaderRule rule) {
        if(isHidden(rule.getDirection(), rule.getAction())) {
            return new HeaderRuleResponse(rule.getId(), rule.getDirection(), rule.getAction(),
                    rule.getHeaderName(), null, true);
        }
        return unmasked(rule);
    }

    /** With the real value: for the gateway only. */
    public static HeaderRuleResponse unmasked(RouteHeaderRule rule) {
        return new HeaderRuleResponse(rule.getId(), rule.getDirection(), rule.getAction(),
                rule.getHeaderName(), rule.getHeaderValue(), false);
    }

    public static boolean isHidden(String direction, String action) {
        return "REQUEST".equalsIgnoreCase(direction) && "ADD".equalsIgnoreCase(action);
    }
}
