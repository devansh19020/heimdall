export interface Bar {
  key: string;
  label: string;
  detail?: string;
  value: number;
}

/** Horizontal bars for counts by category, largest first, with the value printed beside each. */
export function BarList({ bars, format, label }: { bars: Bar[]; format: (n: number) => string; label: string }) {
  const max = Math.max(1, ...bars.map((b) => b.value));
  const total = bars.reduce((sum, b) => sum + b.value, 0);
  return (
    <ul className="bars" aria-label={label}>
      {bars.map((bar) => {
        const share = total ? Math.round((bar.value / total) * 1000) / 10 : 0;
        return (
          <li key={bar.key} className="bar-row" title={`${bar.label}: ${format(bar.value)} (${share}% of ${format(total)})`}>
            <span className="label">{bar.label}{bar.detail && <small>{bar.detail}</small>}</span>
            <span className="value">{format(bar.value)}</span>
            <div className="bar-track" aria-hidden="true">
              <div className="bar-fill" style={{ width: `${(bar.value / max) * 100}%` }} />
            </div>
          </li>
        );
      })}
    </ul>
  );
}
