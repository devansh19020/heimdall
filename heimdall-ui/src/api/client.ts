import { endSession, getSession } from "../auth/session";
import type { ErrorBody } from "./types";

declare const __MANAGEMENT_URL__: string;
declare const __ANALYTICS_URL__: string;

export const MANAGEMENT_URL = typeof __MANAGEMENT_URL__ === "string" ? __MANAGEMENT_URL__ : "http://localhost:8081";
export const ANALYTICS_URL = typeof __ANALYTICS_URL__ === "string" ? __ANALYTICS_URL__ : "http://localhost:8082";

/** A failed call. correlationId is the reference to quote: it is in the audit log and service logs. */
export class ApiError extends Error {
  readonly status: number;
  readonly fieldErrors: Record<string, string>;
  readonly correlationId: string | null;

  constructor(status: number, message: string, fieldErrors: Record<string, string>, correlationId: string | null) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.fieldErrors = fieldErrors;
    this.correlationId = correlationId;
  }
}

export type Query = Record<string, string | number | boolean | null | undefined>;

interface Options {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  body?: unknown;
  query?: Query;
  signal?: AbortSignal;
  /** Login is the only call made without a token. */
  anonymous?: boolean;
}

export function buildUrl(base: string, path: string, query?: Query): string {
  const url = new URL(path, base);
  if (query) {
    for (const [key, value] of Object.entries(query)) {
      if (value !== undefined && value !== null && value !== "") url.searchParams.set(key, String(value));
    }
  }
  return url.toString();
}

export async function request<T>(base: string, path: string, options: Options = {}): Promise<T> {
  const correlationId = crypto.randomUUID();
  const headers: Record<string, string> = { Accept: "application/json", "X-Correlation-ID": correlationId };
  const session = getSession();

  if (!options.anonymous) {
    if (!session) throw new ApiError(401, "You are signed out.", {}, null);
    headers.Authorization = `Bearer ${session.token}`;
  }
  if (options.body !== undefined) headers["Content-Type"] = "application/json";

  let response: Response;
  try {
    response = await fetch(buildUrl(base, path, options.query), {
      method: options.method ?? "GET",
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
      credentials: "omit",
      cache: "no-store",
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError") throw error;
    throw new ApiError(0, `Can't reach ${new URL(base).host}. Check that the service is running.`, {}, correlationId);
  }

  const reference = response.headers.get("X-Correlation-ID") ?? correlationId;

  if (!response.ok) {
    let body: Partial<ErrorBody> = {};
    try {
      body = (await response.json()) as ErrorBody;
    } catch {
      // not JSON
    }
    // A rejected token (expired, revoked, or the user changed): the session is over.
    if (response.status === 401 && !options.anonymous && session) {
      endSession("rejected");
    }
    throw new ApiError(
      response.status,
      body.message || defaultMessage(response.status),
      body.errors ?? {},
      reference,
    );
  }

  if (response.status === 204) return undefined as T;
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

function defaultMessage(status: number): string {
  if (status === 403) return "Your account can't do that.";
  if (status === 404) return "That no longer exists.";
  if (status === 429) return "Too many attempts. Wait a few minutes and try again.";
  if (status >= 500) return "The service hit an error. Try again, and quote the reference if it keeps happening.";
  return `The request failed (${status}).`;
}
