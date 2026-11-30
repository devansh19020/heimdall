import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { ApiError } from "../api/client";
import { Icon } from "./Icon";

export function PageHeader({ title, description, actions, back }: {
  title: ReactNode; description?: ReactNode; actions?: ReactNode; back?: ReactNode;
}) {
  return (
    <header className="page-header">
      <div>
        {back}
        <h1>{title}</h1>
        {description && <p>{description}</p>}
      </div>
      {actions && <div className="actions">{actions}</div>}
    </header>
  );
}

export function Panel({ title, description, actions, children, className }: {
  title?: ReactNode; description?: ReactNode; actions?: ReactNode; children: ReactNode; className?: string;
}) {
  const id = useId();
  return (
    <section className={`panel ${className ?? ""}`} aria-labelledby={title ? id : undefined}>
      {(title || actions) && (
        <div className="panel-head">
          <div>
            {title && <h2 id={id}>{title}</h2>}
            {description && <p>{description}</p>}
          </div>
          {actions}
        </div>
      )}
      {children}
    </section>
  );
}

/** A form control with its label, hint and server-side error wired up for screen readers. */
export function Field({ label, hint, error, children, htmlFor }: {
  label: ReactNode; hint?: ReactNode; error?: string; htmlFor: string; children: ReactNode;
}) {
  return (
    <div className="field">
      <label htmlFor={htmlFor}>{label}</label>
      {children}
      {hint && !error && <span className="hint" id={`${htmlFor}-hint`}>{hint}</span>}
      {error && <span className="error" id={`${htmlFor}-error`} role="alert">{error}</span>}
    </div>
  );
}

export function describedBy(id: string, hint?: unknown, error?: string): string | undefined {
  if (error) return `${id}-error`;
  return hint ? `${id}-hint` : undefined;
}

export function ErrorNotice({ error, title }: { error: unknown; title?: string }) {
  if (!error) return null;
  const message = error instanceof Error ? error.message : "Something went wrong.";
  const reference = error instanceof ApiError ? error.correlationId : null;
  return (
    <div className="notice danger" role="alert">
      <Icon name="alert" />
      <div>
        {title ? <><strong>{title}</strong> {message}</> : message}
        {reference && <span className="reference">Reference <code>{reference}</code></span>}
      </div>
    </div>
  );
}

export function Notice({ tone = "info", children }: { tone?: "info" | "warn"; children: ReactNode }) {
  return (
    <div className={`notice ${tone}`} role={tone === "warn" ? "status" : undefined}>
      <Icon name={tone === "warn" ? "alert" : "info"} />
      <div>{children}</div>
    </div>
  );
}

export function Empty({ title, children, action }: { title: string; children?: ReactNode; action?: ReactNode }) {
  return (
    <div className="empty">
      <h2>{title}</h2>
      {children && <p>{children}</p>}
      {action}
    </div>
  );
}

export function Loading({ label = "Loading…" }: { label?: string }) {
  return <p className="loading" role="status">{label}</p>;
}

type Tone = "ok" | "warn" | "danger" | "neutral";
const toneIcon = { ok: "check", warn: "pause", danger: "cross", neutral: "clock" } as const;

/** A status word with an icon, so meaning never rests on colour alone. */
export function Badge({ tone, children }: { tone: Tone; children: ReactNode }) {
  return (
    <span className={`badge ${tone === "neutral" ? "" : tone}`}>
      <Icon name={toneIcon[tone]} size={12} />
      {children}
    </span>
  );
}

export function Chips({ values, empty = "–" }: { values: string[]; empty?: string }) {
  if (values.length === 0) return <span className="secondary">{empty}</span>;
  return <span className="chips">{values.map((v) => <span key={v} className="chip">{v}</span>)}</span>;
}

export function StatusCode({ status }: { status: number }) {
  return <span className={`status-code s${Math.floor(status / 100)}`}>{status}</span>;
}

/** Native <dialog>: focus is trapped and Escape closes it. */
export function Dialog({ open, onClose, labelledBy, children }: {
  open: boolean; onClose: () => void; labelledBy: string; children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal?.();
    if (!open && dialog.open) dialog.close?.();
  }, [open]);
  return (
    <dialog ref={ref} className="dialog" aria-labelledby={labelledBy} onClose={onClose} onCancel={onClose}>
      {open && children}
    </dialog>
  );
}

/** Asks before something that can't be undone. The action's name is repeated on the button. */
export function ConfirmDialog({ open, title, body, confirmLabel, onConfirm, onClose, pending, error, requireText }: {
  open: boolean; title: string; body: ReactNode; confirmLabel: string; onConfirm: () => void; onClose: () => void;
  pending?: boolean; error?: unknown; requireText?: string;
}) {
  const id = useId();
  const [typed, setTyped] = useState("");
  useEffect(() => { if (!open) setTyped(""); }, [open]);
  const blocked = requireText !== undefined && typed !== requireText;
  return (
    <Dialog open={open} onClose={onClose} labelledBy={`${id}-title`}>
      <form method="dialog" onSubmit={(event) => { event.preventDefault(); if (!blocked) onConfirm(); }}>
        <h2 id={`${id}-title`}>{title}</h2>
        <div>{body}</div>
        {requireText !== undefined && (
          <Field label={<>Type <code>{requireText}</code> to confirm</>} htmlFor={`${id}-confirm`}>
            <input id={`${id}-confirm`} className="input mono" autoComplete="off" value={typed}
              onChange={(e) => setTyped(e.target.value)} />
          </Field>
        )}
        <ErrorNotice error={error} />
        <div className="form-actions">
          <button type="button" className="button" onClick={onClose}>Cancel</button>
          <button type="submit" className="button danger solid" disabled={pending || blocked}>
            {pending ? "Working…" : confirmLabel}
          </button>
        </div>
      </form>
    </Dialog>
  );
}

export function CopyButton({ value, label = "Copy" }: { value: string; label?: string }) {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const timer = setTimeout(() => setCopied(false), 1800);
    return () => clearTimeout(timer);
  }, [copied]);
  return (
    <button type="button" className="button small" onClick={async () => {
      await navigator.clipboard.writeText(value);
      setCopied(true);
    }}>
      <Icon name={copied ? "check" : "copy"} />
      <span aria-live="polite">{copied ? "Copied" : label}</span>
    </button>
  );
}

export function ToggleGroup<T extends string>({ label, options, value, onChange }: {
  label: string; options: { value: T; label: string }[]; value: T; onChange: (value: T) => void;
}) {
  return (
    <div className="toggle-group" role="group" aria-label={label}>
      {options.map((option) => (
        <button key={option.value} type="button" aria-pressed={option.value === value}
          onClick={() => onChange(option.value)}>
          {option.label}
        </button>
      ))}
    </div>
  );
}

/** The server's validation errors by field name, for a form to show next to its fields. */
export function fieldErrors(error: unknown): Record<string, string> {
  return error instanceof ApiError ? error.fieldErrors : {};
}
