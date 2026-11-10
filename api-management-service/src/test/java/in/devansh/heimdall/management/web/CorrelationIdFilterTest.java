package in.devansh.heimdall.management.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void keepsWellFormedId() throws Exception {
        String id = UUID.randomUUID().toString();

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(CorrelationIdFilter.HEADER, id);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(CorrelationIdFilter.get(request)).isEqualTo(id);
        assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(id);
    }

    @Test
    void replacesOversizedOrMalformedIds() throws Exception {
        for(String bad : new String[] {"x".repeat(200), "short", "has spaces in it", "<script>alert(1)</script>"}) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader(CorrelationIdFilter.HEADER, bad);
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, new MockFilterChain());

            String used = CorrelationIdFilter.get(request);
            assertThat(used).isNotEqualTo(bad);
            assertThat(UUID.fromString(used)).isNotNull();
            assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(used);
        }
    }

    @Test
    void generatesIdWhenMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(CorrelationIdFilter.get(request)).hasSize(36);
    }
}
