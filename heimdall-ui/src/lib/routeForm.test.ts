import { describe, expect, it } from "vitest";
import type { Route } from "../api/types";
import { emptyRouteForm, formToRequest, parseScopes, routeToForm, validateRouteForm } from "./routeForm";

const route: Route = {
  id: 1, organizationId: 7, routeId: "orders", name: "Orders", pathPattern: "/acme/orders/**",
  targetBaseUrl: "https://orders.example.com", targetPathPrefix: "/v1", requestsPerMinute: 60, responseTimeoutMs: 2000,
  idempotencyEnabled: true, active: true, configurationVersion: 3, allowedMethods: ["POST", "GET"],
  headerRules: [
    { id: 1, direction: "REQUEST", action: "ADD", headerName: "X-Upstream-Key", headerValue: null, valueMasked: true },
    { id: 2, direction: "RESPONSE", action: "ADD", headerName: "X-Served-By", headerValue: "heimdall", valueMasked: false },
    { id: 3, direction: "REQUEST", action: "REMOVE", headerName: "Cookie", headerValue: null, valueMasked: false },
  ],
  authMode: "API_KEY", requiredScopes: ["orders:read"], createdAt: "", updatedAt: "",
};

describe("route form", () => {
  it("round-trips a route, sending hidden header values back without a value so the server keeps them", () => {
    const request = formToRequest(routeToForm(route));
    expect(request.allowedMethods).toEqual(["GET", "POST"]);
    expect(request.requestsPerMinute).toBe(60);
    expect(request.requiredScopes).toEqual(["orders:read"]);
    expect(request.headerRules).toEqual([
      { direction: "REQUEST", action: "ADD", headerName: "X-Upstream-Key", headerValue: null },
      { direction: "RESPONSE", action: "ADD", headerName: "X-Served-By", headerValue: "heimdall" },
      { direction: "REQUEST", action: "REMOVE", headerName: "Cookie", headerValue: null },
    ]);
  });

  it("drops scopes when the route is open, and treats a blank limit as none", () => {
    const form = { ...routeToForm(route), authMode: "NONE" as const, requestsPerMinute: " " };
    const request = formToRequest(form);
    expect(request.requiredScopes).toEqual([]);
    expect(request.requestsPerMinute).toBeNull();
  });

  it("checks the path prefix, route ID and header values before saving", () => {
    const form = { ...emptyRouteForm("acme"), name: "Orders", routeId: "Orders API", pathPattern: "/other/orders",
      targetBaseUrl: "ftp://x", headerRules: [{ key: "k", direction: "REQUEST" as const, action: "ADD" as const, headerName: "X-Key", headerValue: "", valueMasked: false }] };
    const errors = validateRouteForm(form, "acme", true);
    expect(Object.keys(errors).sort()).toEqual(["headerRules[0].headerValue", "pathPattern", "routeId", "targetBaseUrl"]);
  });

  it("accepts a hidden value left blank on an existing rule", () => {
    expect(validateRouteForm(routeToForm(route), "acme", false)).toEqual({});
  });

  it("splits scopes on spaces and commas, without duplicates", () => {
    expect(parseScopes(" orders:read, orders:write orders:read ")).toEqual(["orders:read", "orders:write"]);
  });
});
