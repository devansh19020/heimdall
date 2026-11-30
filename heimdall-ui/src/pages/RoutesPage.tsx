import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router";
import { management } from "../api/management";
import type { Route } from "../api/types";
import { Icon } from "../components/Icon";
import { RouteBridge } from "../components/RouteBridge";
import { Empty, ErrorNotice, Loading, PageHeader, Panel } from "../components/ui";
import { formatRelative } from "../lib/format";

export function RoutesPage() {
  const routes = useQuery({ queryKey: ["tenant", "routes"], queryFn: management.routes });
  const organization = useQuery({ queryKey: ["tenant", "organization"], queryFn: management.ownOrganization });
  const slug = organization.data?.slug;
  const sorted = [...(routes.data ?? [])].sort((a, b) => a.pathPattern.localeCompare(b.pathPattern));

  return (
    <div className="page">
      <PageHeader
        title="Routes"
        description={<>What the gateway forwards for {slug ? <code>/{slug}/</code> : "your organization"}, and the checks on the way. Changes reach every gateway within seconds.</>}
        actions={<Link to="/routes/new" className="button primary"><Icon name="plus" />New route</Link>}
      />
      <ErrorNotice error={routes.error} title="Routes couldn't be loaded." />
      <Panel>
        {routes.isPending ? <Loading /> : sorted.length === 0 ? (
          <Empty title="No routes yet" action={<Link to="/routes/new" className="button primary"><Icon name="plus" />New route</Link>}>
            A route tells the gateway where to send requests under {slug ? <code>/{slug}/</code> : "your path"}. Create one to start forwarding traffic.
          </Empty>
        ) : (
          <ul className="route-list">
            {sorted.map((route) => <RouteItem key={route.id} route={route} />)}
          </ul>
        )}
      </Panel>
    </div>
  );
}

function RouteItem({ route }: { route: Route }) {
  const queryClient = useQueryClient();
  const toggle = useMutation({
    mutationFn: (active: boolean) => management.setRouteActive(route.id, active),
    onSuccess: (updated) => {
      queryClient.setQueryData<Route[]>(["tenant", "routes"], (list) => list?.map((r) => (r.id === updated.id ? updated : r)));
      queryClient.invalidateQueries({ queryKey: ["tenant", "route", route.id] });
      queryClient.invalidateQueries({ queryKey: ["tenant", "audit"] });
    },
  });

  return (
    <li className="route-item">
      <div className="route-item-head">
        <h3><Link to={`/routes/${route.id}`}>{route.name}</Link></h3>
        <span className="meta"><code>{route.routeId}</code>, version {route.configurationVersion}, changed {formatRelative(route.updatedAt)}</span>
        <div className="tools">
          <label className="switch">
            <input type="checkbox" checked={route.active} disabled={toggle.isPending}
              onChange={(e) => toggle.mutate(e.target.checked)} aria-describedby={`route-${route.id}-state`} />
            <span id={`route-${route.id}-state`}>{route.active ? "Active" : "Off"}</span>
          </label>
          <Link to={`/routes/${route.id}`} className="button small">Edit</Link>
        </div>
      </div>
      <RouteBridge route={route} />
      {toggle.error && <ErrorNotice error={toggle.error} title={route.active ? "Couldn't turn the route off." : "Couldn't turn the route on."} />}
    </li>
  );
}
