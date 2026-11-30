import { describe, expect, it } from "vitest";
import { niceTicks, separateLabels, spreadIndexes } from "./scale";

describe("chart scales", () => {
  it("rounds the axis up to readable steps from zero", () => {
    expect(niceTicks(87)).toEqual([0, 20, 40, 60, 80, 100]);
    expect(niceTicks(4)).toEqual([0, 1, 2, 3, 4]);
    expect(niceTicks(0)).toEqual([0, 1]);
    expect(niceTicks(0.3)).toEqual([0, 0.1, 0.2, 0.3]);
  });

  it("spreads axis labels across the range, including both ends", () => {
    expect(spreadIndexes(24, 5)).toEqual([0, 6, 12, 17, 23]);
    expect(spreadIndexes(3, 5)).toEqual([0, 1, 2]);
  });

  it("pushes overlapping end labels apart without reordering them", () => {
    expect(separateLabels([100, 104], 14, 0, 200)).toEqual([100, 114]);
    expect(separateLabels([195, 190], 14, 0, 200)).toEqual([200, 186]);
  });
});
