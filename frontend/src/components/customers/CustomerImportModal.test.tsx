import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { CustomerImportModal } from './CustomerImportModal'
import {
  confirmCustomerImport,
  downloadCustomerImportErrors,
  downloadCustomerImportTemplate,
  listCustomerImportRows,
  previewCustomerImport,
} from '../../api/customers-api'

vi.mock('../../api/customers-api', () => ({
  downloadCustomerImportTemplate: vi.fn(),
  previewCustomerImport: vi.fn(),
  listCustomerImportRows: vi.fn(),
  confirmCustomerImport: vi.fn(),
  downloadCustomerImportErrors: vi.fn(),
}))

describe('CustomerImportModal', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    vi.mocked(downloadCustomerImportTemplate).mockResolvedValue('客户导入模板.xlsx')
    vi.mocked(previewCustomerImport).mockResolvedValue({
      jobId: 'job-1',
      filename: 'customers.xlsx',
      fileSha256: 'abc',
      status: 'PREVIEWED',
      totalRows: 350,
      validRows: 348,
      exactDuplicateRows: 1,
      suspectedDuplicateRows: 1,
      errorRows: 0,
      previewLimit: 50,
      expiresAt: '2026-12-22T12:00:00Z',
      rows: [
        {
          lineNumber: 2,
          status: 'VALID',
          customerName: '星河制造',
          industry: '制造',
          stage: 'QUALIFIED',
          ownerName: '陈默',
          primaryContactName: '张经理',
          primaryContactEmail: 'z@xinghe.com',
          primaryContactPhone: '021-58881234',
          errorField: null,
          errorReason: null,
          matchedCustomers: [],
          fieldDiffs: [],
        },
        {
          lineNumber: 4,
          status: 'EXACT_DUPLICATE',
          customerName: '已有企业',
          industry: '制造',
          stage: null,
          ownerName: '陈默',
          primaryContactName: '王总',
          primaryContactEmail: 'w@old.com',
          primaryContactPhone: null,
          errorField: '客户名称',
          errorReason: '已存在同名客户',
          matchedCustomers: [
            {
              id: 'cust-2',
              name: '已有企业',
              stage: 'WON',
              ownerName: '李强',
              primaryContactEmail: 'w@old.com',
              primaryContactPhone: null,
              matchReason: '客户名称精确匹配',
            },
          ],
          fieldDiffs: [
            { field: 'website', label: '企业官网', beforeValue: '（空）', afterValue: 'https://existing.example.com' },
          ],
        },
      ],
    })
    vi.mocked(listCustomerImportRows).mockResolvedValue({
      content: [
        {
          lineNumber: 350,
          status: 'SUSPECTED_DUPLICATE',
          customerName: '远景智造',
          industry: 'SaaS',
          stage: null,
          ownerName: '陈默',
          primaryContactName: '林总',
          primaryContactEmail: 'lin@yuanjing.com',
          primaryContactPhone: '13800138000',
          errorField: '客户名称',
          errorReason: '与已有客户高度相似',
          matchedCustomers: [
            {
              id: 'cust-1',
              name: '远景智造有限公司',
              stage: 'PROPOSAL',
              ownerName: '李强',
              primaryContactEmail: 'old@yuanjing.com',
              primaryContactPhone: null,
              matchReason: '客户名称相似',
            },
          ],
          fieldDiffs: [],
        },
      ],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
      first: true,
      last: true,
    })
    vi.mocked(confirmCustomerImport).mockResolvedValue({
      jobId: 'job-1',
      filename: 'customers.xlsx',
      fileSha256: 'abc',
      status: 'COMPLETED',
      totalRows: 350,
      validRows: 348,
      exactDuplicateRows: 1,
      suspectedDuplicateRows: 1,
      errorRows: 0,
      importedCount: 349,
      updatedCount: 1,
      skippedCount: 0,
      failedCount: 0,
      message: '导入完成：新增 349 条，更新 1 条，跳过 0 条，失败 0 条。',
      createdAt: '2026-12-22T09:00:00Z',
      confirmedAt: '2026-12-22T09:01:00Z',
      completedAt: '2026-12-22T09:01:01Z',
      expiresAt: '2026-12-22T11:00:00Z',
    })
    vi.mocked(downloadCustomerImportErrors).mockResolvedValue('客户导入错误明细.xlsx')
  })

  afterEach(cleanup)

  it('shows field-level update diffs, fetches suspected rows beyond row 200 via server filter, and confirms both', async () => {
    const onClose = vi.fn()
    const onImported = vi.fn()
    render(<CustomerImportModal onClose={onClose} onImported={onImported} />)

    const user = userEvent.setup()
    await user.click(screen.getByRole('button', { name: /下载 Excel 模板/ }))
    expect(downloadCustomerImportTemplate).toHaveBeenCalledWith('xlsx')

    const file = new File(['dummy'], 'customers.xlsx', {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    })
    await user.upload(screen.getByLabelText('选择客户导入文件'), file)

    expect(await screen.findByText('星河制造')).toBeInTheDocument()
    // 展示字段级修改前后差异
    expect(screen.getByText(/企业官网：（空） →/)).toBeInTheDocument()
    expect(screen.getByText('https://existing.example.com')).toBeInTheDocument()

    // 勾选显式更新第 4 行
    await user.click(screen.getByRole('checkbox', { name: /启用显式更新模式/ }))
    await user.click(screen.getByLabelText('按上述差异更新'))

    // 切换到服务端「疑似重复」筛选，定位第 350 行（超出前 200 行）并勾选导入
    await user.click(screen.getByRole('button', { name: '疑似重复' }))
    await waitFor(() => {
      expect(listCustomerImportRows).toHaveBeenCalledWith('job-1', {
        status: 'SUSPECTED_DUPLICATE',
        page: 0,
        size: 50,
      })
    })
    expect(await screen.findByText('远景智造')).toBeInTheDocument()
    await user.click(screen.getByLabelText('仍作为新客户导入'))

    await user.click(screen.getByRole('button', { name: /确认正式导入 \(350\)/ }))
    await waitFor(() => {
      expect(confirmCustomerImport).toHaveBeenCalledWith(expect.objectContaining({
        jobId: 'job-1',
        importSuspectedRowNumbers: [350],
        updateExisting: true,
        updateRowNumbers: [4],
      }))
    })

    expect(await screen.findByText('导入任务已完成')).toBeInTheDocument()
    expect(onImported).toHaveBeenCalledTimes(1)
  })
})
