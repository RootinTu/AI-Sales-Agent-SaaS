import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import * as platformApi from '../api/platform-api'
import { PlatformAdminPage } from './PlatformAdminPage'

const authState = {
  role: 'OWNER',
  displayName: '平台超管',
  platformAdmin: true,
}

vi.mock('../auth/use-auth', () => ({
  useAuth: () => authState,
  useIsGuest: () => false,
}))

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  authState.platformAdmin = true
})

describe('PlatformAdminPage', () => {
  it('非平台超管访问时显示权限提示且不请求运营接口', () => {
    authState.platformAdmin = false
    const overviewSpy = vi.spyOn(platformApi, 'getPlatformOverview')
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    })

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <PlatformAdminPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(screen.getByText('需要平台超级管理员权限')).toBeInTheDocument()
    expect(overviewSpy).not.toHaveBeenCalled()
  })

  it('平台超管可查看全平台租户概览并生成套餐激活码', async () => {
    vi.spyOn(platformApi, 'getPlatformOverview').mockResolvedValue({
      totalTenants: 12,
      activeSvipTenants: 5,
      suspendedTenants: 1,
      expiringSoonTenants: 2,
      totalUsers: 48,
      totalAiTokens30d: 320000,
      totalAiCalls30d: 410,
      activeLicenseCodes: 3,
    })
    vi.spyOn(platformApi, 'getPlatformTenants').mockResolvedValue({
      content: [
        {
          id: 'org-1',
          slug: 'star-solar',
          name: '星辰新能源',
          planCode: 'SVIP',
          planExpiresAt: '2027-12-12T00:00:00Z',
          maxMembers: 50,
          status: 'ACTIVE',
          totalMembers: 8,
          activeMembers: 8,
          aiTokens30d: 120000,
          aiCalls30d: 150,
          createdAt: '2026-12-01T00:00:00Z',
          updatedAt: '2026-12-10T00:00:00Z',
        },
      ],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.spyOn(platformApi, 'getPlatformLicenseCodes').mockResolvedValue({
      content: [],
      page: 0,
      size: 50,
      totalElements: 0,
      totalPages: 0,
      first: true,
      last: true,
    })
    vi.spyOn(platformApi, 'getPlatformPlans').mockResolvedValue([
      {
        code: 'STARTER',
        name: '标准版',
        description: '基础 CRM 能力',
        monthlyPrice: 0,
        yearlyPrice: 0,
        defaultDurationDays: 365,
        defaultMaxMembers: 10,
        defaultAiTokenBudget: 0,
        agentModeEnabled: false,
        customerServiceEnabled: false,
        sortOrder: 10,
        builtIn: true,
        active: true,
        tenantCount: 7,
        createdAt: '2026-12-01T00:00:00Z',
        updatedAt: '2026-12-01T00:00:00Z',
      },
      {
        code: 'SVIP',
        name: '企业 SVIP',
        description: '全功能 AI Agent 与智能客服',
        monthlyPrice: 4999,
        yearlyPrice: 49800,
        defaultDurationDays: 365,
        defaultMaxMembers: 50,
        defaultAiTokenBudget: 0,
        agentModeEnabled: true,
        customerServiceEnabled: true,
        sortOrder: 30,
        builtIn: true,
        active: true,
        tenantCount: 5,
        createdAt: '2026-12-01T00:00:00Z',
        updatedAt: '2026-12-01T00:00:00Z',
      },
    ])
    const createPlanSpy = vi.spyOn(platformApi, 'createPlatformPlan').mockResolvedValue({
      code: 'ENTERPRISE',
      name: '企业定制版',
      description: '专属定制方案',
      monthlyPrice: 9999,
      yearlyPrice: 99800,
      defaultDurationDays: 365,
      defaultMaxMembers: 200,
      defaultAiTokenBudget: 0,
      agentModeEnabled: true,
      customerServiceEnabled: true,
      sortOrder: 40,
      builtIn: false,
      active: true,
      tenantCount: 0,
      createdAt: '2026-12-12T06:00:00Z',
      updatedAt: '2026-12-12T06:00:00Z',
    })
    const generateSpy = vi.spyOn(platformApi, 'generatePlatformLicenseCodes').mockResolvedValue([
      {
        id: 'code-1',
        code: 'SVIP-8K9M-2P4X-Q7RT',
        planCode: 'SVIP',
        durationDays: 365,
        maxMembers: 50,
        status: 'ACTIVE',
        note: '星辰年费',
        redeemedOrganizationId: null,
        redeemedOrganizationName: null,
        redeemedByEmail: null,
        redeemedAt: null,
        expiresAt: null,
        createdAt: '2026-12-12T06:00:00Z',
      },
    ])

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
    })
    const user = userEvent.setup()

    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter>
          <PlatformAdminPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(await screen.findByText('星辰新能源')).toBeInTheDocument()
    expect(screen.getByText('12')).toBeInTheDocument()

    await user.click(screen.getByRole('tab', { name: '套餐管理' }))
    expect(await screen.findByText('平台套餐目录')).toBeInTheDocument()
    expect(screen.getByText('企业 SVIP')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /新增套餐/ }))
    await user.type(screen.getByLabelText('套餐标识（英文大写）'), 'enterprise')
    await user.type(screen.getByLabelText('套餐名称'), '企业定制版')
    await user.click(screen.getByRole('button', { name: '保存套餐' }))
    expect(createPlanSpy).toHaveBeenCalledWith(expect.objectContaining({ code: 'ENTERPRISE', name: '企业定制版' }))

    await user.click(screen.getByRole('tab', { name: /套餐激活码/ }))
    await user.click(screen.getByRole('button', { name: /立即生成激活码/ }))

    expect(generateSpy).toHaveBeenCalled()
    expect(await screen.findByText('SVIP-8K9M-2P4X-Q7RT')).toBeInTheDocument()
  })
})
