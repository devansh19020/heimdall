package in.devansh.heimdall.gateway.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

import org.springframework.web.util.pattern.PathPattern;

import in.devansh.heimdall.gateway.dto.GatewayRoute;

@Getter
@AllArgsConstructor
public class CompiledRoute {

    private GatewayRoute gatewayRoute;
    private PathPattern pathPattern;
    private String sourcePathPrefix;
}