import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { management } from "../api/management";
import type { Route } from "../api/types";
import { Icon } from "../components/Icon";
import { RouteBridge } from "../components/RouteBridge";
import {
  ConfirmDialog, Empty, ErrorNotice, Field, Loading, PageHeader, Panel, describedBy, fieldErrors,
} from "../components/ui";
import { formatDateTime } from "../lib/format";
import {
  emptyRouteForm, formToRequest, METHODS, newRuleKey, parseScopes, routeToForm, validateRouteForm,
  type RouteFormState, type RuleState,
} from "../lib/routeForm";

export function RouteEditorPage() {
  const { id } = useParams();
  const routeId = id ? Number(id) : null;
  const organization = useQuery({ queryKey: ["tenant", "organization"], queryFn: management.ownOrganization });
  const route = useQuery({
    queryKey: ["tenant", "route", routeId],
    queryFn: () => management.route(routeId!),
    enabled: routeId !== null && Number.isInteger(routeId),
  });

  if (routeId !== null && !Number.isInteger(routeId)) {
    return <div className="page"><Empty title="There's no such route" action={<Link to="/routes" className="button">Back to routes</Link>} /></div>;
  }
  if (organization.isPending || (routeId !== null && route.isPending)) return <div className="page"><Loading /></div>;
  if (route.error) {
    return <div className="page"><ErrorNotice error={route.error} title="This route couldn't be loaded." /><Link to="/routes" className="button">Back to routes</Link></div>;
  }
  return <RouteEditor key={route.data?.configurationVersion ?? "new"} slug={organization.data?.slug} route={route.data ?? null} />;
}

