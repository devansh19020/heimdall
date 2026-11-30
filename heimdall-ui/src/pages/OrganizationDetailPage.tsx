import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState, type FormEvent } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { ApiError } from "../api/client";
import { management } from "../api/management";
import type { Organization, OrganizationStatus, TenantAdmin } from "../api/types";
import { Icon } from "../components/Icon";
import { OrganizationStatusBadge } from "../components/OrganizationStatusBadge";
import { Badge, ConfirmDialog, Empty, ErrorNotice, Field, Loading, Notice, PageHeader, Panel, fieldErrors } from "../components/ui";
import { formatDateTime } from "../lib/format";

export function OrganizationDetailPage() {
  const id = Number(useParams().id);
  const organization = useQuery({
    queryKey: ["platform", "organization", id],
    queryFn: () => management.organization(id),
    enabled: Number.isInteger(id),
  });

  if (!Number.isInteger(id) || (organization.error instanceof ApiError && organization.error.status === 404)) {
    return <div className="page"><Empty title="There's no such organization" action={<Link to="/organizations" className="button">Back to organizations</Link>} /></div>;
  }
  if (organization.isPending) return <div className="page"><Loading /></div>;
  if (organization.error) return <div className="page"><ErrorNotice error={organization.error} /></div>;
  return <Detail org={organization.data} />;
}

function useInvalidateOrganization(id: number) {
  const queryClient = useQueryClient();
  return (updated?: Organization) => {
    if (updated) queryClient.setQueryData(["platform", "organization", id], updated);
    queryClient.invalidateQueries({ queryKey: ["platform", "organizations"] });
    queryClient.invalidateQueries({ queryKey: ["platform", "audit"] });
  };
}

