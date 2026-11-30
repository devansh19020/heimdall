import { useQuery } from "@tanstack/react-query";
import { NavLink, Outlet } from "react-router";
import { management } from "../api/management";
import { endSession } from "../auth/session";
import { useSession } from "../auth/useSession";
import { Icon, type IconName } from "./Icon";

const time = new Intl.DateTimeFormat(undefined, { hour: "2-digit", minute: "2-digit" });

interface Item { to: string; label: string; icon: IconName }

const tenantNav: Item[] = [
  { to: "/traffic", label: "Traffic", icon: "traffic" },
  { to: "/requests", label: "Requests", icon: "requests" },
  { to: "/routes", label: "Routes", icon: "routes" },
  { to: "/api-keys", label: "API keys", icon: "key" },
  { to: "/audit", label: "Audit log", icon: "audit" },
  { to: "/organization", label: "Organization", icon: "settings" },
];

const platformNav: Item[] = [
  { to: "/traffic", label: "Traffic", icon: "traffic" },
  { to: "/requests", label: "Requests", icon: "requests" },
  { to: "/organizations", label: "Organizations", icon: "organization" },
  { to: "/audit", label: "Audit log", icon: "audit" },
];

export function Wordmark({ size = 26 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 32 32" aria-hidden="true">
      <rect width="32" height="32" rx="7" fill="var(--ink)" />
      <path d="M5 22 Q16 6 27 22" fill="none" stroke="var(--bridge)" strokeWidth="3" strokeLinecap="round" />
      <circle cx="16" cy="14" r="2.5" fill="var(--bridge)" />
    </svg>
  );
}

export function Shell() {
  const session = useSession();
  const isTenant = session?.role === "TENANT_ADMIN";
  const organization = useQuery({
    queryKey: ["tenant", "organization"],
    queryFn: management.ownOrganization,
    enabled: isTenant,
  });

  if (!session) return null;
  const nav = isTenant ? tenantNav : platformNav;

  return (
    <div className="shell">
      <a className="skip-link button" href="#main">Skip to content</a>
      <aside className="rail">
        <NavLink to="/traffic" className="wordmark" aria-label="Heimdall home">
          <Wordmark />
          <span>Heimdall</span>
        </NavLink>
        <div className="identity">
          {isTenant ? (
            <>
              <strong>{organization.data?.name ?? "Your organization"}</strong>
              <span>Routes under <code>/{organization.data?.slug ?? "…"}/</code></span>
            </>
          ) : (
            <>
              <strong>Platform</strong>
              <span>Every organization</span>
            </>
          )}
        </div>
        <nav className="nav" aria-label="Main">
          {nav.map((item) => (
            <NavLink key={item.to} to={item.to}>
              <Icon name={item.icon} />
              {item.label}
            </NavLink>
          ))}
        </nav>
        <div className="rail-footer">
          <div className="session-note">
            Signed in as <strong>{session.username}</strong>
            <br />Session ends at {time.format(new Date(session.expiresAt))}
          </div>
          <button type="button" className="button small" onClick={() => endSession("signed-out")}>
            <Icon name="signout" />Sign out
          </button>
        </div>
      </aside>
      <main id="main" className="main" tabIndex={-1}>
        <Outlet />
      </main>
    </div>
  );
}