function RouteEditor({ slug, route }: { slug: string | undefined; route: Route | null }) {
  const isNew = route === null;
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [form, setForm] = useState<RouteFormState>(() => (route ? routeToForm(route) : emptyRouteForm(slug)));
  const [localErrors, setLocalErrors] = useState<Record<string, string>>({});
  const [confirmDelete, setConfirmDelete] = useState(false);

  const save = useMutation({
    mutationFn: () => (isNew ? management.createRoute(formToRequest(form)) : management.updateRoute(route!.id, formToRequest(form))),
    onSuccess: (saved) => {
      // Show the saved route at once; the refetch then confirms it.
      queryClient.setQueryData<Route[]>(["tenant", "routes"], (list) =>
        list && (list.some((r) => r.id === saved.id) ? list.map((r) => (r.id === saved.id ? saved : r)) : [...list, saved]));
      queryClient.invalidateQueries({ queryKey: ["tenant", "routes"] });
      queryClient.invalidateQueries({ queryKey: ["tenant", "versions", saved.routeId] });
      queryClient.invalidateQueries({ queryKey: ["tenant", "audit"] });
      queryClient.setQueryData(["tenant", "route", saved.id], saved);
      navigate(isNew ? `/routes/${saved.id}` : "/routes", { replace: isNew });
    },
  });

  const remove = useMutation({
    mutationFn: () => management.deleteRoute(route!.id),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["tenant", "routes"] });
      queryClient.invalidateQueries({ queryKey: ["tenant", "audit"] });
      queryClient.removeQueries({ queryKey: ["tenant", "route", route!.id] });
      navigate("/routes", { replace: true });
    },
  });

  const errors = { ...fieldErrors(save.error), ...localErrors };
  const set = <K extends keyof RouteFormState>(key: K, value: RouteFormState[K]) => setForm((f) => ({ ...f, [key]: value }));

  useEffect(() => {
    if (Object.keys(localErrors).length) setLocalErrors(validateRouteForm(form, slug, isNew));
    // Re-check as the user fixes things, once a save has been tried.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [form]);

  function submit(event: FormEvent) {
    event.preventDefault();
    const found = validateRouteForm(form, slug, isNew);
    setLocalErrors(found);
    if (Object.keys(found).length === 0) save.mutate();
    else document.getElementById(`route-${Object.keys(found)[0]!.replace(/\W+/g, "-")}`)?.focus();
  }

  const preview = formToRequest(form);
  const input = (name: string, hasHint = false) => ({
    id: `route-${name}`,
    "aria-invalid": errors[name] ? true : undefined,
    "aria-describedby": describedBy(`route-${name}`, hasHint, errors[name]),
  });

  return (
    <div className="page">
      <PageHeader
        back={<Link to="/routes" className="back-link"><Icon name="back" size={16} />Routes</Link>}
        title={isNew ? "New route" : route!.name}
        description={isNew
          ? "Requests that match the path are sent to the target, after the checks you choose."
          : <>Version {route!.configurationVersion}, last changed {formatDateTime(route!.updatedAt)}. Saving creates a new version.</>}
      />

      <form className="panel" onSubmit={submit} noValidate>
        <div className="preview" aria-live="polite">
          <p>How the gateway will handle it</p>
          <RouteBridge route={{ ...preview, responseTimeoutMs: preview.responseTimeoutMs || 0, requestsPerMinute: Number.isFinite(preview.requestsPerMinute) ? preview.requestsPerMinute : null, headerRules: preview.headerRules }} />
        </div>

        <Section title="Name" description="How the route appears here and in traffic reports.">
          <div className="row">
            <Field label="Name" htmlFor="route-name" error={errors.name}>
              <input className="input" maxLength={200} value={form.name} onChange={(e) => set("name", e.target.value)} {...input("name")} />
            </Field>
            <Field label="Route ID" htmlFor="route-routeId" error={errors.routeId}
              hint={isNew ? "Used in reports and the audit log. It can't change later." : "Fixed when the route was created."}>
              <input className="input mono" maxLength={100} value={form.routeId} readOnly={!isNew}
                onChange={(e) => set("routeId", e.target.value.toLowerCase())} {...input("routeId", true)} />
            </Field>
          </div>
        </Section>

        <Section title="Requests" description="Which incoming requests this route takes.">
          <Field label="Path pattern" htmlFor="route-pathPattern" error={errors.pathPattern}
            hint={<><code>*</code> matches one segment, <code>**</code> any number, <code>{"{id}"}</code> a named one. The most specific route wins.</>}>
            <input className="input mono" maxLength={500} value={form.pathPattern} spellCheck={false}
              onChange={(e) => set("pathPattern", e.target.value)} {...input("pathPattern", true)} />
          </Field>
          <div className="field">
            <span className="label" id="route-methods-label">Methods</span>
            <div className="method-picker" role="group" aria-labelledby="route-methods-label" id="route-allowedMethods">
              {METHODS.map((method) => (
                <label key={method}>
                  <input type="checkbox" checked={form.allowedMethods.includes(method)}
                    onChange={(e) => set("allowedMethods", e.target.checked
                      ? [...form.allowedMethods, method] : form.allowedMethods.filter((m) => m !== method))} />
                  {method}
                </label>
              ))}
            </div>
            {errors.allowedMethods && <span className="error" role="alert">{errors.allowedMethods}</span>}
          </div>
        </Section>

        <Section title="Target" description="Where matching requests are sent. The part of the path matched by * or ** is added after the target path.">
          <Field label="Target URL" htmlFor="route-targetBaseUrl" error={errors.targetBaseUrl}
            hint="Private and loopback addresses are refused unless the platform allows them.">
            <input className="input mono" maxLength={1000} placeholder="https://orders.internal.example.com" value={form.targetBaseUrl}
              spellCheck={false} onChange={(e) => set("targetBaseUrl", e.target.value)} {...input("targetBaseUrl", true)} />
          </Field>
          <div className="row">
            <Field label="Target path" htmlFor="route-targetPathPrefix" error={errors.targetPathPrefix}>
              <input className="input mono" maxLength={500} value={form.targetPathPrefix} spellCheck={false}
                onChange={(e) => set("targetPathPrefix", e.target.value)} {...input("targetPathPrefix")} />
            </Field>
            <Field label="Timeout (ms)" htmlFor="route-responseTimeoutMs" error={errors.responseTimeoutMs}
              hint="How long the target has to start answering.">
              <input className="input" inputMode="numeric" value={form.responseTimeoutMs}
                onChange={(e) => set("responseTimeoutMs", e.target.value)} {...input("responseTimeoutMs", true)} />
            </Field>
          </div>
        </Section>

        <Section title="Access" description="Who may call the route.">
          <div className="field" role="radiogroup" aria-label="Access">
            <label className="check">
              <input type="radio" name="authMode" checked={form.authMode === "NONE"} onChange={() => set("authMode", "NONE")} />
              <span>Anyone<small>No key needed. Keys sent anyway are ignored.</small></span>
            </label>
            <label className="check">
              <input type="radio" name="authMode" checked={form.authMode === "API_KEY"} onChange={() => set("authMode", "API_KEY")} />
              <span>Clients with an API key<small>Requests need an <code>X-API-Key</code> header with one of your organization's keys.</small></span>
            </label>
          </div>
          {form.authMode === "API_KEY" && (
            <Field label="Required scopes" htmlFor="route-requiredScopes" error={errors.requiredScopes}
              hint={`The key must have all of these. Separate with spaces. ${parseScopes(form.scopes).length ? "" : "Leave blank to accept any key."}`}>
              <input className="input mono" value={form.scopes} placeholder="orders:read" spellCheck={false}
                onChange={(e) => set("scopes", e.target.value)} {...input("requiredScopes", true)} />
            </Field>
          )}
        </Section>

        <Section title="Limits" description="Protect the target from too many or repeated requests.">
          <Field label="Requests per minute" htmlFor="route-requestsPerMinute" error={errors.requestsPerMinute}
            hint="Per client: per API key, or per IP address without one. Blank means no limit.">
            <input className="input" inputMode="numeric" style={{ maxWidth: 200 }} value={form.requestsPerMinute}
              onChange={(e) => set("requestsPerMinute", e.target.value)} {...input("requestsPerMinute", true)} />
          </Field>
          <label className="check">
            <input type="checkbox" checked={form.idempotencyEnabled} onChange={(e) => set("idempotencyEnabled", e.target.checked)} />
            <span>Make POST requests safe to retry<small>Clients must send an <code>Idempotency-Key</code> header. A retry with the same key gets the first response again instead of running twice.</small></span>
          </label>
        </Section>

        <Section title="Headers" description="Add or remove headers on the way to the target, or on the way back to the client.">
          <HeaderRules rules={form.headerRules} errors={errors} onChange={(rules) => set("headerRules", rules)} />
        </Section>

        <Section title="Status" description="An inactive route stays saved but the gateway stops matching it.">
          <label className="check">
            <input type="checkbox" checked={form.active} onChange={(e) => set("active", e.target.checked)} />
            <span>Active</span>
          </label>
        </Section>

        <div className="section">
          <div />
          <div className="form" style={{ gap: 12 }}>
            {save.error && <ErrorNotice error={save.error} title="The route wasn't saved." />}
            {Object.keys(localErrors).length > 0 && !save.error && (
              <div className="notice danger" role="alert"><Icon name="alert" />Fix the highlighted fields, then save again.</div>
            )}
            <div className="form-actions">
              <button type="submit" className="button primary" disabled={save.isPending}>
                {save.isPending ? "Saving…" : isNew ? "Create route" : "Save changes"}
              </button>
              <Link to="/routes" className="button quiet">Cancel</Link>
            </div>
          </div>
        </div>
      </form>

      {!isNew && (
        <>
          <Versions routeId={route!.routeId} />
          <Panel title="Delete route" description="The gateway stops matching it right away. Its versions and audit entries are kept.">
            <div className="panel-body">
              <button type="button" className="button danger" onClick={() => setConfirmDelete(true)}>
                <Icon name="trash" />Delete route
              </button>
            </div>
          </Panel>
          <ConfirmDialog
            open={confirmDelete}
            title={`Delete ${route!.name}?`}
            body={<p>Requests to <code>{route!.pathPattern}</code> will get 404 from the gateway within seconds. This can't be undone.</p>}
            confirmLabel="Delete route"
            requireText={route!.routeId}
            pending={remove.isPending}
            error={remove.error}
            onConfirm={() => remove.mutate()}
            onClose={() => { setConfirmDelete(false); remove.reset(); }}
          />
        </>
      )}
    </div>
  );
}

function Section({ title, description, children }: { title: string; description?: string; children: ReactNode }) {
  return (
    <div className="section">
      <header>
        <h2>{title}</h2>
        {description && <p>{description}</p>}
      </header>
      <div className="form">{children}</div>
    </div>
  );
}

function HeaderRules({ rules, errors, onChange }: {
  rules: RuleState[]; errors: Record<string, string>; onChange: (rules: RuleState[]) => void;
}) {
  const update = (key: string, changes: Partial<RuleState>) => onChange(rules.map((r) => (r.key === key ? { ...r, ...changes } : r)));
  return (
    <div className="rules">
      {rules.length === 0 && <p className="hint" style={{ color: "var(--ink-2)", fontSize: "var(--text-sm)" }}>No header changes.</p>}
      {rules.map((rule, i) => {
        const nameError = errors[`headerRules[${i}].headerName`];
        const valueError = errors[`headerRules[${i}].headerValue`];
        const hidden = rule.valueMasked && rule.direction === "REQUEST" && rule.action === "ADD";
        return (
          <div key={rule.key} className="rule-row">
            <select className="select" aria-label={`Rule ${i + 1} direction`} value={rule.direction}
              onChange={(e) => update(rule.key, { direction: e.target.value as RuleState["direction"] })}>
              <option value="REQUEST">To target</option>
              <option value="RESPONSE">To client</option>
            </select>
            <select className="select" aria-label={`Rule ${i + 1} action`} value={rule.action}
              onChange={(e) => update(rule.key, { action: e.target.value as RuleState["action"] })}>
              <option value="ADD">Set</option>
              <option value="REMOVE">Remove</option>
            </select>
            <div className="field">
              <input id={`route-headerRules-${i}-headerName`} className="input mono" placeholder="Header name" maxLength={200}
                aria-label={`Rule ${i + 1} header name`} aria-invalid={nameError ? true : undefined} value={rule.headerName}
                onChange={(e) => update(rule.key, { headerName: e.target.value })} spellCheck={false} />
              {nameError && <span className="error">{nameError}</span>}
            </div>
            <div className="field">
              {rule.action === "ADD" ? (
                <input id={`route-headerRules-${i}-headerValue`} className="input mono" maxLength={2000}
                  placeholder={hidden ? "Hidden (leave blank to keep)" : "Value"}
                  type={rule.direction === "REQUEST" ? "password" : "text"} autoComplete="off"
                  aria-label={`Rule ${i + 1} header value`} aria-invalid={valueError ? true : undefined} value={rule.headerValue}
                  onChange={(e) => update(rule.key, { headerValue: e.target.value })} spellCheck={false} />
              ) : <span className="hint" style={{ color: "var(--ink-2)", fontSize: "var(--text-sm)", paddingTop: 9 }}>Removed if present</span>}
              {valueError && <span className="error">{valueError}</span>}
            </div>
            <button type="button" className="button quiet" aria-label={`Remove rule ${i + 1}`}
              onClick={() => onChange(rules.filter((r) => r.key !== rule.key))}>
              <Icon name="cross" />
            </button>
          </div>
        );
      })}
      <div>
        <button type="button" className="button small" onClick={() => onChange([...rules, {
          key: newRuleKey(), direction: "REQUEST", action: "ADD", headerName: "", headerValue: "", valueMasked: false,
        }])}>
          <Icon name="plus" />Add header rule
        </button>
      </div>
      {rules.some((r) => r.direction === "REQUEST" && r.action === "ADD") && (
        <p style={{ color: "var(--ink-2)", fontSize: "var(--text-sm)" }}>
          Values set on requests to the target are stored but never shown again, so they're safe for upstream credentials.
        </p>
      )}
    </div>
  );
}

function Versions({ routeId }: { routeId: string }) {
  const versions = useQuery({ queryKey: ["tenant", "versions", routeId], queryFn: () => management.routeVersions(routeId) });
  const sorted = [...(versions.data ?? [])].sort((a, b) => b.versionNumber - a.versionNumber);
  return (
    <Panel title="Version history" description="Every saved change, newest first. Hidden header values are left out.">
      <ErrorNotice error={versions.error} />
      {versions.isPending ? <Loading /> : (
        <ul className="versions">
          {sorted.map((version) => (
            <li key={version.id}>
              <details>
                <summary>
                  <b>Version {version.versionNumber}</b>
                  <span>{changeLabel(version.changeType)}</span>
                  <span>{formatDateTime(version.createdAt)}</span>
                </summary>
                <pre>{pretty(version.configurationSnapshot)}</pre>
              </details>
            </li>
          ))}
        </ul>
      )}
    </Panel>
  );
}

function changeLabel(type: string) {
  return ({ CREATED: "Created", UPDATED: "Edited", ACTIVATED: "Turned on", DEACTIVATED: "Turned off", DELETED: "Deleted" } as Record<string, string>)[type] ?? type;
}

function pretty(snapshot: string) {
  try {
    return JSON.stringify(JSON.parse(snapshot), null, 2);
  } catch {
    return snapshot;
  }
}
