import { ANALYTICS_URL, request } from "./client";
import type { AccessEvent, OutcomeCount, RouteUsage, Summary, TimeInterval, Timeseries } from "./types";

export interface TrafficFilter {
  organizationId?: number;
  routeId?: string;
  from: string;
  to: string;
}

const a = <T,>(path: string, query: Record<string, string | number | undefined>) =>
  request<T>(ANALYTICS_URL, path, { query });

export const analytics = {
  summary: (f: TrafficFilter) => a<Summary>("/api/analytics/summary", { ...f }),
  timeseries: (f: TrafficFilter, interval: TimeInterval) =>
    a<Timeseries>("/api/analytics/timeseries", { ...f, interval }),
  routes: (f: TrafficFilter, limit = 10) =>
    a<RouteUsage[]>("/api/analytics/routes", { organizationId: f.organizationId, from: f.from, to: f.to, limit }),
  outcomes: (f: TrafficFilter) => a<OutcomeCount[]>("/api/analytics/outcomes", { ...f }),
  events: (f: Partial<TrafficFilter> & { correlationId?: string; limit?: number }) =>
    a<AccessEvent[]>("/api/analytics/events", { ...f }),
};
