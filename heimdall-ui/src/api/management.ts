import { MANAGEMENT_URL, request } from "./client";
import type {
  ApiKey, ApiKeyCreated, AuditRecord, LoginResponse, Organization, OrganizationStatus, Route,
  RouteRequest, RouteVersion, TenantAdmin,
} from "./types";

const m = <T,>(path: string, options?: Parameters<typeof request>[2]) => request<T>(MANAGEMENT_URL, path, options);

export const management = {
  login: (username: string, password: string) =>
    m<LoginResponse>("/api/auth/login", { method: "POST", body: { username, password }, anonymous: true }),

  // ---- platform ----
  organizations: () => m<Organization[]>("/api/platform/organizations"),
  organization: (id: number) => m<Organization>(`/api/platform/organizations/${id}`),
  createOrganization: (body: { name: string; slug: string }) =>
    m<Organization>("/api/platform/organizations", { method: "POST", body }),
  renameOrganization: (id: number, body: { name: string; slug: string }) =>
    m<Organization>(`/api/platform/organizations/${id}`, { method: "PUT", body }),
  setOrganizationStatus: (id: number, status: Exclude<OrganizationStatus, "DELETED">) =>
    m<Organization>(`/api/platform/organizations/${id}/status`, { method: "PATCH", body: { status } }),
  deleteOrganization: (id: number) => m<void>(`/api/platform/organizations/${id}`, { method: "DELETE" }),

  tenantAdmin: (organizationId: number) =>
    m<TenantAdmin>(`/api/platform/organizations/${organizationId}/tenant-admin`),
  createTenantAdmin: (organizationId: number, body: TenantAdminBody) =>
    m<TenantAdmin>(`/api/platform/organizations/${organizationId}/tenant-admin`, { method: "POST", body }),
  updateTenantAdmin: (organizationId: number, body: TenantAdminBody) =>
    m<TenantAdmin>(`/api/platform/organizations/${organizationId}/tenant-admin`, { method: "PUT", body }),
  deleteTenantAdmin: (organizationId: number) =>
    m<void>(`/api/platform/organizations/${organizationId}/tenant-admin`, { method: "DELETE" }),

  platformAudit: (filter: { organizationId?: number; scope?: "platform" }) =>
    m<AuditRecord[]>("/api/platform/audit-records", { query: filter }),

  // ---- tenant ----
  ownOrganization: () => m<Organization>("/api/tenant/organization"),
  renameOwnOrganization: (name: string) =>
    m<Organization>("/api/tenant/organization", { method: "PUT", body: { name } }),

  routes: () => m<Route[]>("/api/tenant/routes"),
  route: (id: number) => m<Route>(`/api/tenant/routes/${id}`),
  createRoute: (body: RouteRequest) => m<Route>("/api/tenant/routes", { method: "POST", body }),
  updateRoute: (id: number, body: RouteRequest) => m<Route>(`/api/tenant/routes/${id}`, { method: "PUT", body }),
  setRouteActive: (id: number, active: boolean) =>
    m<Route>(`/api/tenant/routes/${id}/status`, { method: "PATCH", body: { active } }),
  deleteRoute: (id: number) => m<void>(`/api/tenant/routes/${id}`, { method: "DELETE" }),
  routeVersions: (routeId: string) => m<RouteVersion[]>(`/api/tenant/route-versions/${encodeURIComponent(routeId)}`),

  apiKeys: () => m<ApiKey[]>("/api/tenant/api-keys"),
  createApiKey: (body: { name: string; scopes: string[]; expiresInDays: number | null }) =>
    m<ApiKeyCreated>("/api/tenant/api-keys", { method: "POST", body }),
  revokeApiKey: (id: number) => m<void>(`/api/tenant/api-keys/${id}`, { method: "DELETE" }),

  tenantAudit: () => m<AuditRecord[]>("/api/tenant/audit-records"),
};

export interface TenantAdminBody {
  username: string;
  password: string;
  enabled: boolean;
}
