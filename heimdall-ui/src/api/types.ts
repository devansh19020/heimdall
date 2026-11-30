// Mirrors the management and analytics DTOs. Management sends LocalDateTime without a zone
// (server-local time); analytics sends Instants (UTC, with "Z").

export type Role = "PLATFORM_ADMIN" | "TENANT_ADMIN" | "GATEWAY_SERVICE";

export interface LoginResponse {
  token: string;
  tokenType: string;
  expiresInSeconds: number;
  role: Role;
  organizationId: number | null;
}

export interface ErrorBody {
  status: number;
  message: string;
  errors?: Record<string, string> | null;
}

export type OrganizationStatus = "PENDING" | "ACTIVE" | "SUSPENDED" | "DELETED";

export interface Organization {
  id: number;
  name: string;
  slug: string;
  status: OrganizationStatus;
  createdAt: string;
  updatedAt: string;
}

export interface TenantAdmin {
  id: number;
  organizationId: number;
  username: string;
  enabled: boolean;
}

export type HeaderDirection = "REQUEST" | "RESPONSE";
export type HeaderAction = "ADD" | "REMOVE";

export interface HeaderRule {
  id?: number;
  direction: HeaderDirection;
  action: HeaderAction;
  headerName: string;
  headerValue: string | null;
  valueMasked?: boolean;
}

export type AuthMode = "NONE" | "API_KEY";

export interface Route {
  id: number;
  organizationId: number;
  routeId: string;
  name: string;
  pathPattern: string;
  targetBaseUrl: string;
  targetPathPrefix: string;
  requestsPerMinute: number | null;
  responseTimeoutMs: number;
  idempotencyEnabled: boolean;
  active: boolean;
  configurationVersion: number;
  allowedMethods: string[];
  headerRules: HeaderRule[];
  authMode: AuthMode;
  requiredScopes: string[];
  createdAt: string;
  updatedAt: string;
}

export interface RouteRequest {
  routeId: string;
  name: string;
  pathPattern: string;
  targetBaseUrl: string;
  targetPathPrefix: string;
  requestsPerMinute: number | null;
  responseTimeoutMs: number;
  idempotencyEnabled: boolean;
  active: boolean;
  allowedMethods: string[];
  headerRules: HeaderRule[];
  authMode: AuthMode;
  requiredScopes: string[];
}

export interface RouteVersion {
  id: number;
  routeId: string;
  versionNumber: number;
  changeType: string;
  configurationSnapshot: string;
  createdAt: string;
}

export interface ApiKey {
  id: number;
  name: string;
  keyPrefix: string;
  scopes: string[];
  status: "ACTIVE" | "REVOKED" | "EXPIRED";
  expiresAt: string | null;
  revokedAt: string | null;
  createdAt: string;
}

export interface ApiKeyCreated {
  key: string;
  apiKey: ApiKey;
}

export interface AuditRecord {
  id: number;
  organizationId: number | null;
  actor: string;
  action: string;
  resourceType: string;
  resourceId: string;
  correlationId: string | null;
  durationMs: number;
  result: "SUCCESS" | "FAILURE";
  details: string | null;
  createdAt: string;
}

// ---- analytics ----

export type TimeInterval = "MINUTE" | "FIVE_MINUTES" | "HOUR" | "DAY";

export interface Summary {
  from: string;
  to: string;
  organizationId: number | null;
  routeId: string | null;
  totalRequests: number;
  forwarded: number;
  clientErrors: number;
  serverErrors: number;
  rateLimited: number;
  idempotentReplays: number;
  errorRate: number;
  avgLatencyMs: number | null;
  p50LatencyMs: number | null;
  p95LatencyMs: number | null;
  p99LatencyMs: number | null;
  maxLatencyMs: number | null;
}

export interface TimeseriesPoint {
  bucketStart: string;
  requests: number;
  errors: number;
  serverErrors: number;
  avgLatencyMs: number | null;
  p95LatencyMs: number | null;
}

export interface Timeseries {
  from: string;
  to: string;
  interval: TimeInterval;
  points: TimeseriesPoint[];
}

export interface RouteUsage {
  organizationId: number;
  routeId: string;
  requests: number;
  errors: number;
  avgLatencyMs: number | null;
  p95LatencyMs: number | null;
}

export interface OutcomeCount {
  outcome: string;
  status: number;
  count: number;
}

export interface AccessEvent {
  eventId: string;
  timestamp: string;
  correlationId: string;
  organizationId: number;
  routeId: string;
  method: string;
  path: string;
  status: number;
  outcome: string;
  latencyMs: number;
  apiKeyPrefix: string | null;
  clientIp: string;
}
