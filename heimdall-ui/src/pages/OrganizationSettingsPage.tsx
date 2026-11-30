import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState, type FormEvent } from "react";
import { management } from "../api/management";
import { OrganizationStatusBadge } from "../components/OrganizationStatusBadge";
import { ErrorNotice, Field, Loading, PageHeader, Panel, fieldErrors } from "../components/ui";

export function OrganizationSettingsPage() {
  const queryClient = useQueryClient();
  const organization = useQuery({ queryKey: ["tenant", "organization"], queryFn: management.ownOrganization });
  const [name, setName] = useState("");
  const [saved, setSaved] = useState(false);
  useEffect(() => { if (organization.data) setName(organization.data.name); }, [organization.data]);

  const rename = useMutation({
    mutationFn: () => management.renameOwnOrganization(name.trim()),
    onSuccess: (updated) => {
      queryClient.setQueryData(["tenant", "organization"], updated);
      queryClient.invalidateQueries({ queryKey: ["tenant", "audit"] });
      setSaved(true);
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    rename.mutate();
  }

  if (organization.isPending) return <div className="page"><Loading /></div>;
  const org = organization.data;

  return (
    <div className="page">
      <PageHeader title="Organization" description="Your organization's name and the path its routes live under." />
      <ErrorNotice error={organization.error} />
      {org && (
        <Panel>
          <form className="panel-body form" onSubmit={submit} style={{ maxWidth: 520 }}>
            <div><OrganizationStatusBadge status={org.status} /></div>
            <Field label="Name" htmlFor="org-name" error={fieldErrors(rename.error).name}>
              <input id="org-name" className="input" maxLength={150} value={name} onChange={(e) => { setName(e.target.value); setSaved(false); }} />
            </Field>
            <Field label="Path" htmlFor="org-slug" hint="Every route starts with this path. It's fixed, so links to your APIs never break.">
              <input id="org-slug" className="input mono" readOnly value={`/${org.slug}/`} aria-describedby="org-slug-hint" />
            </Field>
            <ErrorNotice error={Object.keys(fieldErrors(rename.error)).length ? null : rename.error} title="The name wasn't saved." />
            <div className="form-actions">
              <button type="submit" className="button primary" disabled={rename.isPending || !name.trim() || name.trim() === org.name}>
                {rename.isPending ? "Saving…" : "Save name"}
              </button>
              {saved && <span role="status" style={{ color: "var(--ok)", fontSize: "var(--text-sm)" }}>Name saved.</span>}
            </div>
          </form>
        </Panel>
      )}
    </div>
  );
}
