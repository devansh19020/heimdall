import { useId, useLayoutEffect, useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import { formatBucket } from "../lib/format";
import { niceTicks, separateLabels, spreadIndexes } from "./scale";

export interface Series {
  key: string;
  label: string;
  /** A CSS colour, normally a --series-n token. */
  color: string;
}

export interface Point {
  time: Date;
  values: Record<string, number | null>;
}

interface Props {
  title: string;
  series: Series[];
  points: Point[];
  format: (value: number) => string;
  caption?: string;
  height?: number;
}

const MARGIN = { top: 12, right: 84, bottom: 26, left: 48 };

/**
 * Lines over time on one axis. Hover or arrow keys move a crosshair with a tooltip; series are
 * named at their line ends (and in a legend when there are several); a table view is one click away.
 * Missing values (no traffic in a bucket for latency) leave a gap rather than a fake zero.
 */
export function TimeSeriesChart({ title, series, points, format, caption, height = 220 }: Props) {
  const id = useId();
  const wrapRef = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(640);
  const [active, setActive] = useState<number | null>(null);
  const [showTable, setShowTable] = useState(false);

  useLayoutEffect(() => {
    const element = wrapRef.current;
    if (!element || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver((entries) => {
      const next = entries[0]?.contentRect.width;
      if (next) setWidth(Math.max(280, Math.round(next)));
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  const rangeMs = points.length > 1 ? points[points.length - 1]!.time.getTime() - points[0]!.time.getTime() : 3600_000;
  const plotW = width - MARGIN.left - MARGIN.right;
  const plotH = height - MARGIN.top - MARGIN.bottom;

  let max = 0;
  for (const point of points) for (const s of series) max = Math.max(max, point.values[s.key] ?? 0);
  const ticks = niceTicks(max);
  const top = ticks[ticks.length - 1] ?? 1;

  const x = (i: number) => MARGIN.left + (points.length <= 1 ? plotW / 2 : (i / (points.length - 1)) * plotW);
  const y = (v: number) => MARGIN.top + plotH - (v / top) * plotH;

  const paths = series.map((s) => {
    let d = "";
    let drawing = false;
    points.forEach((point, i) => {
      const value = point.values[s.key];
      if (value === null || value === undefined) { drawing = false; return; }
      d += `${drawing ? "L" : "M"}${x(i).toFixed(1)},${y(value).toFixed(1)}`;
      drawing = true;
    });
    return d;
  });

  // Name each line at its last value, nudged apart so labels never overlap.
  const ends = series.map((s) => {
    for (let i = points.length - 1; i >= 0; i--) {
      const value = points[i]!.values[s.key];
      if (value !== null && value !== undefined) return { i, value };
    }
    return null;
  });
  const labelYs = separateLabels(ends.map((e) => (e ? y(e.value) : MARGIN.top + plotH)), 14,
    MARGIN.top + 4, MARGIN.top + plotH);

  const xTicks = spreadIndexes(points.length, Math.max(2, Math.min(6, Math.floor(plotW / 110))));
  const sparse = points.length <= 3;

  function pick(clientX: number) {
    const rect = wrapRef.current?.getBoundingClientRect();
    if (!rect || points.length === 0) return;
    const ratio = (clientX - rect.left - MARGIN.left) / Math.max(1, plotW);
    setActive(Math.min(points.length - 1, Math.max(0, Math.round(ratio * (points.length - 1)))));
  }

  function onKey(event: KeyboardEvent) {
    if (points.length === 0) return;
    const current = active ?? points.length - 1;
    if (event.key === "ArrowLeft") { setActive(Math.max(0, current - 1)); event.preventDefault(); }
    else if (event.key === "ArrowRight") { setActive(Math.min(points.length - 1, current + 1)); event.preventDefault(); }
    else if (event.key === "Home") { setActive(0); event.preventDefault(); }
    else if (event.key === "End") { setActive(points.length - 1); event.preventDefault(); }
    else if (event.key === "Escape") setActive(null);
  }

  const activePoint = active === null ? null : points[active];
  const tooltipLeft = active === null ? 0 : x(active);
  const flip = tooltipLeft > width - 190;

  return (
    <figure className="chart" style={{ margin: 0 }}>
      <div className="chart-head">
        <h2 id={`${id}-title`}>{title}</h2>
        <div style={{ display: "flex", alignItems: "center", gap: 16, flexWrap: "wrap" }}>
          {series.length > 1 && (
            <div className="legend" aria-hidden="true">
              {series.map((s) => <span key={s.key} style={{ color: s.color }}><i /><span style={{ color: "var(--ink-2)" }}>{s.label}</span></span>)}
            </div>
          )}
          <button type="button" className="button quiet small" aria-pressed={showTable} onClick={() => setShowTable(!showTable)}>
            {showTable ? "Show chart" : "Show table"}
          </button>
        </div>
      </div>

      {showTable ? (
        <div className="table-wrap" style={{ maxHeight: height + 40, overflowY: "auto" }}>
          <table className="table">
            <caption className="visually-hidden">{title}</caption>
            <thead><tr><th scope="col">Time</th>{series.map((s) => <th key={s.key} scope="col" className="num">{s.label}</th>)}</tr></thead>
            <tbody>
              {points.map((point) => (
                <tr key={point.time.getTime()}>
                  <td>{formatBucket(point.time, rangeMs)}</td>
                  {series.map((s) => <td key={s.key} className="num">{point.values[s.key] == null ? "–" : format(point.values[s.key]!)}</td>)}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div ref={wrapRef} style={{ position: "relative" }}>
          <svg
            viewBox={`0 0 ${width} ${height}`} height={height} role="img" tabIndex={0}
            aria-labelledby={`${id}-title`} aria-describedby={`${id}-desc`}
            onPointerMove={(e: PointerEvent) => pick(e.clientX)} onPointerLeave={() => setActive(null)}
            onKeyDown={onKey} onBlur={() => setActive(null)}
          >
            <desc id={`${id}-desc`}>
              {points.length} points. Use the left and right arrow keys to read values, or show the table.
            </desc>
            {ticks.map((tick) => (
              <g key={tick}>
                <line className="grid-line" x1={MARGIN.left} x2={MARGIN.left + plotW} y1={y(tick)} y2={y(tick)} />
                <text className="axis-label" x={MARGIN.left - 8} y={y(tick)} dy="0.32em" textAnchor="end">{format(tick)}</text>
              </g>
            ))}
            {xTicks.map((i) => (
              <text key={i} className="axis-label" x={x(i)} y={height - 6}
                textAnchor={i === 0 ? "start" : i === points.length - 1 ? "end" : "middle"}>
                {formatBucket(points[i]!.time, rangeMs)}
              </text>
            ))}
            {series.map((s, k) => (
              <path key={s.key} className="series-line" d={paths[k]} stroke={s.color} />
            ))}
            {sparse && series.map((s) => points.map((point, i) => {
              const value = point.values[s.key];
              return value == null ? null : <circle key={`${s.key}-${i}`} cx={x(i)} cy={y(value)} r={4} fill={s.color} className="hover-dot" />;
            }))}
            {series.map((s, k) => ends[k] && (
              <text key={s.key} className="end-label" x={x(ends[k]!.i) + 8} y={labelYs[k]} dy="0.32em">
                {s.label}
              </text>
            ))}
            {activePoint && (
              <g>
                <line className="crosshair" x1={x(active!)} x2={x(active!)} y1={MARGIN.top} y2={MARGIN.top + plotH} />
                {series.map((s) => {
                  const value = activePoint.values[s.key];
                  return value == null ? null : <circle key={s.key} className="hover-dot" cx={x(active!)} cy={y(value)} r={4.5} fill={s.color} />;
                })}
              </g>
            )}
          </svg>
          {activePoint && (
            <div className="tooltip" role="status" style={{
              top: MARGIN.top,
              left: flip ? undefined : tooltipLeft + 12,
              right: flip ? width - tooltipLeft + 12 : undefined,
            }}>
              <strong>{formatBucket(activePoint.time, rangeMs)}</strong>
              {series.map((s) => (
                <div key={s.key} className="tooltip-row">
                  <span><i style={{ background: s.color }} />{s.label}</span>
                  <b>{activePoint.values[s.key] == null ? "–" : format(activePoint.values[s.key]!)}</b>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
      {caption && <figcaption className="chart-caption">{caption}</figcaption>}
    </figure>
  );
}
