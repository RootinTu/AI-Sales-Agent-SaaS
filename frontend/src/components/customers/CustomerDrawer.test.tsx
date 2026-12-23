import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Customer } from '../../api/customers-api'
import { CustomerDrawer } from './CustomerDrawer'

describe('CustomerDrawer', () => {
  afterEach(cleanup)

  it('submits null primaryContactName when user clears contact name while keeping email and phone', async () => {
    const customer: Customer = {
      id: 'cust-bravo',
      name: 'BravoTest',
      website: null,
      industry: '软件服务',
      employeeRange: '50-200',
      stage: 'QUALIFIED',
      status: 'ACTIVE',
      source: 'MANUAL',
      ownerMemberId: 'owner-1',
      ownerName: '陈默',
      score: 80,
      estimatedValue: 120000,
      nextAction: null,
      lastInteractionAt: null,
      nextFollowUpAt: null,
      primaryContact: {
        name: 'Li',
        email: 'b@example.com',
        phone: '+86-13800138000',
      },
      createdAt: '2026-12-23T00:00:00Z',
      updatedAt: '2026-12-23T00:00:00Z',
      version: 1,
    }
    const onSubmit = vi.fn().mockResolvedValue(undefined)

    render(
      <CustomerDrawer
        mode="edit"
        customer={customer}
        owners={[{ id: 'owner-1', name: '陈默' }]}
        pending={false}
        onClose={vi.fn()}
        onSubmit={onSubmit}
        activeTab="profile"
        onTabChange={vi.fn()}
      />,
    )

    const user = userEvent.setup()
    const nameInput = screen.getByLabelText('姓名')
    expect(nameInput).toHaveValue('Li')
    await user.clear(nameInput)
    await user.click(screen.getByRole('button', { name: '保存修改' }))

    await waitFor(() => {
      expect(onSubmit).toHaveBeenCalledWith(expect.objectContaining({
        name: 'BravoTest',
        primaryContactName: null,
        primaryContactEmail: 'b@example.com',
        primaryContactPhone: '+86-13800138000',
      }))
    })
  })

  it('renders empty name input with preserved email and phone when reopening a contact without name', () => {
    const customer: Customer = {
      id: 'cust-bravo',
      name: 'BravoTest',
      website: null,
      industry: '软件服务',
      employeeRange: '50-200',
      stage: 'QUALIFIED',
      status: 'ACTIVE',
      source: 'MANUAL',
      ownerMemberId: 'owner-1',
      ownerName: '陈默',
      score: 80,
      estimatedValue: 120000,
      nextAction: null,
      lastInteractionAt: null,
      nextFollowUpAt: null,
      primaryContact: {
        name: null,
        email: 'b@example.com',
        phone: '+86-13800138000',
      },
      createdAt: '2026-12-23T00:00:00Z',
      updatedAt: '2026-12-23T00:00:00Z',
      version: 2,
    }

    render(
      <CustomerDrawer
        mode="edit"
        customer={customer}
        owners={[{ id: 'owner-1', name: '陈默' }]}
        pending={false}
        onClose={vi.fn()}
        onSubmit={vi.fn()}
        activeTab="profile"
        onTabChange={vi.fn()}
      />,
    )

    expect(screen.getByLabelText('姓名')).toHaveValue('')
    expect(screen.getByLabelText('邮箱')).toHaveValue('b@example.com')
    expect(screen.getByLabelText('手机号')).toHaveValue('+86-13800138000')
  })

  it('preserves exact sub-second nextFollowUpAt when editing unrelated fields like contact name and industry', async () => {
    const exactFollowUpAt = '2026-12-30T05:23:45.123456Z'
    const customer: Customer = {
      id: 'cust-precision',
      name: 'PrecisionCo',
      website: null,
      industry: '软件服务',
      employeeRange: '50-200',
      stage: 'QUALIFIED',
      status: 'ACTIVE',
      source: 'MANUAL',
      ownerMemberId: 'owner-1',
      ownerName: '陈默',
      score: 80,
      estimatedValue: 120000,
      nextAction: '方案评审',
      lastInteractionAt: null,
      nextFollowUpAt: exactFollowUpAt,
      primaryContact: {
        name: 'Li',
        email: 'b@example.com',
        phone: '+86-13800138000',
      },
      createdAt: '2026-12-23T00:00:00Z',
      updatedAt: '2026-12-23T00:00:00Z',
      version: 1,
    }
    const onSubmit = vi.fn().mockResolvedValue(undefined)

    render(
      <CustomerDrawer
        mode="edit"
        customer={customer}
        owners={[{ id: 'owner-1', name: '陈默' }]}
        pending={false}
        onClose={vi.fn()}
        onSubmit={onSubmit}
        activeTab="profile"
        onTabChange={vi.fn()}
      />,
    )

    const user = userEvent.setup()
    await user.clear(screen.getByLabelText('姓名'))
    const industryInput = screen.getByLabelText('所属行业')
    await user.clear(industryInput)
    await user.type(industryInput, '工业制造')
    await user.click(screen.getByRole('button', { name: '保存修改' }))

    await waitFor(() => {
      expect(onSubmit).toHaveBeenCalledWith(expect.objectContaining({
        name: 'PrecisionCo',
        industry: '工业制造',
        primaryContactName: null,
        primaryContactEmail: 'b@example.com',
        primaryContactPhone: '+86-13800138000',
        nextFollowUpAt: exactFollowUpAt,
      }))
    })
  })

  it('converts or clears nextFollowUpAt when the user actively edits the follow-up time field', async () => {
    const customer: Customer = {
      id: 'cust-time-edit',
      name: 'TimeEditCo',
      website: null,
      industry: '软件服务',
      employeeRange: null,
      stage: 'LEAD',
      status: 'ACTIVE',
      source: 'MANUAL',
      ownerMemberId: 'owner-1',
      ownerName: '陈默',
      score: null,
      estimatedValue: null,
      nextAction: null,
      lastInteractionAt: null,
      nextFollowUpAt: '2026-12-30T05:23:45.123456Z',
      primaryContact: null,
      createdAt: '2026-12-23T00:00:00Z',
      updatedAt: '2026-12-23T00:00:00Z',
      version: 1,
    }
    const onSubmit = vi.fn().mockResolvedValue(undefined)

    const { rerender } = render(
      <CustomerDrawer
        key="edit-1"
        mode="edit"
        customer={customer}
        owners={[{ id: 'owner-1', name: '陈默' }]}
        pending={false}
        onClose={vi.fn()}
        onSubmit={onSubmit}
        activeTab="profile"
        onTabChange={vi.fn()}
      />,
    )

    const user = userEvent.setup()
    const followUpInput = screen.getByLabelText('下次跟进时间')
    await user.clear(followUpInput)
    await user.type(followUpInput, '2026-12-31T14:30')
    await user.click(screen.getByRole('button', { name: '保存修改' }))

    await waitFor(() => {
      expect(onSubmit).toHaveBeenLastCalledWith(expect.objectContaining({
        nextFollowUpAt: new Date('2026-12-31T14:30').toISOString(),
      }))
    })

    // 主动清空跟进时间时应提交 null
    rerender(
      <CustomerDrawer
        key="edit-2"
        mode="edit"
        customer={customer}
        owners={[{ id: 'owner-1', name: '陈默' }]}
        pending={false}
        onClose={vi.fn()}
        onSubmit={onSubmit}
        activeTab="profile"
        onTabChange={vi.fn()}
      />,
    )
    await user.clear(screen.getByLabelText('下次跟进时间'))
    await user.click(screen.getByRole('button', { name: '保存修改' }))

    await waitFor(() => {
      expect(onSubmit).toHaveBeenLastCalledWith(expect.objectContaining({
        nextFollowUpAt: null,
      }))
    })
  })
})
