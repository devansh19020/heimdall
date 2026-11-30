import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useState, type FormEvent } from "react";
import { management } from "../api/management";
import type { ApiKey, ApiKeyCreated } from "../api/types";
import { Icon } from "../components/Icon";
import {
  Badge, Chips, ConfirmDialog, CopyButton, Dialog, Empty, ErrorNotice, Field, Loading, Notice, PageHeader, Panel, fieldErrors,
} from "../components/ui";
import { formatDateTime } from "../lib/format";
import { parseScopes } from "../lib/routeForm";

const statusTone = { ACTIVE: "ok", REVOKED: "danger", EXPIRED: "warn" } as const;
const statusLabel = { ACTIVE: "Active", REVOKED: "Revoked", EXPIRED: "Expired" } as const;

export function ApiKeysPage() {
  const keys = useQuery({ queryKey: ["tenant", "api-keys"], queryFn: management.apiKeys });
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState<ApiKeyCreated | null>(null);
  const [revoking, setRevoking] = useState<ApiKey | null>(null);
  const queryClient = useQueryClient();

  const revoke = useMutation({
    mutationFn: (id: number) => management.revokeApiKey(id),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["tenant", "api-keys"] });
      queryClient.invalidateQueries({ queryKey: ["tenant", "audit"] });
      setRevoking(null);
    },
  });

  const list = [...(keys.data ?? [])].sort((a, b) =>
    (a.status === "ACTIVE" ? 0 : 1) - (b.status === "ACTIVE" ? 0 : 1) || b.createdAt.localeCompare(a.createdAt));

  return (
    <div className="page">
      <PageHeader
        title="API keys"
        description={<>Clients send a key in the <code>X-API-Key</code> header to call routes that need one. A key's scopes decide which of those routes it can call.</>}
        actions={<button type="button" className="button primary" onClick={() => setCreating(true)}><Icon name="plus" />Create key</button>}
      />
      <ErrorNotice error={keys.error} title="Keys couldn't be loaded." />
      <Panel>
        {keys.isPending ? <Loading /> : list.length === 0 ? (
          <Empty title="No keys yet" action={<button type="button" className="button primary" onClick={() => setCreating(true)}><Icon name="plus" />Create key</button>}>
            Create a key for each client app, so you can revoke one without affecting the others.
          </Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead><tr>
                <th scope="col">Name</th><th scope="col">Key</th><th scope="col">Scopes</th>
                <th scope="col">Status</th><th scope="col">Created</th><th scope="col">Expires</th>
                <th scope="col"><span className="visually-hidden">Actions</span></th>
              </tr></thead>
              <tbody>
                {list.map((key) => (
                  <tr key={key.id}>
                    <td><strong>{key.name}</strong></td>
                    <td><code>hk_{key.keyPrefix}_…</code></td>
                    <td><Chips values={key.scopes} empty="No scopes" /></td>
                    <td>
                      <Badge tone={statusTone[key.status]}>{statusLabel[key.status]}</Badge>
                      {key.revokedAt && <span className="secondary">{formatDateTime(key.revokedAt)}</span>}
                    </td>
                    <td>{formatDateTime(key.createdAt)}</td>
                    <td>{key.expiresAt ? formatDateTime(key.expiresAt) : "Never"}</td>
                    <td style={{ textAlign: "right" }}>
                      {key.status === "ACTIVE" && (
                        <button type="button" className="button small danger" onClick={() => { revoke.reset(); setRevoking(key); }}>Revoke</button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>

      <CreateKeyDialog open={creating} onClose={() => setCreating(false)} onCreated={(result) => { setCreating(false); setCreated(result); }} />
      <NewKeyDialog created={created} onClose={() => setCreated(null)} />
      <ConfirmDialog
        open={revoking !== null}
        title={`Revoke ${revoking?.name ?? "key"}?`}
        body={<p>Clients using <code>hk_{revoking?.keyPrefix}_…</code> will be refused within seconds. A revoked key can't be turned back on.</p>}
        confirmLabel="Revoke key"
        pending={revoke.isPending}
        error={revoke.error}
        onConfirm={() => revoking && revoke.mutate(revoking.id)}
        onClose={() => setRevoking(null)}
      />
    </div>
  );
}

function CreateKeyDialog({ open, onClose, onCreated }: { open: boolean; onClose: () => void; onCreated: (result: ApiKeyCreated) => void }) {
  const id = useId();
  const queryClient = useQueryClient();
  const [name, setName] = useState("");
  const [scopes, setScopes] = useState("");
  const [expiry, setExpiry] = useState("90");

  const create = useMutation({
    mutationFn: () => management.createApiKey({
      name: name.trim(), scopes: parseScopes(scopes), expiresInDays: expiry === "never" ? null : Number(expiry),
    }),
    onSuccess: (result) => {
      queryClient.invalidateQueries({ queryKey: ["tenant", "api-keys"] });
      queryClient.invalidateQueries({ queryKey: ["tenant", "audit"] });
      setName(""); setScopes(""); setExpiry("90");
      onCreated(result);
    },
  });
  const errors = fieldErrors(create.error);

  function submit(event: FormEvent) {
    event.preventDefault();
    if (name.trim()) create.mutate();
  }

  return (
    <Dialog open={open} onClose={() => { create.reset(); onClose(); }} labelledBy={`${id}-title`}>
      <form onSubmit={submit} noValidate>
        <h2 id={`${id}-title`}>Create an API key</h2>
        <Field label="Name" htmlFor={`${id}-name`} hint="Who or what uses it, like “mobile app”." error={errors.name}>
          <input id={`${id}-name`} className="input" maxLength={100} required value={name} onChange={(e) => setName(e.target.value)} autoFocus />
        </Field>
        <Field label="Scopes" htmlFor={`${id}-scopes`} hint="Separate with spaces. Routes can require scopes; a key without them can only call routes that require none."
          error={errors.scopes ?? Object.entries(errors).find(([k]) => k.startsWith("scopes"))?.[1]}>
          <input id={`${id}-scopes`} className="input mono" placeholder="orders:read orders:write" spellCheck={false}
            value={scopes} onChange={(e) => setScopes(e.target.value)} />
        </Field>
        <Field label="Expires" htmlFor={`${id}-expiry`}>
          <select id={`${id}-expiry`} className="select" value={expiry} onChange={(e) => setExpiry(e.target.value)}>
            <option value="30">In 30 days</option>
            <option value="90">In 90 days</option>
            <option value="365">In a year</option>
            <option value="never">Never</option>
          </select>
        </Field>
        <ErrorNotice error={Object.keys(errors).length ? null : create.error} />
        <div className="form-actions">
          <button type="button" className="button" onClick={() => { create.reset(); onClose(); }}>Cancel</button>
          <button type="submit" className="button primary" disabled={create.isPending || !name.trim()}>
            {create.isPending ? "Creating…" : "Create key"}
          </button>
        </div>
      </form>
    </Dialog>
  );
}

/** The only time the full key is ever shown. */
function NewKeyDialog({ created, onClose }: { created: ApiKeyCreated | null; onClose: () => void }) {
  const id = useId();
  return (
    <Dialog open={created !== null} onClose={onClose} labelledBy={`${id}-title`}>
      {created && (
        <div>
          <h2 id={`${id}-title`}>Copy your new key</h2>
          <Notice tone="warn">This is the only time the key is shown. Store it somewhere safe now; if it's lost, create a new one.</Notice>
          <div className="secret-box">
            <code>{created.key}</code>
            <CopyButton value={created.key} />
          </div>
          <p>Send it as <code>X-API-Key: {created.key.slice(0, 16)}…</code> on requests to routes that need a key.</p>
          <div className="form-actions">
            <button type="button" className="button primary" onClick={onClose}>I've stored the key</button>
          </div>
        </div>
      )}
    </Dialog>
  );
}
