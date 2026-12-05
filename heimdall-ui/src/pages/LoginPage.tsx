import { useEffect, useState, type FormEvent } from "react";
import { Navigate, useLocation, useNavigate } from "react-router";
import { getEndReason } from "../auth/session";
import { signIn, useSession } from "../auth/useSession";
import { ErrorNotice, Field, Notice } from "../components/ui";

const endMessages = {
  expired: "Your session ended after 15 minutes. Sign in again to continue.",
  rejected: "Your sign-in is no longer valid, perhaps because your account changed. Sign in again.",
  "signed-out": null,
} as const;

/** After this long, a pending sign-in is probably waiting for idle servers to start. */
export const SLOW_SIGN_IN_MS = 4000;

export function LoginPage() {
  const session = useSession();
  const navigate = useNavigate();
  const location = useLocation();
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [pending, setPending] = useState(false);
  const [slow, setSlow] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const from = (location.state as { from?: string } | null)?.from ?? "/traffic";

  useEffect(() => {
    if (!pending) {
      setSlow(false);
      return;
    }
    const timer = setTimeout(() => setSlow(true), SLOW_SIGN_IN_MS);
    return () => clearTimeout(timer);
  }, [pending]);

  if (session) return <Navigate to={from} replace />;
  const reason = getEndReason();
  const endMessage = reason ? endMessages[reason] : null;

  async function submit(event: FormEvent) {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await signIn(username.trim(), password);
      navigate(from, { replace: true });
    } catch (failure) {
      setError(failure);
      setPassword("");
    } finally {
      setPending(false);
    }
  }

  return (
    <div className="signin">
      <section className="signin-hero" aria-label="Heimdall">
        <h1>Heimdall</h1>
        <svg viewBox="0 0 640 220" aria-hidden="true">
          <line className="shore" x1="0" y1="190" x2="640" y2="190" />
          <path className="arc" d="M40 190 Q320 -40 600 190" />
          <rect className="post" x="34" y="176" width="12" height="28" rx="2" />
          <rect className="post" x="594" y="176" width="12" height="28" rx="2" />
          <g className="lantern">
            <circle className="post" cx="320" cy="75" r="9" />
            <circle cx="320" cy="75" r="20" fill="none" stroke="#d6a24a" strokeOpacity="0.35" strokeWidth="2" />
          </g>
        </svg>
        <p>Every request to your services crosses here. Decide which ones get through.</p>
      </section>
      <section className="signin-form">
        <form className="form" onSubmit={submit} noValidate>
          <div>
            <h2>Sign in</h2>
            <p className="lede">Use your platform or organization administrator account.</p>
          </div>
          {endMessage && <Notice tone="warn">{endMessage}</Notice>}
          <ErrorNotice error={error} />
          <Field label="Username" htmlFor="username">
            <input id="username" className="input" autoComplete="username" required maxLength={100}
              value={username} onChange={(e) => setUsername(e.target.value)} autoFocus />
          </Field>
          <Field label="Password" htmlFor="password">
            <input id="password" className="input" type="password" autoComplete="current-password" required maxLength={72}
              value={password} onChange={(e) => setPassword(e.target.value)} />
          </Field>
          <button type="submit" className="button primary" disabled={pending || !username.trim() || !password}>
            {pending ? "Signing in…" : "Sign in"}
          </button>
          {slow && <p className="lede" role="status">Still working. If the servers were idle, they can take a minute or two to start.</p>}
        </form>
      </section>
    </div>
  );
}
