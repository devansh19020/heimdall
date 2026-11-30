import type { AuthMode, HeaderAction, HeaderDirection, Route, RouteRequest } from "../api/types";

export const METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"];

export interface RuleState {
  key: string;
  direction: HeaderDirection;
  action: HeaderAction;
  headerName: string;
  headerValue: string;
  valueMasked: boolean;
}

/** The editor's state: numbers as the strings typed, scopes as one text box. */
export interface RouteFormState {
  routeId: string;
  name: string;
  pathPattern: string;
  targetBaseUrl: string;
  targetPathPrefix: string;
  requestsPerMinute: string;
  responseTimeoutMs: string;
  idempotencyEnabled: boolean;
  active: boolean;
  allowedMethods: string[];
  headerRules: RuleState[];
  authMode: AuthMode;
  scopes: string;
}

let ruleCounter = 0;
export function newRuleKey() {
  ruleCounter += 1;
  return `rule-${ruleCounter}`;
}

export function emptyRouteForm(slug: string | undefined): RouteFormState {
  return {
    routeId: "",
    name: "",
    pathPattern: slug ? `/${slug}/` : "/",
    targetBaseUrl: "",
    targetPathPrefix: "/",
    requestsPerMinute: "",
    responseTimeoutMs: "5000",
    idempotencyEnabled: false,
    active: true,
    allowedMethods: ["GET"],
    headerRules: [],
    authMode: "NONE",
    scopes: "",
  };
}

export function routeToForm(route: Route): RouteFormState {
  return {
    routeId: route.routeId,
    name: route.name,
    pathPattern: route.pathPattern,
    targetBaseUrl: route.targetBaseUrl,
    targetPathPrefix: route.targetPathPrefix,
    requestsPerMinute: route.requestsPerMinute == null ? "" : String(route.requestsPerMinute),
    responseTimeoutMs: String(route.responseTimeoutMs),
    idempotencyEnabled: route.idempotencyEnabled,
    active: route.active,
    allowedMethods: [...route.allowedMethods],
    headerRules: route.headerRules.map((rule) => ({
      key: newRuleKey(),
      direction: rule.direction,
      action: rule.action,
      headerName: rule.headerName,
      headerValue: rule.headerValue ?? "",
      valueMasked: Boolean(rule.valueMasked),
    })),
    authMode: route.authMode,
    scopes: route.requiredScopes.join(" "),
  };
}

export function parseScopes(text: string): string[] {
  return [...new Set(text.split(/[\s,]+/).map((s) => s.trim()).filter(Boolean))];
}

function toInt(value: string): number | null {
  const trimmed = value.trim();
  if (!trimmed) return null;
  const parsed = Number(trimmed);
  return Number.isFinite(parsed) ? Math.trunc(parsed) : NaN;
}

/**
 * What is sent to the server. A hidden request header value left blank is sent without a
 * value, which tells the server to keep the stored one; a REMOVE rule never carries a value.
 */
export function formToRequest(form: RouteFormState): RouteRequest {
  return {
    routeId: form.routeId.trim(),
    name: form.name.trim(),
    pathPattern: form.pathPattern.trim(),
    targetBaseUrl: form.targetBaseUrl.trim(),
    targetPathPrefix: form.targetPathPrefix.trim() || "/",
    requestsPerMinute: toInt(form.requestsPerMinute),
    responseTimeoutMs: toInt(form.responseTimeoutMs) ?? 0,
    idempotencyEnabled: form.idempotencyEnabled,
    active: form.active,
    allowedMethods: METHODS.filter((m) => form.allowedMethods.includes(m)),
    headerRules: form.headerRules.map((rule) => ({
      direction: rule.direction,
      action: rule.action,
      headerName: rule.headerName.trim(),
      headerValue: rule.action === "REMOVE" || rule.headerValue === "" ? null : rule.headerValue,
    })),
    authMode: form.authMode,
    requiredScopes: form.authMode === "API_KEY" ? parseScopes(form.scopes) : [],
  };
}

/** Checks the server would make anyway, caught before the round trip. */
export function validateRouteForm(form: RouteFormState, slug: string | undefined, isNew: boolean): Record<string, string> {
  const errors: Record<string, string> = {};
  const request = formToRequest(form);
  if (!request.name) errors.name = "Give the route a name.";
  if (isNew && !/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(request.routeId)) {
    errors.routeId = "Use lowercase letters, digits and single hyphens, like orders-api.";
  }
  if (slug && !request.pathPattern.startsWith(`/${slug}/`)) {
    errors.pathPattern = `Paths must start with /${slug}/.`;
  } else if (slug && request.pathPattern === `/${slug}/`) {
    errors.pathPattern = "Add the rest of the path, for example /" + slug + "/orders/**.";
  }
  if (!/^https?:\/\/[^\s/]+/i.test(request.targetBaseUrl)) errors.targetBaseUrl = "Enter an http or https URL.";
  if (!request.targetPathPrefix.startsWith("/")) errors.targetPathPrefix = "Start with /.";
  if (request.allowedMethods.length === 0) errors.allowedMethods = "Allow at least one method.";
  const timeout = request.responseTimeoutMs;
  if (!Number.isInteger(timeout) || timeout < 1 || timeout > 60000) errors.responseTimeoutMs = "Enter 1 to 60000 milliseconds.";
  if (request.requestsPerMinute !== null && (!Number.isInteger(request.requestsPerMinute) || request.requestsPerMinute < 1)) {
    errors.requestsPerMinute = "Enter a whole number above zero, or leave it blank for no limit.";
  }
  form.headerRules.forEach((rule, i) => {
    if (!rule.headerName.trim()) errors[`headerRules[${i}].headerName`] = "Enter a header name.";
    if (rule.action === "ADD" && !rule.headerValue && !rule.valueMasked) {
      errors[`headerRules[${i}].headerValue`] = "Enter the value to add.";
    }
  });
  return errors;
}
