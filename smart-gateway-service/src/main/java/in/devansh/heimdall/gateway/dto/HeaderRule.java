package in.devansh.heimdall.gateway.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class HeaderRule {

    private Long id;
    private String direction;
    private String action;
    private String headerName;
    private String headerValue;
    /** Always false in the gateway's feed; present so the field is recognised. */
    private boolean valueMasked;
}