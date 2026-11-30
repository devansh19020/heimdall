import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useState, type FormEvent } from "react";
import { Link, useNavigate } from "react-router";
import { management } from "../api/management";
import { Icon } from "../components/Icon";
import { OrganizationStatusBadge } from "../components/OrganizationStatusBadge";
import { Dialog, Empty, ErrorNotice, Field, Loading, PageHeader, Panel, fieldErrors } from "../components/ui";
import { formatDateTime } from "../lib/format";

export function slugify(name: string): string {
  return name.toLowerCase().normalize("NFKD").replace(/[̀-ͯ]/g, "")
    .replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 100);
}

export function OrganizationsPage() {
  const organizations = useQuery({ queryKey: ["platform", "organizations"], queryFn: management.organizations });
  const [creating, setCreating] = useState(false);
  const navigate = useNavigate();
  const list = [...(organizations.data ?? [])].sort((a, b) => a.name.localeCompare(b.name));

  return (
    <div className="page">
      <PageHeader
        title="Organizations"
        description="Each organization manages its own routes and keys under its own path on the gateway."
        actions={<button type="button" className="button primary" onClick={() => setCreating(true)}><Icon name="plus" />New organization</button>}
      />
      <ErrorNotice error={organizations.error} title="Organizations couldn't be loaded." />
      <Panel>
        {organizations.isPending ? <Loading /> : list.length === 0 ? (
          <Empty title="No organizations yet" action={<button type="button" className="button primary" onClick={() => setCreating(true)}><Icon name="plus" />New organization</button>}>
            Create one, give it an administrator, then activate it so its routes go live.
          </Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th scope="col">Name</th><th scope="col">Path</th><th scope="col">Status</th><th scope="col">Created</th></tr></thead>
              <tbody>
                {list.map((org) => (
                  <tr key={org.id} className="clickable" onClick={() => navigate(`/organizations/${org.id}`)}>
                    <td><Link to={`/organizations/${org.id}`} onClick={(e) => e.stopPropagation()}><strong>{org.name}</strong></Link></td>
                    <td><code>/{org.slug}/</code></td>
                    <td><OrganizationStatusBadge status={org.status} /></td>
                    <td>{formatDateTime(org.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      <CreateOrganizationDialog open={creating} onClose={() => setCreating(false)} />
    </div>
  );
}

function CreateOrganizationDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const id = useId();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [slugEdited, setSlugEdited] = useState(false);

  const create = useMutation({
    mutationFn: () => management.createOrganization({ name: name.trim(), slug }),
    onSuccess: (org) => {
      queryClient.invalidateQueries({ queryKey: ["platform", "organizations"] });
      setName(""); setSlug(""); setSlugEdited(false);
      onClose();
      navigate(`/organizations/${org.id}`);
    },
  });
  const errors = fieldErrors(create.error);

  function submit(event: FormEvent) {
    event.preventDefault();
    create.mutate();
  }

  return (
    <Dialog open={open} onClose={() => { create.reset(); onClose(); }} labelledBy={`${id}-title`}>
      <form onSubmit={submit} noValidate>
        <h2 id={`${id}-title`}>New organization</h2>
        <p>It starts as pending. Its routes only go live once you activate it.</p>
        <Field label="Name" htmlFor={`${id}-name`} error={errors.name}>
          <input id={`${id}-name`} className="input" maxLength={150} value={name} autoFocus
            onChange={(e) => { setName(e.target.value); if (!slugEdited) setSlug(slugify(e.target.value)); }} />
        </Field>
        <Field label="Path" htmlFor={`${id}-slug`} error={errors.slug}
          hint="Lowercase letters, digits and hyphens. Every route of this organization starts with it, and it can't change later.">
          <div className="input-affix">
            <span>/</span>
            <input id={`${id}-slug`} className="input mono" maxLength={100} value={slug} spellCheck={false}
              aria-describedby={`${id}-slug-hint`}
              onChange={(e) => { setSlug(e.target.value.toLowerCase()); setSlugEdited(true); }} />
          </div>
        </Field>
        <ErrorNotice error={Object.keys(errors).length ? null : create.error} />
        <div className="form-actions">
          <button type="button" className="button" onClick={() => { create.reset(); onClose(); }}>Cancel</button>
          <button type="submit" className="button primary" disabled={create.isPending || !name.trim() || !slug}>
            {create.isPending ? "Creating…" : "Create organization"}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
