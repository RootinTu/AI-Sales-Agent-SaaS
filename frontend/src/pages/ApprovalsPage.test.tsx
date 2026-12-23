import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import { approveApproval } from '../api/approvals-api'
import { ApprovalsPage } from './ApprovalsPage'

vi.mock('../auth/use-auth', () => ({ useIsGuest: () => false }))
vi.mock('../api/approvals-api', () => ({
  getPendingApprovals: async () => ({ content: [{
    id: 'draft-approval', customerId: 'customer', customerName: '客户甲',
    actionType: 'GENERATE_EMAIL_DRAFT', riskLevel: 'LOW', requestedAt: '2026-12-01T12:30:00Z',
    preview: { action: '整理报价', subject: '报价草稿', body: '约定的沟通内容' },
  }] }),
  approveApproval: vi.fn(async () => ({
    actionType: 'GENERATE_EMAIL_DRAFT', customerId: 'customer', actionStatus: 'SUCCEEDED',
  })),
  rejectApproval: vi.fn(),
}))

afterEach(cleanup)

it('审批草稿展示主题和正文，成功后明确未发送并刷新客户时间线', async () => {
  const client = new QueryClient()
  const invalidate = vi.spyOn(client, 'invalidateQueries')
  render(<QueryClientProvider client={client}><ApprovalsPage /></QueryClientProvider>)
  const preview = await screen.findByLabelText('邮件草稿预览')
  expect(preview).toHaveTextContent('报价草稿')
  expect(preview).toHaveTextContent('约定的沟通内容')
  expect(preview).not.toHaveTextContent('收件人')
  await userEvent.setup().click(screen.getByRole('button', { name: '批准' }))
  expect(await screen.findByRole('status')).toHaveTextContent('邮件草稿已保存至客户时间线，未发送')
  expect(approveApproval).toHaveBeenCalledTimes(1)
  expect(invalidate).toHaveBeenCalledWith({ queryKey: ['customer-interactions', 'customer'] })
})
