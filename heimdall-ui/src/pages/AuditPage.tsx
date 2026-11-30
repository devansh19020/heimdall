import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { management } from "../api/management";
import { useSession } from "../auth/useSession";
import { useOrganizationNames } from "../components/OrganizationSelect";
import { Badge, Empty, ErrorNotice, Loading, PageHeader, Panel, ToggleGroup } from "../components/ui";
import { formatDateTime } from "../lib/format";

type ResultFilter = "all" | "FAILURE";

export function AuditPage() {
  const session = useSession();
  const isPlatform = session?.role === "PLATFORM_ADMIN";
  const [params, setParams] = useSearchParams();
  const scope = params.get("org") ?? "";
  const [result, setResult] = useState<ResultFilter>("all");
  const [text, setText] = useState("");
  const names = useOrganizationNames(isPlatform);
  const organizations = useQuery({ queryKey: ["platform", "organizations"], queryFn: management.organizations, enabled: isPlatform });

  const filter = scope === "platform" ? { scope: "platform" as const } : scope ? { organizationId: Number(scope) } : {};
  const records = useQuery({
    queryKey: isPlatform ? ["platform", "audit", filter] : ["tenant", "audit"],
    queryFn: () => (isPlatform ? management.platformAudit(filter) : management.tenantAudit()),
  });

  const needle = text.trim().toLowerCase();
  const shown = (records.data ?? []).filter((r) =>
    (result === "all" || r.result === result) &&
    (!needle || [r.action, r.actor, r.resourceId, r.resourceType, r.correlationId ?? "", r.details ?? ""]
      .some((v) => v.toLowerCase().includes(needle))));

  return (
    <div className="page">
      <PageHeader
        title="Audit log"
        description={isPlatform
          ? "Every change made through the console or the API, and every sign-in attempt. The latest 500 entries for the chosen scope."
          : "Every change to your routes, keys and organization, including attempts that were refused."}
      />
      <div className="filters">
        {isPlatform && (
          <select className="select" aria-label="Scope" value={scope}
            onChange={(e) => setParams(e.target.value ? { org: e.target.value } : {}, { replace: true })}>
            <option value="">Everything</option>
            <option value="platform">Platform actions and failed sign-ins</option>
            {(organizations.data ?? []).map((org) => <option key={org.id} value={org.id}>{org.name}</option>)}
          </select>
        )}
        <ToggleGroup<ResultFilter> label="Result" value={result} onChange={setResult}
          options={[{ value: "all", label: "All" }, { value: "FAILURE", label: "Refused only" }]} />
        <label htmlFor="audit-search" className="visually-hidden">Search the audit log</label>
        <input id="audit-search" type="search" className="input" style={{ width: 260, minHeight: 34 }}
          placeholder="Search action, user or resource" value={text} onChange={(e) => setText(e.target.value)} />
      </div>
      <ErrorNotice error={records.error} title="The audit log couldn't be loaded." />
      <Panel>
        {records.isPending ? <Loading /> : shown.length === 0 ? (
          <Empty title={records.data?.length ? "No entries match" : "Nothing recorded yet"}>
            {records.data?.length ? "Clear the search or show all results." : "Changes appear here as soon as they're made."}
          </Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead><tr>
                <th scope="col">When</th><th scope="col">Action</th><th scope="col">Resource</th>
                <th scope="col">By</th><th scope="col">Result</th><th scope="col" className="num">Took</th>
                <th scope="col">Reference</th>
              </tr></thead>
              <tbody>
                {shown.map((r) => (
                  <tr key={r.id}>
                    <td style={{ whiteSpace: "nowrap" }}>{formatDateTime(r.createdAt)}</td>
                    <td>
                      {actionLabel(r.action)}
                      {r.details && <span className="secondary">{r.details}</span>}
                    </td>
                    <td>
                      <code className="wrap-anywhere">{r.resourceId}</code>
                      <span className="secondary">
                        {resourceLabel(r.resourceType)}
                        {isPlatform && r.organizationId !== null && `, ${names.get(r.organizationId) ?? `organization ${r.organizationId}`}`}
                      </span>
                    </td>
                    <td className="wrap-anywhere">{r.actor}</td>
                    <td>{r.result === "SUCCESS" ? <Badge tone="ok">Done</Badge> : <Badge tone="danger">Refused</Badge>}</td>
                    <td className="num">{r.durationMs} ms</td>
                    <td>{r.correlationId ? <code className="wrap-anywhere">{r.correlationId}</code> : "–"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
    </div>
  );
}

function actionLabel(action: string) {
  const text = action.toLowerCase().replaceAll("_", " ").replace(/\bapi\b/g, "API");
  return text.charAt(0).toUpperCase() + text.slice(1);
}

function resourceLabel(type: string) {
  return ({ API_ROUTE: "Route", API_KEY: "API key", ORGANIZATION: "Organization", MANAGEMENT_USER: "User" } as Record<string, string>)[type] ?? type;
}
