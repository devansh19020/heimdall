package in.devansh.heimdall.analytics.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.FindAndReplaceOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.List;

import in.devansh.heimdall.analytics.config.AnalyticsProperties;
import in.devansh.heimdall.analytics.document.AccessEventDocument;

/** Writes access events and keeps the collection's indexes in place. */
@Service
public class AccessEventStore implements ApplicationRunner {

    static final String TTL_INDEX = "timestamp_ttl";

    private static final Logger log = LoggerFactory.getLogger(AccessEventStore.class);

    private final MongoTemplate mongoTemplate;
    private final AnalyticsProperties properties;

    public AccessEventStore(MongoTemplate mongoTemplate, AnalyticsProperties properties) {
        this.mongoTemplate = mongoTemplate;
        this.properties = properties;
    }

    /** Upserts by event id in one unordered bulk write, so redelivered events are stored once. */
    public void saveAll(List<AccessEventDocument> events) {
        if(events.isEmpty()) {
            return;
        }

        BulkOperations operations = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, AccessEventDocument.class);
        for(AccessEventDocument event : events) {
            operations.replaceOne(Query.query(Criteria.where("_id").is(event.getId())), event,
                    FindAndReplaceOptions.options().upsert());
        }
        operations.execute();
    }

    @Override
    public void run(ApplicationArguments arguments) {
        IndexOperations indexes = mongoTemplate.indexOps(AccessEventDocument.class);

        // Tenant dashboards: one organization over a time range, optionally one route.
        indexes.createIndex(new Index().on("organizationId", Sort.Direction.ASC).on("timestamp", Sort.Direction.DESC)
                .named("organization_timestamp"));
        indexes.createIndex(new Index().on("organizationId", Sort.Direction.ASC).on("routeId", Sort.Direction.ASC)
                .on("timestamp", Sort.Direction.DESC).named("organization_route_timestamp"));
        indexes.createIndex(new Index().on("correlationId", Sort.Direction.ASC).named("correlation"));

        // Retention. MongoDB refuses to change a TTL in place with createIndex, so a changed
        // analytics.retention replaces the index. It also serves platform-wide time-range queries.
        for(IndexInfo info : indexes.getIndexInfo()) {
            if(TTL_INDEX.equals(info.getName()) &&
                    !properties.getRetention().equals(info.getExpireAfter().orElse(null))) {
                log.info("Retention changed to {}; replacing the TTL index", properties.getRetention());
                indexes.dropIndex(TTL_INDEX);
            }
        }
        indexes.createIndex(new Index().on("timestamp", Sort.Direction.ASC).named(TTL_INDEX)
                .expire(properties.getRetention()));
    }
}
