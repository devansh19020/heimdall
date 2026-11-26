package db.migration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class V6MaskHeaderValuesTest {

    @Test
    void removesRequestAddValuesOnly() {
        String snapshot = "{\"routeId\":\"r\",\"headerRules\":[" +
                "{\"direction\":\"REQUEST\",\"action\":\"ADD\",\"headerName\":\"X-Key\",\"headerValue\":\"secret\"}," +
                "{\"direction\":\"RESPONSE\",\"action\":\"ADD\",\"headerName\":\"X-By\",\"headerValue\":\"heimdall\"}," +
                "{\"direction\":\"REQUEST\",\"action\":\"REMOVE\",\"headerName\":\"Cookie\",\"headerValue\":null}]}";

        String masked = V6__mask_header_values_in_route_snapshots.mask(snapshot);

        assertThat(masked).doesNotContain("secret").contains("heimdall").contains("\"valueMasked\":true")
                .contains("\"routeId\":\"r\"");
    }

    @Test
    void leavesSnapshotsWithNothingToHideUnchanged() {
        assertThat(V6__mask_header_values_in_route_snapshots.mask("{\"headerRules\":[]}")).isNull();
        assertThat(V6__mask_header_values_in_route_snapshots.mask("{\"routeId\":\"r\"}")).isNull();
        assertThat(V6__mask_header_values_in_route_snapshots.mask("not json")).isNull();
        // Already masked.
        assertThat(V6__mask_header_values_in_route_snapshots.mask("{\"headerRules\":[{\"direction\":\"REQUEST\"," +
                "\"action\":\"ADD\",\"headerName\":\"X\",\"headerValue\":null,\"valueMasked\":true}]}")).isNull();
    }
}
