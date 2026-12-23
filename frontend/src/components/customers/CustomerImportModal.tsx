import {
  CheckCircle,
  DownloadSimple,
  FileXls,
  SpinnerGap,
  UploadSimple,
  WarningCircle,
  X,
} from '@phosphor-icons/react'
import { useEffect, useRef, useState } from 'react'
import {
  confirmCustomerImport,
  downloadCustomerImportErrors,
  downloadCustomerImportTemplate,
  listCustomerImportRows,
  previewCustomerImport,
  type CustomerImportDuplicateKind,
  type CustomerImportJob,
  type CustomerImportPreview,
  type CustomerImportPreviewRow,
} from '../../api/customers-api'

interface CustomerImportModalProps {
  onClose: () => void
  onImported: () => void
}

type StatusFilter = 'ALL' | 'VALID' | 'EXACT_DUPLICATE' | 'SUSPECTED_DUPLICATE' | 'ERROR'

const statusLabels: Record<string, string> = {
  VALID: '可导入',
  EXACT_DUPLICATE: '确定重复',
  SUSPECTED_DUPLICATE: '疑似重复',
  ERROR: '校验错误',
}

const PREVIEW_PAGE_SIZE = 50

function createIdempotencyKey() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `import-${Date.now()}-${Math.random().toString(16).slice(2)}`
}

function resolveDuplicateKind(row: CustomerImportPreviewRow): CustomerImportDuplicateKind | null {
  if (row.duplicateKind) {
    return row.duplicateKind
  }
  if (row.status === 'EXACT_DUPLICATE') {
    return row.matchedCustomers.length === 1 ? 'SINGLE_EXACT_MATCH' : 'FILE_DUPLICATE'
  }
  if (row.status === 'SUSPECTED_DUPLICATE') {
    const anyFuzzy = row.matchedCustomers.some((m) => m.matchReason.includes('相似'))
    if (row.matchedCustomers.length > 1 && !anyFuzzy) {
      return 'MULTI_EXACT_MATCH'
    }
    return 'FUZZY_MATCH'
  }
  return null
}

