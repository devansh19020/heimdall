import type { AuthMode, HeaderRule } from "../api/types";
import { Icon } from "./Icon";

export interface BridgeRoute {
  pathPattern: string;
  targetBaseUrl: string;
  targetPathPrefix: string;
  allowedMethods: string[];
  authMode: AuthMode;
  requiredScopes: string[];
  requestsPerMinute: number | null;
  idempotencyEnabled: boolean;
  responseTimeoutMs: number;
  headerRules: HeaderRule[];
  active: boolean;
}

const METHOD_ORDER = ["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"];

/** Where requests go: the public path on the left, the target on the right, and every check the
 *  gateway applies on the way sitting on the line between them. */
export function RouteBridge({ route }: { route: BridgeRoute }) {
  const methods = [...route.allowedMethods].sort((a, b) => METHOD_ORDER.indexOf(a) - METHOD_ORDER.indexOf(b));
  const target = joinTarget(route.targetBaseUrl, route.targetPathPrefix);
  const checks = checkpoints(route);

  return (
    <div className={`bridge ${route.active ? "" : "inactive"}`}>
      <div className="bridge-path">
        <span className="bridge-methods" aria-label={`Methods: ${methods.join(", ") || "none"}`}>
          {methods.map((method) => <span key={method}>{method}</span>)}
        </span>
        <span className="text">{route.pathPattern || "/…"}</span>
      </div>
      <div className="bridge-span" aria-label={checks.length ? `Checks: ${checks.map((c) => c.text).join(", ")}` : "No checks"}>
        {checks.map((check) => (
          <span key={check.text} className="checkpoint" title={check.title}>
            <Icon name={check.icon} size={12} />
            {check.text}
          </span>
        ))}
      </div>
      <div className="bridge-target"><span className="text">{target || "target…"}</span></div>
    </div>
  );
}

function checkpoints(route: BridgeRoute) {
  const checks: { icon: "lock" | "gauge" | "repeat" | "headers" | "clock"; text: string; title: string }[] = [];
  if (route.authMode === "API_KEY") {
    checks.push({
      icon: "lock",
      text: route.requiredScopes.length ? `API key (${route.requiredScopes.join(", ")})` : "API key",
      title: "Requests need a valid API key of this organization" +
        (route.requiredScopes.length ? ` with scopes ${route.requiredScopes.join(", ")}` : ""),
    });
  }
  if (route.requestsPerMinute) {
    checks.push({ icon: "gauge", text: `${route.requestsPerMinute} / min`, title: "Rate limit per client per minute" });
  }
  if (route.idempotencyEnabled) {
    checks.push({ icon: "repeat", text: "Idempotent POST", title: "POST requests need an Idempotency-Key; retries get the stored response" });
  }
  if (route.headerRules.length) {
    checks.push({
      icon: "headers",
      text: `${route.headerRules.length} header ${route.headerRules.length === 1 ? "rule" : "rules"}`,
      title: route.headerRules.map((r) => `${r.direction.toLowerCase()} ${r.action.toLowerCase()} ${r.headerName}`).join("\n"),
    });
  }
  checks.push({ icon: "clock", text: formatTimeout(route.responseTimeoutMs), title: "Time the target has to start responding" });
  return checks;
}

function formatTimeout(ms: number) {
  if (!ms) return "no timeout";
  return ms % 1000 === 0 ? `${ms / 1000} s` : `${ms} ms`;
}

export function joinTarget(base: string, prefix: string): string {
  if (!base) return "";
  const trimmedBase = base.replace(/\/+$/, "");
  const trimmedPrefix = prefix && prefix !== "/" ? "/" + prefix.replace(/^\/+/, "") : "";
  return trimmedBase + trimmedPrefix;
}
