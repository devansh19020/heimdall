import { describe, expect, it } from "vitest";
import { slugify } from "./OrganizationsPage";

describe("slugify", () => {
  it("turns a name into a valid path", () => {
    expect(slugify("Acme Corp.")).toBe("acme-corp");
    expect(slugify("  Café  Zürich ")).toBe("cafe-zurich");
    expect(slugify("--A__B--")).toBe("a-b");
  });
});