function Detail({ org }: { org: Organization }) {
  const navigate = useNavigate();
  const refresh = useInvalidateOrganization(org.id);
  const [confirm, setConfirm] = useState<null | "suspend" | "delete">(null);

  const status = useMutation({
    mutationFn: (next: Exclude<OrganizationStatus, "DELETED">) => management.setOrganizationStatus(org.id, next),
    onSuccess: (updated) => { refresh(updated); setConfirm(null); },
  });
  const remove = useMutation({
    mutationFn: () => management.deleteOrganization(org.id),
    onSuccess: () => { refresh(); navigate("/organizations", { replace: true }); },
  });

  return (
    <div className="page">
      <PageHeader
        back={<Link to="/organizations" className="back-link"><Icon name="back" size={16} />Organizations</Link>}
        title={org.name}
        description={<>Routes under <code>/{org.slug}/</code>. Created {formatDateTime(org.createdAt)}.</>}
        actions={<>
          <Link to={`/traffic?org=${org.id}`} className="button">Traffic</Link>
          <Link to={`/audit?org=${org.id}`} className="button">Audit log</Link>
        </>}
      />

      <Panel title="Status" description="Only active organizations' routes and keys reach the gateway.">
        <div className="panel-body form">
          <div style={{ display: "flex", alignItems: "center", gap: 12, flexWrap: "wrap" }}>
            <OrganizationStatusBadge status={org.status} />
            {org.status !== "ACTIVE" && (
              <button type="button" className="button primary" disabled={status.isPending} onClick={() => status.mutate("ACTIVE")}>
                Activate
              </button>
            )}
            {org.status === "ACTIVE" && (
              <button type="button" className="button danger" onClick={() => { status.reset(); setConfirm("suspend"); }}>Suspend</button>
            )}
          </div>
          {org.status === "PENDING" && <Notice>Give it an administrator below, then activate it.</Notice>}
          {org.status === "SUSPENDED" && <Notice tone="warn">Its routes are offline and its administrator can't sign in until you activate it again.</Notice>}
          {confirm === null && <ErrorNotice error={status.error} title="The status didn't change." />}
        </div>
      </Panel>

      <RenamePanel org={org} />
      <TenantAdminPanel organizationId={org.id} />

      <Panel title="Delete organization" description="Its routes go offline and its administrator can no longer sign in. The record and its audit trail are kept.">
        <div className="panel-body">
          <button type="button" className="button danger" onClick={() => { remove.reset(); setConfirm("delete"); }}>
            <Icon name="trash" />Delete organization
          </button>
        </div>
      </Panel>

      <ConfirmDialog
        open={confirm === "suspend"}
        title={`Suspend ${org.name}?`}
        body={<p>Every route under <code>/{org.slug}/</code> stops working within seconds, and its administrator can't sign in. You can activate it again later.</p>}
        confirmLabel="Suspend organization"
        pending={status.isPending}
        error={status.error}
        onConfirm={() => status.mutate("SUSPENDED")}
        onClose={() => setConfirm(null)}
      />
      <ConfirmDialog
        open={confirm === "delete"}
        title={`Delete ${org.name}?`}
        body={<p>This can't be undone, and the path <code>/{org.slug}/</code> stays reserved.</p>}
        confirmLabel="Delete organization"
        requireText={org.slug}
        pending={remove.isPending}
        error={remove.error}
        onConfirm={() => remove.mutate()}
        onClose={() => setConfirm(null)}
      />
    </div>
  );
}

function RenamePanel({ org }: { org: Organization }) {
  const refresh = useInvalidateOrganization(org.id);
  const [name, setName] = useState(org.name);
  useEffect(() => setName(org.name), [org.name]);
  const rename = useMutation({
    mutationFn: () => management.renameOrganization(org.id, { name: name.trim(), slug: org.slug }),
    onSuccess: (updated) => refresh(updated),
  });
  const errors = fieldErrors(rename.error);
  return (
    <Panel title="Name">
      <form className="panel-body form" style={{ maxWidth: 520 }} onSubmit={(e) => { e.preventDefault(); rename.mutate(); }}>
        <Field label="Name" htmlFor="org-rename" error={errors.name}>
          <input id="org-rename" className="input" maxLength={150} value={name} onChange={(e) => setName(e.target.value)} />
        </Field>
        <ErrorNotice error={Object.keys(errors).length ? null : rename.error} title="The name wasn't saved." />
        <div className="form-actions">
          <button type="submit" className="button" disabled={rename.isPending || !name.trim() || name.trim() === org.name}>
            {rename.isPending ? "Saving…" : "Save name"}
          </button>
        </div>
      </form>
    </Panel>
  );
}

function TenantAdminPanel({ organizationId }: { organizationId: number }) {
  const queryClient = useQueryClient();
  const key = ["platform", "tenant-admin", organizationId];
  const admin = useQuery({
    queryKey: key,
    queryFn: async () => {
      try {
        return await management.tenantAdmin(organizationId);
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
  });
  const [confirmDelete, setConfirmDelete] = useState(false);
  const remove = useMutation({
    mutationFn: () => management.deleteTenantAdmin(organizationId),
    onSuccess: () => {
      queryClient.setQueryData(key, null);
      queryClient.invalidateQueries({ queryKey: ["platform", "audit"] });
      setConfirmDelete(false);
    },
  });

  return (
    <Panel title="Administrator" description="The one account that manages this organization's routes and keys.">
      {admin.isPending ? <Loading /> : admin.error ? <div className="panel-body"><ErrorNotice error={admin.error} /></div> : (
        <div className="panel-body form">
          {admin.data && (
            <div style={{ display: "flex", alignItems: "center", gap: 12, flexWrap: "wrap" }}>
              <strong>{admin.data.username}</strong>
              {admin.data.enabled ? <Badge tone="ok">Can sign in</Badge> : <Badge tone="warn">Disabled</Badge>}
              <button type="button" className="button small danger" style={{ marginLeft: "auto" }} onClick={() => { remove.reset(); setConfirmDelete(true); }}>
                Remove administrator
              </button>
            </div>
          )}
          <AdminForm organizationId={organizationId} existing={admin.data ?? null} />
        </div>
      )}
      <ConfirmDialog
        open={confirmDelete}
        title={`Remove ${admin.data?.username ?? "the administrator"}?`}
        body={<p>They're signed out everywhere and can't sign in again. The organization's routes keep working.</p>}
        confirmLabel="Remove administrator"
        pending={remove.isPending}
        error={remove.error}
        onConfirm={() => remove.mutate()}
        onClose={() => setConfirmDelete(false)}
      />
    </Panel>
  );
}

function AdminForm({ organizationId, existing }: { organizationId: number; existing: TenantAdmin | null }) {
  const queryClient = useQueryClient();
  const [username, setUsername] = useState(existing?.username ?? "");
  const [password, setPassword] = useState("");
  const [enabled, setEnabled] = useState(existing?.enabled ?? true);
  const [saved, setSaved] = useState(false);
  useEffect(() => { setUsername(existing?.username ?? ""); setEnabled(existing?.enabled ?? true); setPassword(""); }, [existing]);

  const save = useMutation({
    mutationFn: () => {
      const body = { username: username.trim(), password, enabled };
      return existing ? management.updateTenantAdmin(organizationId, body) : management.createTenantAdmin(organizationId, body);
    },
    onSuccess: (result) => {
      queryClient.setQueryData(["platform", "tenant-admin", organizationId], result);
      queryClient.invalidateQueries({ queryKey: ["platform", "audit"] });
      setPassword("");
      setSaved(true);
    },
  });
  const errors = fieldErrors(save.error);

  function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    save.mutate();
  }

  return (
    <form className="form" style={{ maxWidth: 520 }} onSubmit={submit} noValidate>
      {existing
        ? <p style={{ color: "var(--ink-2)", fontSize: "var(--text-sm)" }}>Saving changes sets a new password and signs them out everywhere.</p>
        : <Notice>This organization has no administrator yet.</Notice>}
      <Field label="Username" htmlFor="admin-username" error={errors.username}>
        <input id="admin-username" className="input" autoComplete="off" maxLength={100} value={username}
          onChange={(e) => { setUsername(e.target.value); setSaved(false); }} />
      </Field>
      <Field label={existing ? "New password" : "Password"} htmlFor="admin-password" error={errors.password}
        hint="At least 8 characters. Share it with them privately.">
        <input id="admin-password" className="input" type="password" autoComplete="new-password" minLength={8} maxLength={72}
          value={password} aria-describedby="admin-password-hint" onChange={(e) => { setPassword(e.target.value); setSaved(false); }} />
      </Field>
      <label className="check">
        <input type="checkbox" checked={enabled} onChange={(e) => { setEnabled(e.target.checked); setSaved(false); }} />
        <span>Can sign in</span>
      </label>
      <ErrorNotice error={Object.keys(errors).length ? null : save.error} title="The administrator wasn't saved." />
      <div className="form-actions">
        <button type="submit" className="button primary" disabled={save.isPending || !username.trim() || password.length < 8}>
          {save.isPending ? "Saving…" : existing ? "Save administrator" : "Create administrator"}
        </button>
        {saved && <span role="status" style={{ color: "var(--ok)", fontSize: "var(--text-sm)" }}>{existing ? "Administrator saved." : "Administrator created."}</span>}
      </div>
    </form>
  );
}
