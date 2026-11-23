package in.devansh.heimdall.analytics.service;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import in.devansh.heimdall.analytics.config.AnalyticsProperties;
import in.devansh.heimdall.analytics.document.AccessEventDocument;
import in.devansh.heimdall.analytics.dto.responsedto.AccessEventResponse;
import in.devansh.heimdall.analytics.dto.responsedto.OutcomeCountResponse;
import in.devansh.heimdall.analytics.dto.responsedto.RouteUsageResponse;
import in.devansh.heimdall.analytics.dto.responsedto.SummaryResponse;
import in.devansh.heimdall.analytics.dto.responsedto.TimeseriesPoint;
import in.devansh.heimdall.analytics.dto.responsedto.TimeseriesResponse;
import in.devansh.heimdall.analytics.exception.ApiException;

/**
 * Usage queries over access_events, as MongoDB aggregation pipelines.
 * Latency percentiles use $percentile, which needs MongoDB 7.0 or later.
 *
 * Every query is scoped by the organization AnalyticsScope resolved (null = all, platform admin
 * only) and a time range, defaulting to the last 24 hours.
 */
@Service
public class AnalyticsQueryService {

    private static final Duration DEFAULT_RANGE = Duration.ofHours(24);
    private static final int MAX_BUCKETS = 1500;

    private final MongoTemplate mongoTemplate;
    private final AnalyticsProperties properties;

    public AnalyticsQueryService(MongoTemplate mongoTemplate, AnalyticsProperties properties) {
        this.mongoTemplate = mongoTemplate;
        this.properties = properties;
    }

    public SummaryResponse summary(Long organizationId, String routeId, Instant from, Instant to) {
        Instant[] range = range(from, to);

        Document group = new Document("_id", null)
                .append("total", new Document("$sum", 1))
                .append("forwarded", countWhere(eq("$outcome", "FORWARDED")))
                .append("clientErrors", countWhere(new Document("$and", Arrays.asList(
                        gte("$status", 400), new Document("$lt", Arrays.asList("$status", 500))))))
                .append("serverErrors", countWhere(gte("$status", 500)))
                .append("rateLimited", countWhere(eq("$outcome", "RATE_LIMITED")))
                .append("replays", countWhere(eq("$outcome", "IDEMPOTENT_REPLAY")))
                .append("avgLatency", new Document("$avg", "$latencyMs"))
                .append("maxLatency", new Document("$max", "$latencyMs"))
                .append("latency", percentiles(0.5, 0.95, 0.99));

        Document result = first(Arrays.asList(new Document("$match", match(organizationId, routeId, range)),
                new Document("$group", group)));

        if(result == null) {
            return new SummaryResponse(range[0], range[1], organizationId, routeId, 0, 0, 0, 0, 0, 0, 0,
                    null, null, null, null, null);
        }

        long total = longValue(result, "total");
        long clientErrors = longValue(result, "clientErrors");
        long serverErrors = longValue(result, "serverErrors");
        List<Double> latency = doubles(result.get("latency"));

        return new SummaryResponse(range[0], range[1], organizationId, routeId, total,
                longValue(result, "forwarded"), clientErrors, serverErrors, longValue(result, "rateLimited"),
                longValue(result, "replays"), total == 0 ? 0 : (double) (clientErrors + serverErrors) / total,
                doubleValue(result.get("avgLatency")), latency.get(0), latency.get(1), latency.get(2),
                result.get("maxLatency") == null ? null : ((Number) result.get("maxLatency")).longValue());
    }

    public TimeseriesResponse timeseries(Long organizationId, String routeId, Instant from, Instant to,
                                         TimeInterval interval) {
        Instant[] range = range(from, to);
        long step = interval.getDuration().toMillis();
        long firstBucket = Math.floorDiv(range[0].toEpochMilli(), step) * step;

        if((range[1].toEpochMilli() - firstBucket) / step >= MAX_BUCKETS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Too many buckets for this range; choose a coarser interval");
        }

        Document bucket = new Document("$dateTrunc", new Document("date", "$timestamp")
                .append("unit", interval.getUnit()).append("binSize", interval.getBinSize()));
        Document group = new Document("_id", bucket)
                .append("requests", new Document("$sum", 1))
                .append("errors", countWhere(gte("$status", 400)))
                .append("serverErrors", countWhere(gte("$status", 500)))
                .append("avgLatency", new Document("$avg", "$latencyMs"))
                .append("latency", percentiles(0.95));

        Map<Long, Document> byBucket = new HashMap<Long, Document>();
        for(Document row : aggregate(Arrays.asList(new Document("$match", match(organizationId, routeId, range)),
                new Document("$group", group)))) {
            byBucket.put(((Date) row.get("_id")).getTime(), row);
        }

        // Fill empty buckets, so charts get a continuous axis.
        List<TimeseriesPoint> points = new ArrayList<TimeseriesPoint>();
        for(long start = firstBucket; start < range[1].toEpochMilli(); start += step) {
            Document row = byBucket.get(start);
            if(row == null) {
                points.add(new TimeseriesPoint(Instant.ofEpochMilli(start), 0, 0, 0, null, null));
            }
            else {
                points.add(new TimeseriesPoint(Instant.ofEpochMilli(start), longValue(row, "requests"),
                        longValue(row, "errors"), longValue(row, "serverErrors"),
                        doubleValue(row.get("avgLatency")), doubles(row.get("latency")).get(0)));
            }
        }
        return new TimeseriesResponse(range[0], range[1], interval.name(), points);
    }

