import { afterEach, describe, expect, it, vi } from "vitest";
import { endSession, getEndReason, getSession, startSession } from "../auth/session";
import { ApiError, buildUrl, request } from "./client";

function respond(status: number, body?: unknown, headers: Record<string, string> = {}) {
  return vi.fn().mockResolvedValue(new Response(body === undefined ? null : JSON.stringify(body), {
    status, headers: { "Content-Type": "application/json", ...headers },
  }));
}

function signIn() {
  startSession({ token: "token-1", username: "admin", role: "TENANT_ADMIN", organizationId: 7, expiresAt: Date.now() + 60_000 });
}

afterEach(() => {
  endSession("signed-out");
  vi.unstubAllGlobals();
});

describe("request", () => {
  it("sends the token and a fresh correlation ID, never cookies", async () => {
    signIn();
    const fetch = respond(200, { ok: true });
    vi.stubGlobal("fetch", fetch);

    await expect(request("http://api.test", "/api/tenant/routes")).resolves.toEqual({ ok: true });

    const [url, init] = fetch.mock.calls[0]!;
    expect(url).toBe("http://api.test/api/tenant/routes");
    expect(init.headers.Authorization).toBe("Bearer token-1");
    expect(init.headers["X-Correlation-ID"]).toMatch(/^[0-9a-f-]{36}$/);
    expect(init.credentials).toBe("omit");
  });

  it("turns error bodies into ApiErrors with field errors and the server's reference", async () => {
    signIn();
    vi.stubGlobal("fetch", respond(400, { status: 400, message: "Validation failed", errors: { name: "must not be blank" } },
      { "X-Correlation-ID": "ref-12345678" }));

    const error = await request("http://api.test", "/x").catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 400, message: "Validation failed", fieldErrors: { name: "must not be blank" }, correlationId: "ref-12345678" });
    expect(getSession()).not.toBeNull();
  });

  it("ends the session when the server rejects the token", async () => {
    signIn();
    vi.stubGlobal("fetch", respond(401, { status: 401, message: "Unauthorized" }));

    await expect(request("http://api.test", "/x")).rejects.toBeInstanceOf(ApiError);
    expect(getSession()).toBeNull();
    expect(getEndReason()).toBe("rejected");
  });

  it("refuses to send an authenticated request without a session", async () => {
    const fetch = vi.fn();
    vi.stubGlobal("fetch", fetch);
    await expect(request("http://api.test", "/x")).rejects.toMatchObject({ status: 401 });
    expect(fetch).not.toHaveBeenCalled();
  });

  it("explains an unreachable service", async () => {
    signIn();
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    await expect(request("http://localhost:8082", "/x")).rejects.toMatchObject({ status: 0, message: expect.stringContaining("localhost:8082") });
  });

  it("returns nothing for 204", async () => {
    signIn();
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(null, { status: 204 })));
    await expect(request("http://api.test", "/x", { method: "DELETE" })).resolves.toBeUndefined();
  });
});

describe("buildUrl", () => {
  it("drops empty query values and encodes the rest", () => {
    expect(buildUrl("http://a.test", "/p", { a: "x y", b: undefined, c: "", d: 0, e: null }))
      .toBe("http://a.test/p?a=x+y&d=0");
  });
});

describe("session expiry", () => {
  it("ends the session when the token's time is up", () => {
    vi.useFakeTimers();
    startSession({ token: "t", username: "u", role: "PLATFORM_ADMIN", organizationId: null, expiresAt: Date.now() + 1000 });
    vi.advanceTimersByTime(1001);
    expect(getSession()).toBeNull();
    expect(getEndReason()).toBe("expired");
    vi.useRealTimers();
  });
});
