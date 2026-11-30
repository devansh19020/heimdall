/// <reference types="vitest/config" />
import { defineConfig, loadEnv, type Plugin } from "vite";
import react from "@vitejs/plugin-react";

const DEFAULT_MANAGEMENT_URL = "http://localhost:8081";
const DEFAULT_ANALYTICS_URL = "http://localhost:8082";

/**
 * Adds a Content-Security-Policy to the built index.html. Only in builds: the dev server
 * injects inline scripts for hot reload, which this policy would block.
 * connect-src names the two APIs the UI calls; nothing else may be fetched or framed.
 */
function contentSecurityPolicy(managementUrl: string, analyticsUrl: string): Plugin {
  const origins = [managementUrl, analyticsUrl].map((url) => new URL(url).origin).join(" ");
  const policy = [
    "default-src 'self'",
    "script-src 'self'",
    "style-src 'self'",
    "font-src 'self'",
    "img-src 'self' data:",
    `connect-src 'self' ${origins}`,
    "object-src 'none'",
    "base-uri 'none'",
    "form-action 'self'",
  ].join("; ");
  return {
    name: "heimdall-csp",
    apply: "build",
    transformIndexHtml(html) {
      return html.replace(
        "<head>",
        `<head>\n    <meta http-equiv="Content-Security-Policy" content="${policy}">`,
      );
    },
  };
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), "VITE_");
  const managementUrl = env.VITE_MANAGEMENT_URL || DEFAULT_MANAGEMENT_URL;
  const analyticsUrl = env.VITE_ANALYTICS_URL || DEFAULT_ANALYTICS_URL;

  return {
    plugins: [react(), contentSecurityPolicy(managementUrl, analyticsUrl)],
    define: {
      __MANAGEMENT_URL__: JSON.stringify(managementUrl),
      __ANALYTICS_URL__: JSON.stringify(analyticsUrl),
    },
    server: { port: 5173, strictPort: true },
    preview: { port: 5173, strictPort: true },
    build: { sourcemap: true },
    test: {
      environment: "jsdom",
      globals: true,
      setupFiles: ["./src/test/setup.ts"],
      css: false,
    },
  };
});
