import { Navigate, createBrowserRouter } from 'react-router'
import { ProtectedApp } from '../auth/ProtectedApp'
import { AdminRoute } from '../auth/AdminRoute'
import { RouteErrorPage } from '../pages/RouteErrorPage'
import { RouteLoadingPage } from '../pages/RouteLoadingPage'

export const router = createBrowserRouter([
  {
    path: '/',
    lazy: async () => ({ Component: (await import('../pages/RootEntry')).RootEntry }),
    errorElement: <RouteErrorPage />,
    hydrateFallbackElement: <RouteLoadingPage />,
  },
  {
    path: '/welcome',
    lazy: async () => ({ Component: (await import('../pages/LandingPage')).LandingPage }),
    errorElement: <RouteErrorPage />,
    hydrateFallbackElement: <RouteLoadingPage />,
  },
  {
    path: '/download',
    element: <Navigate to="/welcome#download" replace />,
    errorElement: <RouteErrorPage />,
  },
  {
    path: '/login',
    lazy: async () => ({ Component: (await import('../pages/LoginPage')).LoginPage }),
    errorElement: <RouteErrorPage />,
    hydrateFallbackElement: <RouteLoadingPage />,
  },
  {
    path: '/app',
    element: <ProtectedApp />,
    errorElement: <RouteErrorPage />,
    hydrateFallbackElement: <RouteLoadingPage />,
    children: [
      { index: true, element: <Navigate to="today" replace /> },
      {
        path: 'today',
        lazy: async () => ({ Component: (await import('../pages/TodayPage')).TodayPage }),
      },
      {
        path: 'leads',
        lazy: async () => ({ Component: (await import('../pages/LeadsPage')).LeadsPage }),
      },
      {
        path: 'customers',
        lazy: async () => ({
          Component: (await import('../pages/CustomersPage')).CustomersPage,
        }),
      },
      {
        path: 'opportunities',
        lazy: async () => ({ Component: (await import('../pages/OpportunitiesPage')).OpportunitiesPage }),
      },
      {
        path: 'forecast',
        lazy: async () => ({ Component: (await import('../pages/ForecastPage')).ForecastPage }),
      },
      { path: 'products', lazy: async () => ({ Component: (await import('../pages/ProductCatalogPage')).ProductCatalogPage }) },
      { path: 'quotes', lazy: async () => ({ Component: (await import('../pages/QuotesPage')).QuotesPage }) },
      { path: 'contracts', lazy: async () => ({ Component: (await import('../pages/ContractsPage')).ContractsPage }) },
      {
        path: 'follow-ups',
        lazy: async () => ({
          Component: (await import('../pages/FollowUpsPage')).FollowUpsPage,
        }),
      },
      {
        path: 'mail',
        lazy: async () => ({ Component: (await import('../pages/MailPage')).MailPage }),
      },
      {
        path: 'customer-service',
        lazy: async () => ({ Component: (await import('../pages/CustomerServiceWorkspacePage')).CustomerServiceWorkspacePage }),
      },
      {
        path: 'telegram',
        element: <Navigate to="/app/customer-service?channel=telegram" replace />,
      },
      {
        path: 'feishu',
        element: <Navigate to="/app/customer-service?channel=feishu" replace />,
      },
      {
        path: 'approvals',
        lazy: async () => ({
          Component: (await import('../pages/ApprovalsPage')).ApprovalsPage,
        }),
      },
      {
        path: 'agent-runs',
        lazy: async () => ({
          Component: (await import('../pages/AgentRunsPage')).AgentRunsPage,
        }),
      },
      {
        path: 'mcp',
        lazy: async () => ({
          Component: (await import('../pages/McpAssistantPage')).McpAssistantPage,
        }),
      },
      {
        path: 'agent',
        lazy: async () => ({
          Component: (await import('../pages/AgentWorkspacePage')).AgentWorkspacePage,
        }),
      },
      {
        path: 'knowledge',
        lazy: async () => ({ Component: (await import('../pages/KnowledgePage')).KnowledgePage }),
      },
      {
        path: 'analytics',
        lazy: async () => ({
          Component: (await import('../pages/AnalyticsPage')).AnalyticsPage,
        }),
      },
      {
        path: 'settings',
        lazy: async () => ({
          Component: (await import('../pages/SettingsPage')).SettingsPage,
        }),
      },
      {
        element: <AdminRoute />,
        children: [
          {
            path: 'admin/members',
            lazy: async () => ({ Component: (await import('../pages/AdminMembersPage')).AdminMembersPage }),
          },
          {
            path: 'admin/team',
            lazy: async () => ({ Component: (await import('../pages/AdminTeamPage')).AdminTeamPage }),
          },
          {
            path: 'audit-logs',
            lazy: async () => ({ Component: (await import('../pages/AuditLogsPage')).AuditLogsPage }),
          },
        ],
      },
      {
        path: 'platform',
        lazy: async () => ({ Component: (await import('../pages/PlatformAdminPage')).PlatformAdminPage }),
      },
    ],
  },
])
