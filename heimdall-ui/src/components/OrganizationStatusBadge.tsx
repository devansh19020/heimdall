import type { OrganizationStatus } from "../api/types";
import { Badge } from "./ui";

const tones = { ACTIVE: "ok", PENDING: "neutral", SUSPENDED: "warn", DELETED: "danger" } as const;
const labels = { ACTIVE: "Active", PENDING: "Pending", SUSPENDED: "Suspended", DELETED: "Deleted" } as const;

export function OrganizationStatusBadge({ status }: { status: OrganizationStatus }) {
  return <Badge tone={tones[status]}>{labels[status]}</Badge>;
}
