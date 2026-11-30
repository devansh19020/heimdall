import { useQuery } from "@tanstack/react-query";
import { management } from "../api/management";

/** Platform admins pick which organization's traffic to look at, or all of them. */
export function OrganizationSelect({ value, onChange }: { value?: number; onChange: (id?: number) => void }) {
  const organizations = useQuery({ queryKey: ["platform", "organizations"], queryFn: management.organizations });
  return (
    <select className="select" aria-label="Organization" value={value ?? ""}
      onChange={(e) => onChange(e.target.value ? Number(e.target.value) : undefined)}>
      <option value="">All organizations</option>
      {(organizations.data ?? []).map((org) => <option key={org.id} value={org.id}>{org.name}</option>)}
    </select>
  );
}

export function useOrganizationNames(enabled: boolean) {
  const organizations = useQuery({ queryKey: ["platform", "organizations"], queryFn: management.organizations, enabled });
  const names = new Map<number, string>();
  for (const org of organizations.data ?? []) names.set(org.id, org.name);
  return names;
}
