import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { joinTarget, RouteBridge } from "./RouteBridge";

describe("RouteBridge", () => {
  it("shows the path, the target and each check on the way", () => {
    render(<RouteBridge route={{
      pathPattern: "/acme/orders/**", targetBaseUrl: "https://orders.example.com/", targetPathPrefix: "v1",
      allowedMethods: ["POST", "GET"], authMode: "API_KEY", requiredScopes: ["orders:read"], requestsPerMinute: 60,
      idempotencyEnabled: true, responseTimeoutMs: 2000, headerRules: [], active: true,
    }} />);

    expect(screen.getByText("/acme/orders/**")).toBeInTheDocument();
    expect(screen.getByText("https://orders.example.com/v1")).toBeInTheDocument();
    expect(screen.getByLabelText("Methods: GET, POST")).toBeInTheDocument();
    expect(screen.getByText("API key (orders:read)")).toBeInTheDocument();
    expect(screen.getByText("60 / min")).toBeInTheDocument();
    expect(screen.getByText("Idempotent POST")).toBeInTheDocument();
    expect(screen.getByText("2 s")).toBeInTheDocument();
  });

  it("joins the target URL and path without doubled slashes", () => {
    expect(joinTarget("https://a.test/", "/")).toBe("https://a.test");
    expect(joinTarget("https://a.test", "/api/")).toBe("https://a.test/api/");
    expect(joinTarget("", "/x")).toBe("");
  });
});
