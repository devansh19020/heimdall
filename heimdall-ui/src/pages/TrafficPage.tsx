import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { analytics, type TrafficFilter } from "../api/analytics";
import { useSession } from "../auth/useSession";
import { BarList } from "../charts/BarList";
import { TimeSeriesChart } from "../charts/TimeSeriesChart";
import { OrganizationSelect, useOrganizationNames } from "../components/OrganizationSelect";
import { Empty, ErrorNotice, Loading, PageHeader, Panel, ToggleGroup } from "../components/ui";
import { formatCompact, formatMs, formatNumber, formatPercent } from "../lib/format";
import { outcomeLabel, RANGES, useSlidingWindow, useTrafficParams, type RangeKey } from "../lib/traffic";

const clock = new Intl.DateTimeFormat(undefined, { hour: "2-digit", minute: "2-digit", second: "2-digit" });

export function TrafficPage() {
  const session = useSession();
  const isPlatform = session?.role === "PLATFORM_ADMIN";
  const { range, organizationId, routeId, update } = useTrafficParams();
  const span = useSlidingWindow(range.ms);
  const filter: TrafficFilter = { organizationId: isPlatform ? organizationId : undefined, routeId, from: span.from, to: span.to };
  const base = ["analytics", filter] as const;
  const options = { placeholderData: keepPreviousData, refetchInterval: false as const };

  const summary = useQuery({ queryKey: [...base, "summary"], queryFn: () => analytics.summary(filter), ...options });
  const series = useQuery({ queryKey: [...base, "timeseries", range.interval], queryFn: () => analytics.timeseries(filter, range.interval), ...options });
  const routes = useQuery({
    queryKey: ["analytics", { ...filter, routeId: undefined }, "routes"],
    queryFn: () => analytics.routes({ ...filter, routeId: undefined }, 100), ...options,
  });
  const outcomes = useQuery({ queryKey: [...base, "outcomes"], queryFn: () => analytics.outcomes(filter), ...options });
  const names = useOrganizationNames(isPlatform);

  const error = summary.error ?? series.error ?? routes.error ?? outcomes.error;
  const s = summary.data;
  const points = (series.data?.points ?? []).map((p) => ({
    time: new Date(p.bucketStart),
    values: { requests: p.requests, errors: p.errors, p95: p.p95LatencyMs },
  }));
  const routeOptions = routes.data ?? [];
  const showOrg = isPlatform && organizationId === undefined;

  return (
    <div className="page">
      <PageHeader
        title="Traffic"
        description={isPlatform
          ? "Requests that matched a route on the gateway, across every organization."
          : "Requests that matched one of your routes, as the gateway recorded them."}
      />

      <div className="filters">
        <ToggleGroup<RangeKey> label="Time range" value={range.value}
          options={RANGES.map((r) => ({ value: r.value, label: r.label }))}
          onChange={(value) => update({ range: value === "24h" ? undefined : value })} />
        {isPlatform && <OrganizationSelect value={organizationId} onChange={(id) => update({ org: id?.toString(), route: undefined })} />}
        <select className="select" aria-label="Route" value={routeId ?? ""} onChange={(e) => update({ route: e.target.value })}>
          <option value="">All routes</option>
          {routeId && !routeOptions.some((r) => r.routeId === routeId) && <option value={routeId}>{routeId}</option>}
          {routeOptions.map((r) => (
            <option key={`${r.organizationId}:${r.routeId}`} value={r.routeId}>
              {showOrg ? `${r.routeId} (${names.get(r.organizationId) ?? `org ${r.organizationId}`})` : r.routeId}
            </option>
          ))}
        </select>
        <span className="updated" aria-live="polite">
          {summary.isFetching ? "Updating…" : `Updated ${clock.format(new Date(span.at))}`}
        </span>
      </div>

      <ErrorNotice error={error} title="Traffic couldn't be loaded." />

      {summary.isPending ? <Panel><Loading /></Panel> : s && (
        <Panel>
          <dl className="stats" style={{ margin: 0 }}>
            <div className="stat"><dt>Requests</dt><dd>{formatCompact(s.totalRequests)}</dd></div>
            <div className="stat"><dt>Error rate</dt><dd>{formatPercent(s.errorRate)}<small>{formatNumber(s.clientErrors + s.serverErrors)} errors</small></dd></div>
            <div className="stat"><dt>Latency, 95th percentile</dt><dd>{formatMs(s.p95LatencyMs)}<small>median {formatMs(s.p50LatencyMs)}</small></dd></div>
            <div className="stat"><dt>Rate limited</dt><dd>{formatCompact(s.rateLimited)}</dd></div>
            <div className="stat"><dt>Idempotent replays</dt><dd>{formatCompact(s.idempotentReplays)}</dd></div>
          </dl>
        </Panel>
      )}

      {s && s.totalRequests === 0 ? (
        <Panel>
          <Empty title="No requests in this period">
            Traffic shows up here a few seconds after it passes through the gateway. Try a longer time range,
            or send a request to one of {isPlatform ? "the" : "your"} routes.
          </Empty>
        </Panel>
      ) : (
        <>
          <Panel>
            <div className="panel-body">
              <TimeSeriesChart
                title={`Requests and errors per ${range.unit}`}
                series={[
                  { key: "requests", label: "Requests", color: "var(--series-1)" },
                  { key: "errors", label: "Errors", color: "var(--series-2)" },
                ]}
                points={points}
                format={formatCompact}
                caption="Errors are responses with status 400 or above, including the gateway's own refusals."
              />
            </div>
          </Panel>

          <Panel>
            <div className="panel-body">
              <TimeSeriesChart
                title={`Latency per ${range.unit}, 95th percentile`}
                series={[{ key: "p95", label: "95th percentile", color: "var(--series-3)" }]}
                points={points}
                format={formatMs}
                caption="Time from the gateway receiving a request to it sending the response. Gaps are periods with no requests."
              />
            </div>
          </Panel>

          <div className="split">
            <Panel title="Busiest routes" description="Select a route to see only its traffic.">
              {routes.isPending ? <Loading /> : routeOptions.length === 0 ? <Empty title="No routes had traffic" /> : (
                <div className="table-wrap">
                  <table className="table">
                    <thead><tr>
                      <th scope="col">Route</th>
                      <th scope="col" className="num">Requests</th>
                      <th scope="col" className="num">Error rate</th>
                      <th scope="col" className="num">p95</th>
                    </tr></thead>
                    <tbody>
                      {routeOptions.slice(0, 10).map((r) => (
                        <tr key={`${r.organizationId}:${r.routeId}`} className="clickable"
                          onClick={() => update({ route: r.routeId, org: isPlatform ? String(r.organizationId) : undefined })}>
                          <td>
                            <button type="button" className="button quiet small" style={{ padding: 0, minHeight: 0, color: "var(--ink)" }}
                              aria-pressed={routeId === r.routeId}>
                              <code>{r.routeId}</code>
                            </button>
                            {showOrg && <span className="secondary">{names.get(r.organizationId) ?? `Organization ${r.organizationId}`}</span>}
                          </td>
                          <td className="num">{formatNumber(r.requests)}</td>
                          <td className="num">{formatPercent(r.requests ? r.errors / r.requests : 0)}</td>
                          <td className="num">{formatMs(r.p95LatencyMs)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </Panel>

            <Panel title="Outcomes" description="What the gateway did with each request.">
              <div className="panel-body">
                {outcomes.isPending ? <Loading /> : (
                  <BarList label="Requests by outcome" format={formatNumber}
                    bars={(outcomes.data ?? []).map((o) => ({
                      key: `${o.outcome}:${o.status}`, label: outcomeLabel(o.outcome, o.status), detail: String(o.status), value: o.count,
                    }))} />
                )}
              </div>
            </Panel>
          </div>
        </>
      )}
    </div>
  );
}