    public List<RouteUsageResponse> topRoutes(Long organizationId, Instant from, Instant to, int limit) {
        Instant[] range = range(from, to);
        checkLimit(limit, 100);

        Document group = new Document("_id", new Document("organizationId", "$organizationId")
                .append("routeId", "$routeId"))
                .append("requests", new Document("$sum", 1))
                .append("errors", countWhere(gte("$status", 400)))
                .append("avgLatency", new Document("$avg", "$latencyMs"))
                .append("latency", percentiles(0.95));

        List<RouteUsageResponse> response = new ArrayList<RouteUsageResponse>();
        for(Document row : aggregate(Arrays.asList(new Document("$match", match(organizationId, null, range)),
                new Document("$group", group),
                new Document("$sort", new Document("requests", -1).append("_id.routeId", 1)),
                new Document("$limit", limit)))) {
            Document id = (Document) row.get("_id");
            response.add(new RouteUsageResponse(((Number) id.get("organizationId")).longValue(),
                    id.getString("routeId"), longValue(row, "requests"), longValue(row, "errors"),
                    doubleValue(row.get("avgLatency")), doubles(row.get("latency")).get(0)));
        }
        return response;
    }

    public List<OutcomeCountResponse> outcomes(Long organizationId, String routeId, Instant from, Instant to) {
        Instant[] range = range(from, to);

        Document group = new Document("_id", new Document("outcome", "$outcome").append("status", "$status"))
                .append("count", new Document("$sum", 1));

        List<OutcomeCountResponse> response = new ArrayList<OutcomeCountResponse>();
        for(Document row : aggregate(Arrays.asList(new Document("$match", match(organizationId, routeId, range)),
                new Document("$group", group),
                new Document("$sort", new Document("count", -1).append("_id.status", 1))))) {
            Document id = (Document) row.get("_id");
            response.add(new OutcomeCountResponse(id.getString("outcome"),
                    ((Number) id.get("status")).intValue(), longValue(row, "count")));
        }
        return response;
    }

    /**
     * Most recent events, newest first. A correlationId lookup ignores the time range, so a
     * request can be traced however long ago it happened (within retention).
     */
    public List<AccessEventResponse> events(Long organizationId, String routeId, String correlationId,
                                            Instant from, Instant to, int limit) {
        checkLimit(limit, 200);

        Criteria criteria = new Criteria();
        List<Criteria> conditions = new ArrayList<Criteria>();
        if(organizationId != null) {
            conditions.add(Criteria.where("organizationId").is(organizationId));
        }
        if(routeId != null) {
            conditions.add(Criteria.where("routeId").is(routeId));
        }
        if(correlationId != null) {
            conditions.add(Criteria.where("correlationId").is(correlationId));
        }
        else {
            Instant[] range = range(from, to);
            conditions.add(Criteria.where("timestamp").gte(range[0]).lt(range[1]));
        }
        if(!conditions.isEmpty()) {
            criteria.andOperator(conditions.toArray(new Criteria[0]));
        }

        Query query = Query.query(criteria).with(Sort.by(Sort.Direction.DESC, "timestamp")).limit(limit);

        List<AccessEventResponse> response = new ArrayList<AccessEventResponse>();
        for(AccessEventDocument event : mongoTemplate.find(query, AccessEventDocument.class)) {
            response.add(AccessEventResponse.from(event));
        }
        return response;
    }

    private Instant[] range(Instant from, Instant to) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(DEFAULT_RANGE) : from;

        if(!start.isBefore(end)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "from must be before to");
        }
        if(Duration.between(start, end).compareTo(properties.getMaxQueryRange()) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The time range may cover at most " + properties.getMaxQueryRange().toDays() + " days");
        }
        return new Instant[] {start, end};
    }

    private static Document match(Long organizationId, String routeId, Instant[] range) {
        Document match = new Document("timestamp",
                new Document("$gte", Date.from(range[0])).append("$lt", Date.from(range[1])));
        if(organizationId != null) {
            match.append("organizationId", organizationId);
        }
        if(routeId != null) {
            match.append("routeId", routeId);
        }
        return match;
    }

    private static void checkLimit(int limit, int max) {
        if(limit < 1 || limit > max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and " + max);
        }
    }

    private List<Document> aggregate(List<Document> pipeline) {
        return mongoTemplate.getCollection(AccessEventDocument.COLLECTION).aggregate(pipeline)
                .into(new ArrayList<Document>());
    }

    private Document first(List<Document> pipeline) {
        List<Document> rows = aggregate(pipeline);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static Document countWhere(Document condition) {
        return new Document("$sum", new Document("$cond", Arrays.asList(condition, 1, 0)));
    }

    private static Document eq(String field, Object value) {
        return new Document("$eq", Arrays.asList(field, value));
    }

    private static Document gte(String field, Object value) {
        return new Document("$gte", Arrays.asList(field, value));
    }

    private static Document percentiles(Double... values) {
        return new Document("$percentile", new Document("input", "$latencyMs")
                .append("p", Arrays.asList(values)).append("method", "approximate"));
    }

    private static long longValue(Document document, String key) {
        Object value = document.get(key);
        return value == null ? 0 : ((Number) value).longValue();
    }

    private static Double doubleValue(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    private static List<Double> doubles(Object value) {
        List<Double> result = new ArrayList<Double>();
        if(value instanceof List) {
            for(Object item : (List<?>) value) {
                result.add(doubleValue(item));
            }
        }
        while(result.size() < 3) {
            result.add(null);
        }
        return result;
    }
}
