package in.devansh.heimdall.gateway.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import in.devansh.heimdall.gateway.service.GatewayConfigurationLoader;

/**
 * Reloads routes when API Management reports a configuration change.
 *
 * Every gateway instance has its own consumer group, so each instance receives every event
 * (a shared group would deliver each event to only one instance). Groups start from the
 * latest offset: the startup load already reflects older events.
 */
@Component
public class ConfigurationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(ConfigurationEventConsumer.class);

    private final GatewayConfigurationLoader configurationLoader;

    public ConfigurationEventConsumer(GatewayConfigurationLoader configurationLoader) {
        this.configurationLoader = configurationLoader;
    }

    @KafkaListener(topics = "${gateway.kafka.configuration-topic}",
            groupId = "${gateway.kafka.configuration-group}-${gateway.instance-id}",
            properties = "auto.offset.reset=latest")
    public void configurationChanged(String event) {
        log.info("Gateway configuration change received: {}", event);

        try {
            configurationLoader.refresh();
        }
        catch(RuntimeException exception) {
            // Retrying the same event cannot help; the periodic refresh will catch up.
            log.warn("Configuration reload after event failed, keeping current routes: {}", exception.getMessage());
        }
    }
}
