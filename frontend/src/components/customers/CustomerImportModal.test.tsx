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
      expect(listCustomerImportRows).toHaveBeenCalledWith('job-1', expect.objectContaining({
        status: 'SUSPECTED_DUPLICATE',
        page: 0,
        size: 50,
      }))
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

  it('disables import checkbox for multi-exact-match and file-duplicate rows and lists all matched customers', async () => {
    vi.mocked(previewCustomerImport).mockResolvedValueOnce({
      jobId: 'job-dup',
      filename: 'dups.csv',
      fileSha256: 'def',
      status: 'PREVIEWED',
      totalRows: 3,
      validRows: 0,
      exactDuplicateRows: 1,
      suspectedDuplicateRows: 2,
      errorRows: 0,
      previewLimit: 50,
      expiresAt: '2026-12-22T12:00:00Z',
      rows: [
        {
          lineNumber: 2,
          status: 'EXACT_DUPLICATE',
          duplicateKind: 'FILE_DUPLICATE',
          customerName: '文件内重复公司',
          industry: null,
          stage: null,
          ownerName: '陈默',
          primaryContactName: null,
          primaryContactEmail: null,
          primaryContactPhone: null,
          errorField: '客户名称',
          errorReason: '与第 1 行重复',
          matchedCustomers: [],
          fieldDiffs: [],
        },
        {
          lineNumber: 3,
          status: 'SUSPECTED_DUPLICATE',
          duplicateKind: 'MULTI_EXACT_MATCH',
          customerName: '多条精确冲突公司',
          industry: null,
          stage: null,
          ownerName: '陈默',
          primaryContactName: null,
          primaryContactEmail: 'dup@x.com',
          primaryContactPhone: null,
          errorField: '重复冲突',
          errorReason: '精确匹配到多个组织已有客户（2 条）',
          matchedCustomers: [
            { id: 'c1', name: '已有甲', stage: 'LEAD', ownerName: '李强', primaryContactEmail: null, primaryContactPhone: null, matchReason: '客户名称完全一致' },
            { id: 'c2', name: '已有乙', stage: 'WON', ownerName: '王总', primaryContactEmail: 'dup@x.com', primaryContactPhone: null, matchReason: '联系人邮箱一致' },
          ],
          fieldDiffs: [],
        },
        {
          lineNumber: 4,
          status: 'SUSPECTED_DUPLICATE',
          duplicateKind: 'FUZZY_MATCH',
          customerName: '模糊相似公司',
          industry: null,
          stage: null,
          ownerName: '陈默',
          primaryContactName: null,
          primaryContactEmail: null,
          primaryContactPhone: null,
          errorField: '客户名称',
          errorReason: '名称高度相似',
          matchedCustomers: [
            { id: 'c3', name: '模糊相似有限公司', stage: 'LEAD', ownerName: '李强', primaryContactEmail: null, primaryContactPhone: null, matchReason: '客户名称相似' },
          ],
          fieldDiffs: [],
        },
      ],
    })

    render(<CustomerImportModal onClose={vi.fn()} onImported={vi.fn()} />)
    const user = userEvent.setup()
    await user.upload(screen.getByLabelText('选择客户导入文件'), new File(['x'], 'dups.csv', { type: 'text/csv' }))

    expect(await screen.findByText('文件内重复（跳过或修改后重新上传）')).toBeInTheDocument()
    expect(screen.getByText('需人工解决多条精确冲突（不可直接导入）')).toBeInTheDocument()
    // 展示全部两条匹配客户
    expect(screen.getByText(/匹配：已有甲/)).toBeInTheDocument()
    expect(screen.getByText(/匹配：已有乙/)).toBeInTheDocument()
    // 只有模糊相似行渲染「仍作为新客户导入」复选框
    expect(screen.getAllByLabelText('仍作为新客户导入')).toHaveLength(1)
  })

  it('cancels stale job-1 row fetch on re-upload so delayed response cannot pollute job-2 or cause cross-job confirmation', async () => {
    let resolveJob1Rows!: (value: Awaited<ReturnType<typeof listCustomerImportRows>>) => void
    let capturedSignal: AbortSignal | undefined
    vi.mocked(listCustomerImportRows).mockImplementationOnce((_jobId, options) => {
      capturedSignal = options?.signal
      return new Promise((resolve) => {
        resolveJob1Rows = resolve
      })
    })

    const job2Preview: Awaited<ReturnType<typeof previewCustomerImport>> = {
      jobId: 'job-2',
      filename: 'file-b.csv',
      fileSha256: 'bbb',
      status: 'PREVIEWED',
      totalRows: 1,
      validRows: 1,
      exactDuplicateRows: 0,
      suspectedDuplicateRows: 0,
      errorRows: 0,
      previewLimit: 50,
      expiresAt: '2026-12-22T12:00:00Z',
      rows: [
        {
          lineNumber: 2,
          status: 'VALID',
          customerName: '文件B全新客户',
          industry: '新能源',
          stage: 'LEAD',
          ownerName: '陈默',
          primaryContactName: '周总',
          primaryContactEmail: 'zhou@fileb.com',
          primaryContactPhone: '+86-13900139000',
          errorField: null,
          errorReason: null,
          matchedCustomers: [],
          fieldDiffs: [],
        },
      ],
    }

    render(<CustomerImportModal onClose={vi.fn()} onImported={vi.fn()} />)
    const user = userEvent.setup()

    // 1. 上传文件 A（job-1）并请求疑似重复筛选（延迟 Promise）
    await user.upload(screen.getByLabelText('选择客户导入文件'), new File(['a'], 'file-a.xlsx', {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    }))
    expect(await screen.findByText('星河制造')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '疑似重复' }))

    // 加载明细期间严禁正式确认
    expect(await screen.findByText('正在加载预览明细…')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /确认正式导入/ })).toBeDisabled()

    // 2. 点击「重新上传」-> 立即取消旧请求并作废 job-1 状态
    await user.click(screen.getByRole('button', { name: '重新上传' }))
    expect(capturedSignal?.aborted).toBe(true)

    // 3. 上传文件 B（job-2）
    vi.mocked(previewCustomerImport).mockResolvedValueOnce(job2Preview)
    await user.upload(screen.getByLabelText('选择客户导入文件'), new File(['b'], 'file-b.csv', { type: 'text/csv' }))
    expect(await screen.findByText('文件B全新客户')).toBeInTheDocument()

    // 4. 此时 job-1 延迟响应才返回（即便模拟未因 abort 拒绝而是正常 resolve），绝不能覆盖 job-2 列表
    resolveJob1Rows({
      content: [
        {
          lineNumber: 350,
          status: 'SUSPECTED_DUPLICATE',
          duplicateKind: 'FUZZY_MATCH',
          customerName: '文件A旧客户350',
          industry: 'SaaS',
          stage: null,
          ownerName: '陈默',
          primaryContactName: '林总',
          primaryContactEmail: 'old@filea.com',
          primaryContactPhone: '13800138000',
          errorField: '客户名称',
          errorReason: '与已有客户高度相似',
          matchedCustomers: [],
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

    // 等待微任务 flush，断言文件 A 第 350 行绝不出现，文件 B 行完整保留
    await waitFor(() => {
      expect(screen.getByText('文件B全新客户')).toBeInTheDocument()
    })
    expect(screen.queryByText('文件A旧客户350')).not.toBeInTheDocument()
    expect(screen.queryByLabelText('仍作为新客户导入')).not.toBeInTheDocument()

    // 5. 正式确认提交的必须是 job-2，且不包含任何来自 job-1 的行号
    vi.mocked(confirmCustomerImport).mockResolvedValueOnce({
      jobId: 'job-2',
      filename: 'file-b.csv',
      fileSha256: 'bbb',
      status: 'COMPLETED',
      totalRows: 1,
      validRows: 1,
      exactDuplicateRows: 0,
      suspectedDuplicateRows: 0,
      errorRows: 0,
      importedCount: 1,
      updatedCount: 0,
      skippedCount: 0,
      failedCount: 0,
      message: '导入完成：新增 1 条。',
      createdAt: '2026-12-22T09:00:00Z',
      confirmedAt: '2026-12-22T09:01:00Z',
      completedAt: '2026-12-22T09:01:01Z',
      expiresAt: '2026-12-22T11:00:00Z',
    })
    await user.click(screen.getByRole('button', { name: /确认正式导入 \(1\)/ }))
    await waitFor(() => {
      expect(confirmCustomerImport).toHaveBeenCalledWith(expect.objectContaining({
        jobId: 'job-2',
        importSuspectedRowNumbers: [],
        updateExisting: false,
        updateRowNumbers: [],
      }))
    })
  })

  it('ignores out-of-order filter responses and hides stale table with retry when filter request fails', async () => {
    let resolveSlowSuspected!: (value: Awaited<ReturnType<typeof listCustomerImportRows>>) => void
    let slowSignal: AbortSignal | undefined
    vi.mocked(listCustomerImportRows)
      .mockImplementationOnce((_jobId, options) => {
        slowSignal = options?.signal
        return new Promise((resolve) => {
          resolveSlowSuspected = resolve
        })
      })
      .mockRejectedValueOnce(new Error('预览明细服务超时'))
      .mockResolvedValueOnce({
        content: [
          {
            lineNumber: 99,
            status: 'ERROR',
            customerName: '坏格式企业',
            industry: null,
            stage: null,
            ownerName: '陈默',
            primaryContactName: null,
            primaryContactEmail: 'bad-email',
            primaryContactPhone: null,
            errorField: '联系人邮箱',
            errorReason: '邮箱格式不正确',
            matchedCustomers: [],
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

    render(<CustomerImportModal onClose={vi.fn()} onImported={vi.fn()} />)
    const user = userEvent.setup()

    await user.upload(screen.getByLabelText('选择客户导入文件'), new File(['x'], 'customers.xlsx', {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    }))
    expect(await screen.findByText('星河制造')).toBeInTheDocument()

    // 先点「疑似重复」（慢请求），未返回时立刻切到「校验错误」（失败）
    await user.click(screen.getByRole('button', { name: '疑似重复' }))
    await user.click(screen.getByRole('button', { name: '校验错误' }))
    expect(slowSignal?.aborted).toBe(true)

    // 失败时必须隐藏旧的 ALL 表格（星河制造不可继续冒充校验错误结果），且禁用确认按钮并提供重试
    expect(await screen.findByText('当前筛选明细加载失败')).toBeInTheDocument()
    expect(screen.queryByText('星河制造')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /确认正式导入/ })).toBeDisabled()

    // 此时旧的「疑似重复」慢请求才返回 -> 必须被丢弃，不能覆写当前失败态或伪造数据
    resolveSlowSuspected({
      content: [
        {
          lineNumber: 350,
          status: 'SUSPECTED_DUPLICATE',
          duplicateKind: 'FUZZY_MATCH',
          customerName: '乱序旧筛选客户',
          industry: 'SaaS',
          stage: null,
          ownerName: '陈默',
          primaryContactName: '林总',
          primaryContactEmail: 'lin@stale.com',
          primaryContactPhone: null,
          errorField: null,
          errorReason: null,
          matchedCustomers: [],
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
    await waitFor(() => {
      expect(screen.getByText('当前筛选明细加载失败')).toBeInTheDocument()
    })
    expect(screen.queryByText('乱序旧筛选客户')).not.toBeInTheDocument()

    // 点击重试加载后正常恢复当前「校验错误」明细，且确认按钮恢复可用
    await user.click(screen.getByRole('button', { name: '重试加载' }))
    expect(await screen.findByText('坏格式企业')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /确认正式导入/ })).toBeEnabled()
  })

  it('prevents selecting single-exact-match rows with zero field diffs even when update mode is enabled', async () => {
    vi.mocked(previewCustomerImport).mockResolvedValueOnce({
      jobId: 'job-nodiff',
      filename: 'reimport.xlsx',
      fileSha256: 'nodiff',
      status: 'PREVIEWED',
      totalRows: 2,
      validRows: 0,
      exactDuplicateRows: 2,
      suspectedDuplicateRows: 0,
      errorRows: 0,
      previewLimit: 50,
      expiresAt: '2026-12-23T12:00:00Z',
      rows: [
        {
          lineNumber: 2,
          status: 'EXACT_DUPLICATE',
          duplicateKind: 'SINGLE_EXACT_MATCH',
          customerName: '完全未变化客户',
          industry: '制造',
          stage: 'QUALIFIED',
          ownerName: '陈默',
          primaryContactName: '张总',
          primaryContactEmail: 'same@example.com',
          primaryContactPhone: '+86-13800138000',
          errorField: '客户名称',
          errorReason: '与组织已有客户确定重复',
          matchedCustomers: [
            {
              id: 'cust-same',
              name: '完全未变化客户',
              stage: 'QUALIFIED',
              ownerName: '陈默',
              primaryContactEmail: 'same@example.com',
              primaryContactPhone: '+86-13800138000',
              matchReason: '客户名称完全一致',
            },
          ],
          fieldDiffs: [],
        },
        {
          lineNumber: 3,
          status: 'EXACT_DUPLICATE',
          duplicateKind: 'SINGLE_EXACT_MATCH',
          customerName: '有跟进时间变化客户',
          industry: '制造',
          stage: 'QUALIFIED',
          ownerName: '陈默',
          primaryContactName: '李总',
          primaryContactEmail: 'changed@example.com',
          primaryContactPhone: null,
          errorField: '客户名称',
          errorReason: '与组织已有客户确定重复',
          matchedCustomers: [
            {
              id: 'cust-changed',
              name: '有跟进时间变化客户',
              stage: 'QUALIFIED',
              ownerName: '陈默',
              primaryContactEmail: 'changed@example.com',
              primaryContactPhone: null,
              matchReason: '客户名称完全一致',
            },
          ],
          fieldDiffs: [
            { field: 'nextFollowUpAt', label: '下次跟进时间', beforeValue: '2026-12-30 13:23:45', afterValue: '2026-12-30 13:23:00' },
          ],
        },
      ],
    })

    render(<CustomerImportModal onClose={vi.fn()} onImported={vi.fn()} />)
    const user = userEvent.setup()
    await user.upload(screen.getByLabelText('选择客户导入文件'), new File(['x'], 'reimport.xlsx', {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    }))

    expect(await screen.findByText('完全未变化客户')).toBeInTheDocument()
    expect(screen.getByText('无字段变化（自动跳过）')).toBeInTheDocument()
    expect(screen.getByText('默认跳过（开启更新模式后可更新）')).toBeInTheDocument()

    // 开启显式更新模式后，仅存在实际差异的第 3 行允许勾选，无差异的第 2 行仍禁止更新
    await user.click(screen.getByRole('checkbox', { name: /启用显式更新模式/ }))
    expect(screen.getByText('无字段变化（自动跳过）')).toBeInTheDocument()
    const updateCheckboxes = screen.getAllByLabelText('按上述差异更新')
    expect(updateCheckboxes).toHaveLength(1)
    await user.click(updateCheckboxes[0])

    await user.click(screen.getByRole('button', { name: /确认正式导入 \(1\)/ }))
    await waitFor(() => {
      expect(confirmCustomerImport).toHaveBeenCalledWith(expect.objectContaining({
        jobId: 'job-nodiff',
        updateExisting: true,
        updateRowNumbers: [3],
      }))
    })
  })
})
