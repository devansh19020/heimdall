import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClientProvider } from "@tanstack/react-query";
import { createMemoryRouter, RouterProvider } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { createQueryClient } from "../App";
import { endSession, getSession } from "../auth/session";
import { LoginPage } from "./LoginPage";

function renderLogin() {
  const router = createMemoryRouter([
    { path: "/login", element: <LoginPage /> },
    { path: "/traffic", element: <p>Traffic page</p> },
  ], { initialEntries: ["/login"] });
  render(<QueryClientProvider client={createQueryClient()}><RouterProvider router={router} /></QueryClientProvider>);
}

function loginResponse(role: string, organizationId: number | null) {
  return vi.fn().mockResolvedValue(new Response(JSON.stringify({
    token: "jwt", tokenType: "Bearer", expiresInSeconds: 900, role, organizationId,
  }), { status: 200, headers: { "Content-Type": "application/json" } }));
}

afterEach(() => {
  endSession("signed-out");
  vi.unstubAllGlobals();
});

describe("LoginPage", () => {
  it("signs in and opens the traffic page", async () => {
    const fetch = loginResponse("TENANT_ADMIN", 7);
    vi.stubGlobal("fetch", fetch);
    renderLogin();

    await userEvent.type(screen.getByLabelText("Username"), "acme-admin");
    await userEvent.type(screen.getByLabelText("Password"), "secret-password");
    await userEvent.click(screen.getByRole("button", { name: "Sign in" }));

    expect(await screen.findByText("Traffic page")).toBeInTheDocument();
    expect(getSession()).toMatchObject({ username: "acme-admin", role: "TENANT_ADMIN", organizationId: 7, token: "jwt" });
    expect(JSON.parse(fetch.mock.calls[0]![1].body)).toEqual({ username: "acme-admin", password: "secret-password" });
  });

  it("turns away the gateway's service account", async () => {
    vi.stubGlobal("fetch", loginResponse("GATEWAY_SERVICE", null));
    renderLogin();

    await userEvent.type(screen.getByLabelText("Username"), "gateway-service");
    await userEvent.type(screen.getByLabelText("Password"), "x");
    await userEvent.click(screen.getByRole("button", { name: "Sign in" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("for the gateway service");
    expect(getSession()).toBeNull();
  });

  it("shows the server's message when sign-in fails, and clears the password", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(JSON.stringify({ status: 401, message: "Invalid username or password" }),
      { status: 401, headers: { "Content-Type": "application/json" } })));
    renderLogin();

    await userEvent.type(screen.getByLabelText("Username"), "someone");
    await userEvent.type(screen.getByLabelText("Password"), "wrong");
    await userEvent.click(screen.getByRole("button", { name: "Sign in" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("Invalid username or password");
    expect(screen.getByLabelText("Password")).toHaveValue("");
  });
});
