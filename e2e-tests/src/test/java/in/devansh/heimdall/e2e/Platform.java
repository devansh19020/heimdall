package in.devansh.heimdall.e2e;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.output.Slf4jLogConsumer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import org.slf4j.LoggerFactory;

import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;

/**
 * The whole platform on one Docker network, as compose runs it: MySQL, Redis, Kafka and MongoDB
 * (same images as compose.yaml), an echo server as the tenant's backend, and the three service
 * images under test. Started once and shared by every test class; Ryuk removes it all at the end.
 *
 * The images must exist locally: build them with `docker compose --profile app build`.
 */
final class Platform {

    static final String PLATFORM_ADMIN_PASSWORD = "e2e-platform-admin-password";
    static final String GATEWAY_PASSWORD = "e2e-gateway-service-password";

    private static final String REDIS_PASSWORD = "e2e-redis-password";
    private static final String DB_PASSWORD = "e2e-db-password";
    private static final String MONGO_PASSWORD = "e2e-mongo-password";

    static final Network NETWORK = Network.newNetwork();

    static final GenericContainer<?> MYSQL = new GenericContainer<>(DockerImageName.parse("mysql:8.4"))
            .withNetwork(NETWORK).withNetworkAliases("mysql")
            .withEnv("MYSQL_ROOT_PASSWORD", DB_PASSWORD)
            .withEnv("MYSQL_DATABASE", "heimdall_management")
            .withEnv("MYSQL_USER", "heimdall")
            .withEnv("MYSQL_PASSWORD", DB_PASSWORD)
            // The entrypoint starts MySQL twice (init, then for real); the second one listens on 3306.
            .waitingFor(Wait.forLogMessage(".*ready for connections.*port: 3306.*", 1)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8-alpine"))
            .withNetwork(NETWORK).withNetworkAliases("redis")
            .withCommand("redis-server", "--requirepass", REDIS_PASSWORD)
            .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1));

    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:4.4.0"))
            .withNetwork(NETWORK).withNetworkAliases("kafka")
            .withListener("kafka:19092");

    static final GenericContainer<?> MONGO = new GenericContainer<>(DockerImageName.parse("mongo:7"))
            .withNetwork(NETWORK).withNetworkAliases("mongo")
            .withEnv("MONGO_INITDB_ROOT_USERNAME", "root")
            .withEnv("MONGO_INITDB_ROOT_PASSWORD", MONGO_PASSWORD)
            .waitingFor(Wait.forLogMessage(".*Waiting for connections.*", 2)
                    .withStartupTimeout(Duration.ofMinutes(2)));

    /** The tenant's backend: echoes each request back as JSON. */
    static final GenericContainer<?> TARGET = new GenericContainer<>(DockerImageName.parse("mendhak/http-https-echo:39"))
            .withNetwork(NETWORK).withNetworkAliases("target")
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/").forPort(8080));

    static final GenericContainer<?> MANAGEMENT = service("api-management-service", "management", 8081, 9081)
            .withEnv("GATEKEEPER_JWT_PRIVATE_KEY", generatePrivateKey())
            .withEnv("GATEKEEPER_PLATFORM_ADMIN_PASSWORD", PLATFORM_ADMIN_PASSWORD)
            .withEnv("GATEKEEPER_GATEWAY_PASSWORD", GATEWAY_PASSWORD)
            .withEnv("GATEKEEPER_DB_URL", "jdbc:mysql://mysql:3306/heimdall_management")
            .withEnv("GATEKEEPER_DB_USERNAME", "heimdall")
            .withEnv("GATEKEEPER_DB_PASSWORD", DB_PASSWORD)
            .withEnv("GATEKEEPER_REDIS_HOST", "redis")
            .withEnv("GATEKEEPER_REDIS_PASSWORD", REDIS_PASSWORD)
            .withEnv("GATEKEEPER_KAFKA_SERVERS", "kafka:19092")
            .withEnv("GATEKEEPER_TARGET_ALLOWED_HOSTS", "target:8080")
            .dependsOn(MYSQL, REDIS, KAFKA);

    static final GenericContainer<?> GATEWAY = service("smart-gateway-service", "gateway", 8080, 9080)
            .withEnv("GATEKEEPER_GATEWAY_PASSWORD", GATEWAY_PASSWORD)
            .withEnv("GATEKEEPER_MANAGEMENT_URL", "http://management:8081")
            .withEnv("GATEKEEPER_REDIS_HOST", "redis")
            .withEnv("GATEKEEPER_REDIS_PASSWORD", REDIS_PASSWORD)
            .withEnv("GATEKEEPER_KAFKA_SERVERS", "kafka:19092")
            .withEnv("GATEKEEPER_TARGET_ALLOWED_HOSTS", "target:8080")
            .dependsOn(MANAGEMENT, TARGET);

    static final GenericContainer<?> ANALYTICS = service("analytics-service", "analytics", 8082, 9082)
            .withEnv("GATEKEEPER_MONGO_URI",
                    "mongodb://root:" + MONGO_PASSWORD + "@mongo:27017/heimdall_analytics?authSource=admin")
            .withEnv("GATEKEEPER_KAFKA_SERVERS", "kafka:19092")
            .withEnv("GATEKEEPER_JWKS_URI", "http://management:8081/.well-known/jwks.json")
            .dependsOn(MONGO, KAFKA, MANAGEMENT);

    private static boolean started;

    private Platform() {
    }

    static synchronized void start() {
        if(started) {
            return;
        }
        requireImage("api-management-service");
        requireImage("smart-gateway-service");
        requireImage("analytics-service");
        // dependsOn starts the infrastructure first; independent containers start in parallel.
        GATEWAY.start();
        ANALYTICS.start();
        started = true;
    }

    static String url(GenericContainer<?> container, int port) {
        return "http://" + container.getHost() + ":" + container.getMappedPort(port);
    }

    static String image(String name) {
        return "heimdall/" + name + ":" + System.getProperty("heimdall.image.tag", "latest");
    }

    /** A missing image would otherwise be pulled from Docker Hub, and fail with a confusing error. */
    static void requireImage(String name) {
        String image = image(name);
        try {
            DockerClientFactory.instance().client().inspectImageCmd(image).exec();
        }
        catch(RuntimeException exception) {
            throw new IllegalStateException("Image " + image + " not found. Build the images first: " +
                    "docker compose --profile app build", exception);
        }
    }

    private static GenericContainer<?> service(String imageName, String alias, int port, int metricsPort) {
        return new GenericContainer<>(DockerImageName.parse(image(imageName)))
                .withNetwork(NETWORK).withNetworkAliases(alias)
                .withExposedPorts(port, metricsPort)
                .withLogConsumer(new Slf4jLogConsumer(LoggerFactory.getLogger("container." + alias))
                        .withSeparateOutputStreams())
                // Readiness is on the private metrics port, as in compose.
                .waitingFor(Wait.forHttp("/actuator/health/readiness").forPort(metricsPort)
                        .withStartupTimeout(Duration.ofMinutes(3)));
    }

    private static String generatePrivateKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        }
        catch(Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
