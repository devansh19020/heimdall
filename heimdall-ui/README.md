# heimdall-ui

The Heimdall admin console: React 19, TypeScript, Vite, React Router and TanStack Query.
Platform admins manage organizations and their administrators; organization admins manage
routes, API keys and their organization. Both see traffic and the audit log.

```bash
npm install
npm run dev        # http://localhost:5173 (management on :8081 and analytics on :8082 must be running)
npm test           # unit and component tests (Vitest, jsdom)
npm run build      # type-check, then build to dist/
```

The UI calls the two APIs directly from the browser, so both services must list the UI's
origin in `GATEKEEPER_UI_ORIGINS` (default `http://localhost:5173`). Point the UI at other API
addresses with `VITE_MANAGEMENT_URL` and `VITE_ANALYTICS_URL` (see `.env.example`); they are
read at build time.

- The token is kept in memory only. Reloading the page signs you out, and the session ends when
  the token expires (15 minutes). A 401 from either API also ends it.
- Production builds carry a Content-Security-Policy whose `connect-src` is limited to the two API
  origins. The dev server has none, because Vite's hot reload injects inline scripts.
- Light and dark themes follow the operating system. The chart colours are a validated
  categorical palette, and every chart has a table view.
