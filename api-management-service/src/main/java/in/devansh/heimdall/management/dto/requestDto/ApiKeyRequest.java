package in.devansh.heimdall.management.dto.requestDto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.HashSet;
import java.util.Set;

@Getter
@Setter
public class ApiKeyRequest {

    public static final String SCOPE_PATTERN = "^[a-z0-9][a-z0-9:._-]{0,63}$";

    @NotBlank
    @Size(max = 100)
    private String name;

    @NotNull
    @Size(max = 20)
    private Set<@NotNull @Pattern(regexp = SCOPE_PATTERN,
            message = "must be 1-64 lowercase letters, digits or : . _ -") String> scopes
            = new HashSet<String>();

    /** Days until the key expires. Null means it never expires. */
    @Min(1)
    @Max(3650)
    private Integer expiresInDays;
}
