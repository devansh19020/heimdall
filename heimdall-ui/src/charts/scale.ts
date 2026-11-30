/** Rounds a maximum up to a readable axis top and returns evenly spaced ticks from zero. */
export function niceTicks(max: number, count = 4): number[] {
  if (!Number.isFinite(max) || max <= 0) return [0, 1];
  const rough = max / count;
  const magnitude = Math.pow(10, Math.floor(Math.log10(rough)));
  const residual = rough / magnitude;
  // Snap to 1, 2, 5 or 10 at the geometric midpoints, so the tick count stays near `count`.
  const step = (residual >= 7.07 ? 10 : residual >= 3.16 ? 5 : residual >= 1.41 ? 2 : 1) * magnitude;
  const top = Math.ceil(max / step) * step;
  const ticks: number[] = [];
  for (let value = 0; value <= top + step / 2; value += step) ticks.push(Number(value.toPrecision(12)));
  return ticks;
}

/** Up to `count` evenly spread indexes from 0..length-1, always including both ends. */
export function spreadIndexes(length: number, count: number): number[] {
  if (length <= 0) return [];
  if (length <= count) return Array.from({ length }, (_, i) => i);
  const result: number[] = [];
  for (let i = 0; i < count; i++) result.push(Math.round((i * (length - 1)) / (count - 1)));
  return [...new Set(result)];
}

/** Moves labels apart vertically so none sit closer than `gap`, keeping their order. */
export function separateLabels(ys: number[], gap: number, min: number, max: number): number[] {
  const order = ys.map((y, i) => ({ y, i })).sort((a, b) => a.y - b.y);
  for (let k = 1; k < order.length; k++) {
    const prev = order[k - 1]!;
    const cur = order[k]!;
    if (cur.y - prev.y < gap) cur.y = prev.y + gap;
  }
  const last = order[order.length - 1];
  if (last && last.y > max) {
    const shift = last.y - max;
    for (const item of order) item.y -= shift;
  }
  for (const item of order) item.y = Math.max(min, item.y);
  const result = new Array<number>(ys.length);
  for (const item of order) result[item.i] = item.y;
  return result;
}
