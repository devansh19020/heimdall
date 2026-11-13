package in.devansh.heimdall.gateway.proxy;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import in.devansh.heimdall.gateway.exception.GatewayException;

/**
 * Reads the client's request body, refusing anything above gateway.proxy.max-request-bytes
 * so one large upload cannot exhaust the gateway's memory.
 *
 * Nothing before this may call request.getParameter(): for form posts that would consume the
 * body (spring.mvc.formcontent.filter.enabled=false keeps Spring from doing so).
 */
@Component
public class RequestBodyReader {

    private final long maxRequestBytes;

    public RequestBodyReader(ProxyProperties properties) {
        this.maxRequestBytes = properties.getMaxRequestBytes();
    }

    public byte[] read(HttpServletRequest request) {
        long declared = request.getContentLengthLong();

        if(declared > maxRequestBytes) {
            throw tooLarge();
        }

        try {
            InputStream input = request.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream(declared > 0 ? (int) declared : 256);
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;

            while((read = input.read(buffer)) != -1) {
                total += read;
                if(total > maxRequestBytes) {
                    throw tooLarge();
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
        catch(IOException exception) {
            throw new GatewayException(HttpStatus.BAD_REQUEST, "The request body could not be read",
                    "MALFORMED_REQUEST", exception);
        }
    }

    private static GatewayException tooLarge() {
        return new GatewayException(HttpStatus.CONTENT_TOO_LARGE, "The request body is too large",
                "REQUEST_TOO_LARGE");
    }
}
