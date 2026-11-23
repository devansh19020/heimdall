package in.devansh.heimdall.analytics.dto.responsedto;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** How many requests ended with a given gateway outcome and HTTP status. */
@Getter
@AllArgsConstructor
public class OutcomeCountResponse {

    private String outcome;
    private int status;
    private long count;
}
