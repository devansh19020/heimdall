import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { analytics } from "../api/analytics";
import { useSession } from "../auth/useSession";
import { OrganizationSelect, useOrganizationNames } from "../components/OrganizationSelect";
import { CopyButton, Empty, ErrorNotice, Loading, PageHeader, Panel, StatusCode, ToggleGroup } from "../components/ui";
import { formatDateTime, formatMs } from "../lib/format";
import { outcomeLabel, RANGES, useSlidingWindow, useTrafficParams, type RangeKey } from "../lib/traffic";

export function RequestsPage() {
  const session = useSession();
  const isPlatform = session?.role === "PLATFORM_ADMIN";
  const { range, organizationId, routeId, params, update } = useTrafficParams();
  const correlationId = params.get("correlation") ?? "";
  const [search, setSearch] = useState(correlationId);
  const span = useSlidingWindow(range.ms);
  const names = useOrganizationNames(isPlatform);

  const filter = {
    organizationId: isPlatform ? organizationId : undefined,
    routeId,
    correlationId: correlationId || undefined,
    // A correlation ID search looks across the whole retention period.
    from: correlationId ? undefined : span.from,
    to: correlationId ? undefined : span.to,
    limit: 200,
  };
  const events = useQuery({
    queryKey: ["analytics", "events", filter],
    queryFn: () => analytics.events(filter),
    placeholderData: keepPreviousData,
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    update({ correlation: search.trim() || undefined });
  }

  return (
    <div className="page">
      <PageHeader
        title="Requests"
        description="The most recent requests the gateway handled, newest first. Search by correlation ID to follow one request: it's in the X-Correlation-ID response header."
      />

      <div className="filters">
        <form onSubmit={submit} style={{ display: "flex", gap: 8 }} role="search">
          <label htmlFor="correlation" className="visually-hidden">Correlation ID</label>
          <input id="correlation" className="input mono" style={{ width: 300, minHeight: 34 }} placeholder="Correlation ID"
            value={search} onChange={(e) => setSearch(e.target.value)} maxLength={64} />
          <button type="submit" className="button">Find</button>
          {correlationId && <button type="button" className="button quiet" onClick={() => { setSearch(""); update({ correlation: undefined }); }}>Clear</button>}
        </form>
        {!correlationId && (
          <ToggleGroup<RangeKey> label="Time range" value={range.value}
            options={RANGES.map((r) => ({ value: r.value, label: r.label }))}
            onChange={(value) => update({ range: value === "24h" ? undefined : value })} />
        )}
        {isPlatform && <OrganizationSelect value={organizationId} onChange={(id) => update({ org: id?.toString() })} />}
        {routeId && <button type="button" className="button small" onClick={() => update({ route: undefined })}>Route <code>{routeId}</code> ✕</button>}
      </div>

      <ErrorNotice error={events.error} title="Requests couldn't be loaded." />

      <Panel>
        {events.isPending ? <Loading /> : (events.data ?? []).length === 0 ? (
          <Empty title={correlationId ? "No request with that correlation ID" : "No requests in this period"}>
            {correlationId
              ? "Check the ID. Requests are kept for 30 days, and only those that matched a route are recorded."
              : "Only requests that matched a route are recorded. Try a longer time range."}
          </Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead><tr>
                <th scope="col">Time</th>
                <th scope="col">Request</th>
                <th scope="col">Result</th>
                <th scope="col" className="num">Latency</th>
                <th scope="col">Route</th>
                <th scope="col">Client</th>
                <th scope="col">Correlation ID</th>
              </tr></thead>
              <tbody>
                {events.data!.map((e) => (
                  <tr key={e.eventId}>
                    <td style={{ whiteSpace: "nowrap" }}>{formatDateTime(e.timestamp)}</td>
                    <td className="wrap-anywhere"><code>{e.method} {e.path}</code></td>
                    <td style={{ whiteSpace: "nowrap" }}>
                      <StatusCode status={e.status} />
                      <span className="secondary">{outcomeLabel(e.outcome, e.status)}</span>
                    </td>
                    <td className="num">{formatMs(e.latencyMs)}</td>
                    <td>
                      <button type="button" className="button quiet small" style={{ padding: 0, minHeight: 0 }}
                        onClick={() => update({ route: e.routeId, correlation: undefined })}><code>{e.routeId}</code></button>
                      {isPlatform && <span className="secondary">{names.get(e.organizationId) ?? `Organization ${e.organizationId}`}</span>}
                    </td>
                    <td>
                      <code>{e.clientIp}</code>
                      {e.apiKeyPrefix && <span className="secondary">key <code>hk_{e.apiKeyPrefix}</code></span>}
                    </td>
                    <td>
                      <div style={{ display: "flex", alignItems: "center", gap: 6, whiteSpace: "nowrap" }}>
                        <button type="button" className="button quiet small" style={{ padding: 0, minHeight: 0 }} title={e.correlationId}
                          aria-label={`Show only request ${e.correlationId}`}
                          onClick={() => { setSearch(e.correlationId); update({ correlation: e.correlationId }); }}>
                          <code>{e.correlationId.slice(0, 8)}…</code>
                        </button>
                        <CopyButton value={e.correlationId} label="Copy" />
                      </div>
                    </td>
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