export function CustomerImportModal({ onClose, onImported }: CustomerImportModalProps) {
  const fileInputRef = useRef<HTMLInputElement | null>(null)
  const activeJobIdRef = useRef<string | null>(null)
  const rowsRequestSeqRef = useRef(0)
  const rowsAbortRef = useRef<AbortController | null>(null)
  const previewRequestSeqRef = useRef(0)
  const previewAbortRef = useRef<AbortController | null>(null)

  const [step, setStep] = useState<'upload' | 'preview' | 'result'>('upload')
  const [dragActive, setDragActive] = useState(false)
  const [uploading, setUploading] = useState(false)
  const [loadingRows, setLoadingRows] = useState(false)
  const [rowsLoadFailed, setRowsLoadFailed] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const [downloading, setDownloading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const [preview, setPreview] = useState<CustomerImportPreview | null>(null)
  const [rows, setRows] = useState<CustomerImportPreviewRow[]>([])
  const [loadedRowsJobId, setLoadedRowsJobId] = useState<string | null>(null)
  const [rowPage, setRowPage] = useState(0)
  const [rowTotalElements, setRowTotalElements] = useState(0)
  const [rowTotalPages, setRowTotalPages] = useState(0)
  const [result, setResult] = useState<CustomerImportJob | null>(null)
  const [statusFilter, setStatusFilter] = useState<StatusFilter>('ALL')
  const [selection, setSelection] = useState<{
    jobId: string | null
    suspectedRows: number[]
    updateExisting: boolean
    updateRows: number[]
  }>({
    jobId: null,
    suspectedRows: [],
    updateExisting: false,
    updateRows: [],
  })
  const [confirmKey, setConfirmKey] = useState<string>(() => createIdempotencyKey())

  useEffect(() => () => {
    rowsRequestSeqRef.current += 1
    rowsAbortRef.current?.abort()
    rowsAbortRef.current = null
    previewRequestSeqRef.current += 1
    previewAbortRef.current?.abort()
    previewAbortRef.current = null
    activeJobIdRef.current = null
  }, [])

  function invalidatePendingRowRequests() {
    rowsRequestSeqRef.current += 1
    rowsAbortRef.current?.abort()
    rowsAbortRef.current = null
    setLoadingRows(false)
  }

  function handleResetToUpload() {
    if (confirming) return
    invalidatePendingRowRequests()
    previewRequestSeqRef.current += 1
    previewAbortRef.current?.abort()
    previewAbortRef.current = null
    activeJobIdRef.current = null
    setUploading(false)
    setPreview(null)
    setRows([])
    setLoadedRowsJobId(null)
    setRowPage(0)
    setRowTotalElements(0)
    setRowTotalPages(0)
    setRowsLoadFailed(false)
    setStatusFilter('ALL')
    setSelection({
      jobId: null,
      suspectedRows: [],
      updateExisting: false,
      updateRows: [],
    })
    setError(null)
    setStep('upload')
  }

  async function handleDownloadTemplate(format: 'xlsx' | 'csv') {
    setError(null)
    setDownloading(true)
    try {
      await downloadCustomerImportTemplate(format)
    }
    catch (err) {
      setError(err instanceof Error ? err.message : '下载导入模板失败')
    }
    finally {
      setDownloading(false)
    }
  }

  async function fetchServerRows(jobId: string, nextStatus: StatusFilter, nextPage: number) {
    if (activeJobIdRef.current !== jobId) return
    rowsAbortRef.current?.abort()
    const controller = new AbortController()
    rowsAbortRef.current = controller
    const requestSeq = ++rowsRequestSeqRef.current

    setLoadingRows(true)
    setRowsLoadFailed(false)
    setError(null)
    try {
      const res = await listCustomerImportRows(jobId, {
        status: nextStatus,
        page: nextPage,
        size: PREVIEW_PAGE_SIZE,
        signal: controller.signal,
      })
      if (
        requestSeq !== rowsRequestSeqRef.current
        || activeJobIdRef.current !== jobId
        || controller.signal.aborted
      ) {
        return
      }
      setRows(res.content)
      setLoadedRowsJobId(jobId)
      setRowPage(res.page)
      setRowTotalElements(res.totalElements)
      setRowTotalPages(res.totalPages)
      setRowsLoadFailed(false)
    }
    catch (err) {
      if (
        requestSeq !== rowsRequestSeqRef.current
        || activeJobIdRef.current !== jobId
        || controller.signal.aborted
      ) {
        return
      }
      // 加载失败时清空旧筛选表格，防止展示与当前高亮筛选条件不一致的历史行
      setRows([])
      setRowPage(nextPage)
      setRowTotalElements(0)
      setRowTotalPages(0)
      setRowsLoadFailed(true)
      setError(err instanceof Error ? err.message : '加载预览明细失败')
    }
    finally {
      if (requestSeq === rowsRequestSeqRef.current && activeJobIdRef.current === jobId) {
        if (rowsAbortRef.current === controller) {
          rowsAbortRef.current = null
        }
        setLoadingRows(false)
      }
    }
  }

  async function handleFileSelected(file: File | null | undefined) {
    if (!file) return
    const lower = file.name.toLowerCase()
    if (!lower.endsWith('.xlsx') && !lower.endsWith('.csv')) {
      setError('仅支持 .xlsx 或 UTF-8 .csv 文件，请使用标准导入模板。')
      return
    }
    if (file.size > 10 * 1024 * 1024) {
      setError('文件大小超过 10 MB 限制，请拆分后导入。')
      return
    }

    // 上传新文件前立即取消并作废旧任务的全部在途预览与明细查询
    invalidatePendingRowRequests()
    previewAbortRef.current?.abort()
    const controller = new AbortController()
    previewAbortRef.current = controller
    const previewSeq = ++previewRequestSeqRef.current
    activeJobIdRef.current = null

    setError(null)
    setUploading(true)
    setRowsLoadFailed(false)
    try {
      const response = await previewCustomerImport(file, { signal: controller.signal })
      if (previewSeq !== previewRequestSeqRef.current || controller.signal.aborted) {
        return
      }
      activeJobIdRef.current = response.jobId
      setPreview(response)
      setRows(response.rows)
      setLoadedRowsJobId(response.jobId)
      setRowPage(0)
      setRowTotalElements(response.totalRows)
      setRowTotalPages(Math.max(1, Math.ceil(response.totalRows / PREVIEW_PAGE_SIZE)))
      setStatusFilter('ALL')
      setRowsLoadFailed(false)
      setSelection({
        jobId: response.jobId,
        suspectedRows: [],
        updateExisting: false,
        updateRows: [],
      })
      setConfirmKey(createIdempotencyKey())
      setStep('preview')
    }
    catch (err) {
      if (previewSeq !== previewRequestSeqRef.current || controller.signal.aborted) {
        return
      }
      setError(err instanceof Error ? err.message : '解析文件失败，请核对格式和表头。')
    }
    finally {
      if (previewSeq === previewRequestSeqRef.current) {
        if (previewAbortRef.current === controller) {
          previewAbortRef.current = null
        }
        setUploading(false)
      }
    }
  }

  function handleFilterChange(nextStatus: StatusFilter) {
    setStatusFilter(nextStatus)
    if (!preview || activeJobIdRef.current !== preview.jobId) return
    // 当文件行数超过首页或切换状态筛选时，走服务端全量筛选分页，保证第 200 行后的记录也可逐条核对与勾选
    if (typeof listCustomerImportRows === 'function' && (preview.totalRows > preview.rows.length || nextStatus !== 'ALL')) {
      void fetchServerRows(preview.jobId, nextStatus, 0)
    }
    else {
      invalidatePendingRowRequests()
      setError(null)
      setRowsLoadFailed(false)
      setRows(preview.rows)
      setLoadedRowsJobId(preview.jobId)
      setRowPage(0)
      setRowTotalElements(preview.totalRows)
      setRowTotalPages(Math.max(1, Math.ceil(preview.totalRows / PREVIEW_PAGE_SIZE)))
    }
  }

  function toggleSuspectedRow(lineNumber: number) {
    if (!preview || loadingRows || rowsLoadFailed || loadedRowsJobId !== preview.jobId) return
    setSelection((prev) => {
      if (prev.jobId !== preview.jobId) return prev
      const nextRows = prev.suspectedRows.includes(lineNumber)
        ? prev.suspectedRows.filter((n) => n !== lineNumber)
        : [...prev.suspectedRows, lineNumber]
      return { ...prev, suspectedRows: nextRows }
    })
  }

  function toggleUpdateRow(lineNumber: number) {
    if (!preview || loadingRows || rowsLoadFailed || loadedRowsJobId !== preview.jobId) return
    setSelection((prev) => {
      if (prev.jobId !== preview.jobId) return prev
      const nextRows = prev.updateRows.includes(lineNumber)
        ? prev.updateRows.filter((n) => n !== lineNumber)
        : [...prev.updateRows, lineNumber]
      return { ...prev, updateRows: nextRows }
    })
  }

  const selectionBelongsToCurrentJob = Boolean(
    preview
    && selection.jobId === preview.jobId
    && loadedRowsJobId === preview.jobId,
  )
  const selectedSuspectedRows = selectionBelongsToCurrentJob ? selection.suspectedRows : []
  const updateExisting = selectionBelongsToCurrentJob ? selection.updateExisting : false
  const selectedUpdateRows = selectionBelongsToCurrentJob && selection.updateExisting ? selection.updateRows : []

  async function handleConfirm() {
    if (!preview || confirming || uploading || loadingRows || rowsLoadFailed) return
    if (
      activeJobIdRef.current !== preview.jobId
      || selection.jobId !== preview.jobId
      || loadedRowsJobId !== preview.jobId
    ) {
      setError('当前预览明细与导入任务状态不一致，请刷新或重新上传后再确认导入。')
      return
    }
    invalidatePendingRowRequests()
    setError(null)
    setConfirming(true)
    try {
      const job = await confirmCustomerImport({
        jobId: preview.jobId,
        idempotencyKey: confirmKey,
        importSuspectedRowNumbers: selectedSuspectedRows,
        updateExisting,
        updateRowNumbers: updateExisting ? selectedUpdateRows : [],
      })
      if (activeJobIdRef.current !== preview.jobId) {
        return
      }
      setResult(job)
      setStep('result')
      onImported()
    }
    catch (err) {
      setError(err instanceof Error ? err.message : '正式导入执行失败，请重试。')
    }
    finally {
      setConfirming(false)
    }
  }

  async function handleDownloadErrors(format: 'xlsx' | 'csv') {
    const jobId = result?.jobId ?? preview?.jobId
    if (!jobId) return
    setError(null)
    setDownloading(true)
    try {
      await downloadCustomerImportErrors(jobId, format)
    }
    catch (err) {
      setError(err instanceof Error ? err.message : '下载错误明细失败')
    }
    finally {
      setDownloading(false)
    }
  }

  const plannedCreateCount = (preview?.validRows ?? 0) + selectedSuspectedRows.length
  const plannedUpdateCount = updateExisting ? selectedUpdateRows.length : 0
  const plannedActionCount = plannedCreateCount + plannedUpdateCount

  return (
    <div className="drawer-backdrop" role="dialog" aria-modal="true" aria-label="批量导入客户">
      <div className="surface modal-card modal-card-wide">
        <header className="modal-card-header">
          <div>
            <h2>Excel / CSV 客户批量导入</h2>
            <p>
              {step === 'upload' && '第 1 步 / 共 3 步：下载模板并上传客户文件（支持 .xlsx 与 UTF-8 .csv，单次最多 5,000 行）'}
              {step === 'preview' && `第 2 步 / 共 3 步：全量校验与去重预览（${preview?.filename ?? ''}，支持服务端分页查看全部行，此阶段尚未写入正式客户库）`}
              {step === 'result' && '第 3 步 / 共 3 步：导入执行结果与错误明细'}
            </p>
          </div>
          <button
            className="icon-button"
            type="button"
            aria-label="关闭导入窗口"
            disabled={uploading || confirming}
            onClick={onClose}
          >
            <X size={18} />
          </button>
        </header>

        {error ? (
          <div className="customer-query-state is-error" role="alert" style={{ marginBottom: 14 }}>
            <WarningCircle size={18} />
            <strong>操作提示</strong>
            <span>{error}</span>
          </div>
        ) : null}

        {step === 'upload' ? (
          <div className="import-upload-step">
            <div className="import-template-bar">
              <div>
                <strong>1. 先下载标准模板</strong>
                <p className="muted-cell">模板内置标准字段与填写说明，电话号码请按文本格式填写以保留前导 0 和国际区号。</p>
              </div>
              <div className="toolbar-controls">
                <button className="button button-secondary" type="button" disabled={downloading} onClick={() => void handleDownloadTemplate('xlsx')}>
                  <DownloadSimple size={15} />下载 Excel 模板 (.xlsx)
                </button>
                <button className="button button-secondary" type="button" disabled={downloading} onClick={() => void handleDownloadTemplate('csv')}>
                  下载 CSV 模板 (.csv)
                </button>
              </div>
            </div>

            <div
              className={`import-dropzone ${dragActive ? 'is-dragging' : ''}`}
              onDragOver={(event) => { event.preventDefault(); setDragActive(true) }}
              onDragLeave={() => setDragActive(false)}
              onDrop={(event) => {
                event.preventDefault()
                setDragActive(false)
                void handleFileSelected(event.dataTransfer.files?.[0])
              }}
            >
              <input
                ref={fileInputRef}
                type="file"
                accept=".xlsx,.csv"
                aria-label="选择客户导入文件"
                style={{ display: 'none' }}
                onChange={(event) => {
                  const file = event.target.files?.[0]
                  event.target.value = ''
                  void handleFileSelected(file)
                }}
              />
              {uploading ? (
                <>
                  <SpinnerGap className="is-spinning" size={28} />
                  <strong>正在解析并校验文件…</strong>
                  <span>正在检查必填字段、枚举值、负责人权限与重复客户</span>
                </>
              ) : (
                <>
                  <FileXls size={30} />
                  <strong>拖拽 .xlsx 或 .csv 文件到此，或点击选择文件</strong>
                  <span>单文件最大 10 MB，最多 5,000 行；不执行公式或宏</span>
                  <button
                    className="button button-primary"
                    type="button"
                    onClick={() => fileInputRef.current?.click()}
                  >
                    <UploadSimple size={15} />选择文件上传
                  </button>
                </>
              )}
            </div>
          </div>
        ) : null}

        {step === 'preview' && preview ? (
          <div className="import-preview-step">
            <div className="module-stat-grid import-summary-grid">
              <div><span>总数据行</span><strong>{preview.totalRows}</strong></div>
              <div><span>可正常导入</span><strong>{preview.validRows}</strong></div>
              <div><span>确定重复（默认跳过）</span><strong>{preview.exactDuplicateRows}</strong></div>
              <div><span>疑似重复（待确认）</span><strong>{preview.suspectedDuplicateRows}</strong></div>
              <div><span>校验错误</span><strong>{preview.errorRows}</strong></div>
            </div>

            {preview.exactDuplicateRows > 0 ? (
              <label className="import-update-toggle">
                <input
                  type="checkbox"
                  disabled={loadingRows || confirming || !selectionBelongsToCurrentJob}
                  checked={updateExisting}
                  onChange={(e) => {
                    const checked = e.target.checked
                    setSelection((prev) => {
                      if (prev.jobId !== preview.jobId) return prev
                      return {
                        ...prev,
                        updateExisting: checked,
                        updateRows: checked ? prev.updateRows : [],
                      }
                    })
                  }}
                />
                <span>
                  启用显式更新模式：仅更新下方明确勾选的“确定重复（单匹配组织库）”客户；空字段绝不覆盖已有有效数据（保留原有阶段/状态/来源），绝不自动变更已有负责人。
                </span>
              </label>
            ) : null}

            <div className="module-toolbar" style={{ padding: '10px 0' }}>
              <div className="segmented-filter" aria-label="预览行筛选">
                {(['ALL', 'VALID', 'EXACT_DUPLICATE', 'SUSPECTED_DUPLICATE', 'ERROR'] as StatusFilter[]).map((item) => (
                  <button
                    key={item}
                    type="button"
                    className={statusFilter === item ? 'is-active' : ''}
                    disabled={confirming}
                    onClick={() => handleFilterChange(item)}
                  >
                    {item === 'ALL' ? '全部' : statusLabels[item]}
                  </button>
                ))}
              </div>
              <span className="muted-cell">
                当前筛选共 {rowTotalElements} 行（已选疑似重复 {selectedSuspectedRows.length} 行{updateExisting ? ` · 已选更新 ${selectedUpdateRows.length} 行` : ''}）
              </span>
            </div>

            {loadingRows ? (
              <div className="customer-query-state"><SpinnerGap className="is-spinning" size={20} /><strong>正在加载预览明细…</strong></div>
            ) : rowsLoadFailed ? (
              <div className="customer-query-state is-error" role="status">
                <WarningCircle size={20} />
                <strong>当前筛选明细加载失败</strong>
                <span>为避免与当前筛选条件不一致，已隐藏旧表格，请重试加载后再核对或确认导入。</span>
                <button
                  className="compact-button is-primary"
                  type="button"
                  onClick={() => void fetchServerRows(preview.jobId, statusFilter, rowPage)}
                >
                  重试加载
                </button>
              </div>
            ) : (
              <div className="workspace-table-wrap import-preview-table-wrap">
                <table className="workspace-table">
                  <thead>
                    <tr>
                      <th>行号</th>
                      <th>状态</th>
                      <th>客户名称</th>
                      <th>联系人 / 邮箱 / 电话</th>
                      <th>负责人</th>
                      <th>校验 / 重复与字段差异</th>
                      <th>操作确认</th>
                    </tr>
                  </thead>
                  <tbody>
                    {(loadedRowsJobId === preview.jobId ? rows : []).map((row) => {
                      const matches = row.matchedCustomers ?? []
                      const diffs = row.fieldDiffs ?? []
                      const hasFieldDiffs = diffs.length > 0
                      const duplicateKind = resolveDuplicateKind(row)
                      const canSelectSuspected = row.status === 'SUSPECTED_DUPLICATE' && duplicateKind === 'FUZZY_MATCH'
                      const canSelectUpdate = updateExisting
                        && row.status === 'EXACT_DUPLICATE'
                        && duplicateKind === 'SINGLE_EXACT_MATCH'
                        && matches.length === 1
                        && hasFieldDiffs
                      return (
                        <tr key={`${preview.jobId}-${row.lineNumber}`}>
                          <td className="mono-value">{row.lineNumber}</td>
                          <td><span className={`import-status-tag is-${row.status.toLowerCase()}`}>{statusLabels[row.status] ?? row.status}</span></td>
                          <td><strong>{row.customerName || '—'}</strong><br /><small className="muted-cell">{row.industry || '未填行业'}</small></td>
                          <td>
                            <span>{row.primaryContactName || '—'}</span><br />
                            <small className="muted-cell">{[row.primaryContactEmail, row.primaryContactPhone].filter(Boolean).join(' · ') || '—'}</small>
                          </td>
                          <td>{row.ownerName || '默认当前人'}</td>
                          <td>
                            {row.errorReason ? <div><strong>{row.errorField ?? '字段'}：</strong>{row.errorReason}</div> : null}
                            {matches.map((matched) => (
                              <div key={matched.id}>
                                <small className="muted-cell">
                                  匹配：{matched.name}（{matched.matchReason}{matched.ownerName ? ` · 负责人 ${matched.ownerName}` : ''}）
                                </small>
                              </div>
                            ))}
                            {diffs.length > 0 ? (
                              <div className="import-field-diffs" aria-label="字段修改差异">
                                {diffs.map((d) => (
                                  <small key={d.field} className="import-diff-pill">
                                    {d.label}：{d.beforeValue} → <strong>{d.afterValue}</strong>
                                  </small>
                                ))}
                              </div>
                            ) : null}
                            {!row.errorReason && matches.length === 0 ? <span className="muted-cell">通过校验</span> : null}
                          </td>
                          <td>
                            {canSelectSuspected ? (
                              <label className="inline-check">
                                <input
                                  type="checkbox"
                                  disabled={loadingRows || rowsLoadFailed || confirming}
                                  checked={selectedSuspectedRows.includes(row.lineNumber)}
                                  onChange={() => toggleSuspectedRow(row.lineNumber)}
                                />
                                <span>仍作为新客户导入</span>
                              </label>
                            ) : canSelectUpdate ? (
                              <label className="inline-check">
                                <input
                                  type="checkbox"
                                  disabled={loadingRows || rowsLoadFailed || confirming}
                                  checked={selectedUpdateRows.includes(row.lineNumber)}
                                  onChange={() => toggleUpdateRow(row.lineNumber)}
                                />
                                <span>按上述差异更新</span>
                              </label>
                            ) : duplicateKind === 'MULTI_EXACT_MATCH' ? (
                              <span className="muted-cell">需人工解决多条精确冲突（不可直接导入）</span>
                            ) : duplicateKind === 'FILE_DUPLICATE' ? (
                              <span className="muted-cell">文件内重复（跳过或修改后重新上传）</span>
                            ) : duplicateKind === 'SINGLE_EXACT_MATCH' ? (
                              <span className="muted-cell">
                                {hasFieldDiffs ? '默认跳过（开启更新模式后可更新）' : '无字段变化（自动跳过）'}
                              </span>
                            ) : (
                              <span className="muted-cell">
                                {row.status === 'VALID' ? '将导入' : '默认跳过'}
                              </span>
                            )}
                          </td>
                        </tr>
                      )
                    })}
                  </tbody>
                </table>
              </div>
            )}

            {rowTotalPages > 1 ? (
              <footer className="table-pagination" style={{ marginTop: 8 }}>
                <span>第 {rowPage + 1} / {rowTotalPages} 页（共 {rowTotalElements} 行）</span>
                <div>
                  <button
                    type="button"
                    disabled={loadingRows || rowPage === 0}
                    onClick={() => void fetchServerRows(preview.jobId, statusFilter, Math.max(0, rowPage - 1))}
                  >
                    上一页
                  </button>
                  <button
                    type="button"
                    disabled={loadingRows || rowPage + 1 >= rowTotalPages}
                    onClick={() => void fetchServerRows(preview.jobId, statusFilter, rowPage + 1)}
                  >
                    下一页
                  </button>
                </div>
              </footer>
            ) : null}

            <footer className="modal-actions" style={{ justifyContent: 'space-between', marginTop: 14 }}>
              <div className="muted-cell">
                预计本次新增 <strong>{plannedCreateCount}</strong> 条
                {plannedUpdateCount > 0 ? <>，更新 <strong>{plannedUpdateCount}</strong> 条</> : null}
                ；其余重复行与错误行将跳过。
              </div>
              <div className="toolbar-controls">
                <button className="button button-secondary" type="button" disabled={confirming} onClick={handleResetToUpload}>
                  重新上传
                </button>
                <button
                  className="button button-primary"
                  type="button"
                  disabled={
                    confirming
                    || uploading
                    || loadingRows
                    || rowsLoadFailed
                    || !selectionBelongsToCurrentJob
                    || plannedActionCount === 0
                  }
                  onClick={() => void handleConfirm()}
                >
                  {confirming ? '正在导入…' : `确认正式导入 (${plannedActionCount})`}
                </button>
              </div>
            </footer>
          </div>
        ) : null}

        {step === 'result' && result ? (
          <div className="import-result-step">
            <div className="import-result-banner">
              <CheckCircle size={28} />
              <div>
                <strong>导入任务已完成</strong>
                <p>{result.message}</p>
              </div>
            </div>

            <div className="module-stat-grid import-summary-grid">
              <div><span>成功新增</span><strong>{result.importedCount}</strong></div>
              <div><span>成功更新</span><strong>{result.updatedCount}</strong></div>
              <div><span>已跳过</span><strong>{result.skippedCount}</strong></div>
              <div><span>失败</span><strong>{result.failedCount}</strong></div>
            </div>

            <footer className="modal-actions" style={{ justifyContent: 'space-between', marginTop: 16 }}>
              <div className="toolbar-controls">
                {(result.errorRows > 0 || result.skippedCount > 0 || result.failedCount > 0) ? (
                  <>
                    <button className="button button-secondary" type="button" disabled={downloading} onClick={() => void handleDownloadErrors('xlsx')}>
                      <DownloadSimple size={15} />下载错误与跳过明细 (.xlsx)
                    </button>
                    <button className="button button-secondary" type="button" disabled={downloading} onClick={() => void handleDownloadErrors('csv')}>
                      下载明细 (.csv)
                    </button>
                  </>
                ) : null}
              </div>
              <button className="button button-primary" type="button" onClick={onClose}>
                完成并返回客户列表
              </button>
            </footer>
          </div>
        ) : null}
      </div>
    </div>
  )
}
