import { useEffect, useState } from "react";
import { useSearchParams } from "react-router";
import type { TimeInterval } from "../api/types";

export type RangeKey = "1h" | "6h" | "24h" | "7d" | "30d";

export const RANGES: { value: RangeKey; label: string; ms: number; interval: TimeInterval; unit: string }[] = [
  { value: "1h", label: "1 hour", ms: 3600_000, interval: "MINUTE", unit: "minute" },
  { value: "6h", label: "6 hours", ms: 6 * 3600_000, interval: "FIVE_MINUTES", unit: "5 minutes" },
  { value: "24h", label: "24 hours", ms: 24 * 3600_000, interval: "HOUR", unit: "hour" },
  { value: "7d", label: "7 days", ms: 7 * 86400_000, interval: "HOUR", unit: "hour" },
  { value: "30d", label: "30 days", ms: 30 * 86400_000, interval: "DAY", unit: "day" },
];

export function rangeOf(key: string | null) {
  return RANGES.find((r) => r.value === key) ?? RANGES[2]!;
}

/** Filters live in the URL, so a view can be linked to and survives the back button. */
export function useTrafficParams() {
  const [params, setParams] = useSearchParams();
  const range = rangeOf(params.get("range"));
  const organizationId = params.get("org") ? Number(params.get("org")) : undefined;
  const routeId = params.get("route") || undefined;

  function update(changes: Record<string, string | undefined>) {
    const next = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes)) {
      if (value === undefined || value === "") next.delete(key);
      else next.set(key, value);
    }
    setParams(next, { replace: true });
  }

  return { range, organizationId, routeId, params, update };
}

/**
 * The time window every chart on a page shares. It slides forward every 30 seconds; between
 * ticks the window (and so the query keys) stay fixed, so queries don't refire on each render.
 */
export function useSlidingWindow(rangeMs: number, refreshMs = 30_000) {
  const [now, setNow] = useState(() => floorTo(Date.now(), 1000));
  useEffect(() => {
    setNow(floorTo(Date.now(), 1000));
    const timer = setInterval(() => setNow(floorTo(Date.now(), 1000)), refreshMs);
    return () => clearInterval(timer);
  }, [rangeMs, refreshMs]);
  return { from: new Date(now - rangeMs).toISOString(), to: new Date(now).toISOString(), at: now };
}

function floorTo(value: number, step: number) {
  return Math.floor(value / step) * step;
}

const OUTCOME_LABELS: Record<string, string> = {
  FORWARDED: "Forwarded",
  ROUTE_NOT_FOUND: "No matching route",
  METHOD_NOT_ALLOWED: "Method not allowed",
  API_KEY_MISSING: "API key missing",
  API_KEY_INVALID: "API key invalid",
  API_KEY_FORBIDDEN: "API key not allowed",
  API_KEY_EXPIRED: "API key expired",
  RATE_LIMITED: "Rate limited",
  IDEMPOTENT_REPLAY: "Replayed (idempotent)",
  IDEMPOTENCY_KEY_MISSING: "Idempotency key missing",
  IDEMPOTENCY_KEY_REUSED: "Idempotency key reused",
  IDEMPOTENCY_IN_PROGRESS: "Duplicate while in progress",
  IDEMPOTENCY_KEY_INVALID: "Idempotency key invalid",
  IDEMPOTENCY_RESPONSE_UNAVAILABLE: "Stored response unavailable",
  MALFORMED_REQUEST: "Malformed request",
  GATEWAY_ERROR: "Gateway error",
  TARGET_RESPONSE_TOO_LARGE: "Target response too large",
  TARGET_TIMEOUT: "Target timed out",
  TARGET_UNAVAILABLE: "Target unreachable",
  TARGET_BLOCKED: "Target address blocked",
  REQUEST_TOO_LARGE: "Request too large",
  POLICY_UNAVAILABLE: "Policy check unavailable",
};

/** What the gateway did. A forwarded request the target answered with an error says so. */
export function outcomeLabel(outcome: string, status?: number): string {
  if (outcome === "FORWARDED" && status !== undefined && status >= 400) return "Target returned an error";
  return OUTCOME_LABELS[outcome] ?? outcome.charAt(0) + outcome.slice(1).toLowerCase().replaceAll("_", " ");
}
