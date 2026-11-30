import type { Role } from "../api/types";

/**
 * The signed-in user. Kept in memory only, never in localStorage or cookies, so a token can't
 * outlive the tab or be read back from storage. Reloading the page signs you out; tokens last
 * 15 minutes, after which the UI asks you to sign in again.
 */
export interface Session {
  token: string;
  username: string;
  role: Exclude<Role, "GATEWAY_SERVICE">;
  organizationId: number | null;
  expiresAt: number;
}

export type EndReason = "signed-out" | "expired" | "rejected";

type Listener = () => void;

let current: Session | null = null;
let lastEndReason: EndReason | null = null;
let expiryTimer: ReturnType<typeof setTimeout> | undefined;
const listeners = new Set<Listener>();

function emit() {
  for (const listener of listeners) listener();
}

export function getSession(): Session | null {
  return current;
}

export function getEndReason(): EndReason | null {
  return lastEndReason;
}

export function startSession(session: Session) {
  current = session;
  lastEndReason = null;
  clearTimeout(expiryTimer);
  expiryTimer = setTimeout(() => endSession("expired"), Math.max(0, session.expiresAt - Date.now()));
  emit();
}

export function endSession(reason: EndReason) {
  if (!current) return;
  current = null;
  lastEndReason = reason;
  clearTimeout(expiryTimer);
  emit();
}

export function subscribe(listener: Listener): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
