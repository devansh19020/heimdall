import { useSyncExternalStore } from "react";
import { management } from "../api/management";
import { ApiError } from "../api/client";
import { getSession, startSession, subscribe, type Session } from "./session";

export function useSession(): Session | null {
  return useSyncExternalStore(subscribe, getSession, getSession);
}

/** Signs in and starts the session. The gateway's service account can't use the console. */
export async function signIn(username: string, password: string): Promise<Session> {
  const response = await management.login(username, password);
  if (response.role === "GATEWAY_SERVICE") {
    throw new ApiError(403, "This account is for the gateway service. Sign in with an admin account.", {}, null);
  }
  const session: Session = {
    token: response.token,
    username,
    role: response.role,
    organizationId: response.organizationId,
    // A little early, so a request never leaves with a token about to expire.
    expiresAt: Date.now() + Math.max(0, response.expiresInSeconds - 15) * 1000,
  };
  startSession(session);
  return session;
}
