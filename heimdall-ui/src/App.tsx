import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useEffect } from "react";
import { createBrowserRouter, Navigate, Outlet, RouterProvider, useLocation, useRouteError, isRouteErrorResponse } from "react-router";
import { ApiError } from "./api/client";
import { subscribe, getSession } from "./auth/session";
import { useSession } from "./auth/useSession";
import { Shell } from "./components/Shell";
import { Empty, ErrorNotice } from "./components/ui";
import { ApiKeysPage } from "./pages/ApiKeysPage";
import { AuditPage } from "./pages/AuditPage";
import { LoginPage } from "./pages/LoginPage";
import { OrganizationDetailPage } from "./pages/OrganizationDetailPage";
import { OrganizationSettingsPage } from "./pages/OrganizationSettingsPage";
import { OrganizationsPage } from "./pages/OrganizationsPage";
import { RequestsPage } from "./pages/RequestsPage";
import { RouteEditorPage } from "./pages/RouteEditorPage";
import { RoutesPage } from "./pages/RoutesPage";
import { TrafficPage } from "./pages/TrafficPage";
import type { Session } from "./auth/session";

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 15_000,
        refetchOnWindowFocus: true,
        // Retry only what might succeed on a second try: network failures and 5xx.
        retry: (count, error) => count < 2 && (!(error instanceof ApiError) || error.status === 0 || error.status >= 500),
      },
      mutations: { retry: false },
    },
  });
}

const queryClient = createQueryClient();

// Nothing fetched for one user may be shown to the next: drop the cache whenever the session ends.
let previous = getSession();
subscribe(() => {
  const next = getSession();
  if (previous && !next) queryClient.clear();
  previous = next;
});

function RequireSession() {
  const session = useSession();
  const location = useLocation();
  if (!session) return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  return <Outlet />;
}

function RequireRole({ role }: { role: Session["role"] }) {
  const session = useSession();
  if (session?.role !== role) return <Navigate to="/traffic" replace />;
  return <Outlet />;
}

function RouteError() {
  const error = useRouteError();
  return (
    <div className="page">
      {isRouteErrorResponse(error) && error.status === 404
        ? <Empty title="There's nothing here">Check the address, or pick a page from the menu.</Empty>
        : <ErrorNotice error={error instanceof Error ? error : new Error("This page failed to load.")} />}
    </div>
  );
}

function NotFound() {
  return <div className="page"><Empty title="There's nothing here">Check the address, or pick a page from the menu.</Empty></div>;
}

const router = createBrowserRouter([
  { path: "/login", element: <LoginPage /> },
  {
    element: <RequireSession />,
    children: [{
      element: <Shell />,
      errorElement: <RouteError />,
      children: [
        { index: true, element: <Navigate to="/traffic" replace /> },
        { path: "traffic", element: <TrafficPage /> },
        { path: "requests", element: <RequestsPage /> },
        { path: "audit", element: <AuditPage /> },
        {
          element: <RequireRole role="TENANT_ADMIN" />,
          children: [
            { path: "routes", element: <RoutesPage /> },
            { path: "routes/new", element: <RouteEditorPage /> },
            { path: "routes/:id", element: <RouteEditorPage /> },
            { path: "api-keys", element: <ApiKeysPage /> },
            { path: "organization", element: <OrganizationSettingsPage /> },
          ],
        },
        {
          element: <RequireRole role="PLATFORM_ADMIN" />,
          children: [
            { path: "organizations", element: <OrganizationsPage /> },
            { path: "organizations/:id", element: <OrganizationDetailPage /> },
          ],
        },
        { path: "*", element: <NotFound /> },
      ],
    }],
  },
]);

export function App() {
  useEffect(() => { document.documentElement.lang = "en"; }, []);
  return (
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  );
}
