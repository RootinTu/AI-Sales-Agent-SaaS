import { Plus, Trash, PencilSimple, Star } from '@phosphor-icons/react'
import { useDeferredValue, useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  deleteProductUnit,
  getCatalogSettings,
  getPriceBook,
  getPriceBooks,
  getProducts,
  savePriceBook,
  saveProduct,
  saveProductCodeRule,
  saveProductUnit,
  type PriceBookDetail,
  type PriceBookInput,
  type Product,
  type ProductCodeDateFormat,
  type ProductCodeRule,
  type ProductCodeRuleInput,
  type ProductInput,
  type ProductUnit,
  type ProductUnitInput,
} from '../api/commercial-api'
import { SelectField, type SelectOption } from '../components/forms/SelectField'
import { Dialog, ErrorNotice, LoadState, PageHeading, Pager, Search } from '../components/commercial/CommercialUI'
import { money, today, useCommercialRole } from '../components/commercial/commercial-utils'

const DATE_FORMAT_OPTIONS: SelectOption[] = [
  { value: 'NONE', label: '不含日期' },
  { value: 'YYYY', label: '年份 (YYYY)' },
  { value: 'YYYYMM', label: '年月 (YYYYMM)' },
  { value: 'YYYYMMDD', label: '年月日 (YYYYMMDD)' },
]

const SEPARATOR_OPTIONS: SelectOption[] = [
  { value: '-', label: '连字符 (-)' },
  { value: '_', label: '下划线 (_)' },
  { value: '.', label: '点号 (.)' },
  { value: '', label: '无分隔符' },
]

const SEQUENCE_LENGTH_OPTIONS: SelectOption[] = [2, 3, 4, 5, 6, 7, 8].map((len) => ({
  value: String(len),
  label: `${len} 位 (${String(1).padStart(len, '0')})`,
}))

function buildCodePreview(rule: Pick<ProductCodeRuleInput, 'prefix' | 'dateFormat' | 'separator' | 'sequenceLength' | 'nextSequence'>) {
  const parts: string[] = []
  const prefix = rule.prefix.trim().toUpperCase()
  if (prefix) parts.push(prefix)
  const [y, m, d] = today().split('-')
  if (rule.dateFormat === 'YYYY') parts.push(y)
  else if (rule.dateFormat === 'YYYYMM') parts.push(`${y}${m}`)
  else if (rule.dateFormat === 'YYYYMMDD') parts.push(`${y}${m}${d}`)
  const seq = Math.max(1, Number(rule.nextSequence) || 1)
  const len = Math.min(8, Math.max(2, Number(rule.sequenceLength) || 4))
  parts.push(String(seq).padStart(len, '0'))
  return parts.join(rule.separator)
}

function defaultUnitName(units: ProductUnit[] | undefined) {
  const activeUnits = (units ?? []).filter((u) => u.active)
  return activeUnits.find((u) => u.isDefault)?.name ?? activeUnits[0]?.name ?? '项'
}

export function ProductCatalogPage() {
  const { manager } = useCommercialRole(), client = useQueryClient()
  const [tab, setTab] = useState<'products' | 'books' | 'rules'>('products')
  const [search, setSearch] = useState(''), [active, setActive] = useState(''), [page, setPage] = useState(0)
  const [product, setProduct] = useState<Product | 'new' | null>(null)
  const [book, setBook] = useState<PriceBookDetail | 'new' | null>(null)
  const [unitEditing, setUnitEditing] = useState<ProductUnit | 'new' | null>(null)
  const [opening, setOpening] = useState(false), [error, setError] = useState<unknown>(null)
  const query = useDeferredValue(search.trim())

  const products = useQuery({ queryKey: ['commercial', 'products', query, page, active], queryFn: () => getProducts(query, page, active === '' ? undefined : active === 'true') })
  const books = useQuery({ queryKey: ['commercial', 'books'], queryFn: getPriceBooks })
  const settings = useQuery({ queryKey: ['commercial', 'catalog-settings'], queryFn: getCatalogSettings })

  const invalidate = () => client.invalidateQueries({ queryKey: ['commercial'] })
  const save = useMutation({
    mutationFn: (input: ProductInput) => saveProduct(input, product && product !== 'new' ? product.id : undefined),
    onSuccess: async () => { setProduct(null); await invalidate() },
  })
  const saveBook = useMutation({
    mutationFn: (input: PriceBookInput) => savePriceBook(input, book && book !== 'new' ? book.book.id : undefined),
    onSuccess: async () => { setBook(null); await invalidate() },
  })
  const saveUnit = useMutation({
    mutationFn: (input: ProductUnitInput) => saveProductUnit(input, unitEditing && unitEditing !== 'new' ? unitEditing.id : undefined),
    onSuccess: async () => { setUnitEditing(null); await invalidate() },
  })
  const removeUnit = useMutation({
    mutationFn: (id: string) => deleteProductUnit(id),
    onSuccess: async () => { setError(null); await invalidate() },
    onError: (e) => setError(e),
  })
  const setDefaultUnit = useMutation({
    mutationFn: (unit: ProductUnit) => saveProductUnit({ code: unit.code, name: unit.name, symbol: unit.symbol, sortOrder: unit.sortOrder, isDefault: true, active: true }, unit.id),
    onSuccess: async () => { setError(null); await invalidate() },
    onError: (e) => setError(e),
  })

  async function openBook(id: string) {
    setOpening(true); setError(null)
    try { setBook(await getPriceBook(id)); saveBook.reset() } catch (e) { setError(e) } finally { setOpening(false) }
  }

  function handlePrimaryAction() {
    if (tab === 'products') { save.reset(); setProduct('new') }
    else if (tab === 'books') { saveBook.reset(); setBook('new') }
    else { saveUnit.reset(); setUnitEditing('new') }
  }

  const primaryLabel = tab === 'products' ? '新建产品' : tab === 'books' ? '新建价格表' : '新增计量单位'

  return (
    <section className="module-page commercial-page" data-guide="commercial-catalog">
      <PageHeading title="产品与价格">
        <button type="button" className="button button-primary" disabled={!manager} onClick={handlePrimaryAction}>
          <Plus size={16} />{primaryLabel}
        </button>
      </PageHeading>

      <div className="commercial-tabs" role="tablist" aria-label="产品与价格视图">
        <button role="tab" aria-selected={tab === 'products'} onClick={() => setTab('products')}>产品目录</button>
        <button role="tab" aria-selected={tab === 'books'} onClick={() => setTab('books')}>价格表</button>
        <button role="tab" aria-selected={tab === 'rules'} onClick={() => setTab('rules')}>编码规则与单位</button>
      </div>

      <ErrorNotice error={error} />

      {tab === 'products' ? (
        <>
          <div className="commercial-toolbar" data-guide="commercial-catalog-toolbar">
            <Search placeholder="搜索产品名称或编码" value={search} onChange={(v) => { setSearch(v); setPage(0) }} />
            <SelectField
              portal
              ariaLabel="产品状态"
              value={active}
              onChange={(v) => { setActive(v); setPage(0) }}
              options={[{ value: '', label: '全部产品' }, { value: 'true', label: '已启用' }, { value: 'false', label: '已停用' }]}
            />
          </div>
          <div className="commercial-table-wrap">
            <table className="commercial-table">
              <thead>
                <tr>
                  <th>产品 / 服务</th>
                  <th>单位</th>
                  <th className="numeric">标准单价（未税）</th>
                  <th>税率</th>
                  <th>状态</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                {products.data?.content.map((p) => (
                  <tr key={p.id}>
                    <td><strong>{p.name}</strong><small>{p.sku}{p.description ? ` · ${p.description}` : ''}</small></td>
                    <td>{p.unit}</td>
                    <td className="numeric">{money(p.listPrice)}</td>
                    <td>{Number(p.taxRate)}%</td>
                    <td><span className={`commercial-status ${p.active ? 'status-signed' : ''}`}>{p.active ? '已启用' : '已停用'}</span></td>
                    <td>
                      <button className="commercial-icon" title="编辑产品" aria-label={`编辑 ${p.name}`} disabled={!manager} onClick={() => { save.reset(); setProduct(p) }}>
                        <PencilSimple size={16} />
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <LoadState pending={products.isPending} error={products.error} empty={products.data?.content.length === 0} retry={() => void products.refetch()} />
          <Pager data={products.data} onChange={setPage} />
        </>
      ) : tab === 'books' ? (
        <>
          <div className="commercial-toolbar"><span className="commercial-muted">{books.data?.length ?? 0} 张价格表 · 人民币</span></div>
          <div className="commercial-table-wrap">
            <table className="commercial-table">
              <thead>
                <tr><th>价格表名称</th><th>生效日期</th><th>结束日期</th><th>状态</th><th>操作</th></tr>
              </thead>
              <tbody>
                {books.data?.map((b) => (
                  <tr key={b.id}>
                    <td><button className="commercial-link" disabled={opening} onClick={() => void openBook(b.id)}>{b.name}</button></td>
                    <td>{b.validFrom}</td>
                    <td>{b.validUntil}</td>
                    <td><span className={`commercial-status ${b.active ? 'status-signed' : ''}`}>{b.active ? '已启用' : '已停用'}</span></td>
                    <td><button className="commercial-link" disabled={opening} onClick={() => void openBook(b.id)}>{manager ? '查看 / 编辑' : '查看价格'}</button></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <LoadState pending={books.isPending} error={books.error} empty={books.data?.length === 0} retry={() => void books.refetch()} />
        </>
      ) : (
        <CatalogRulesPanel
          editable={manager}
          settings={settings.data}
          pending={settings.isPending}
          error={settings.error}
          onRetry={() => void settings.refetch()}
          onSavedRule={() => void invalidate()}
          onCreateUnit={() => { saveUnit.reset(); setUnitEditing('new') }}
          onEditUnit={(u) => { saveUnit.reset(); setUnitEditing(u) }}
          onSetDefaultUnit={(u) => setDefaultUnit.mutate(u)}
          onDeleteUnit={(u) => {
            if (window.confirm(`确定删除计量单位「${u.name}」吗？若已有产品引用，请改为停用。`)) {
              removeUnit.mutate(u.id)
            }
          }}
          unitActionBusy={removeUnit.isPending || setDefaultUnit.isPending}
        />
      )}

      {product && (
        <ProductEditor
          key={product === 'new' ? 'new' : product.id}
          product={product === 'new' ? null : product}
          codeRule={settings.data?.codeRule}
          units={settings.data?.units}
          canManageSettings={manager}
          busy={save.isPending}
          error={save.error}
          onClose={() => setProduct(null)}
          onOpenRules={() => { setProduct(null); setTab('rules') }}
          onSave={(input) => save.mutate(input)}
        />
      )}

      {book && (
        <BookEditor
          key={book === 'new' ? 'new' : book.book.id}
          detail={book === 'new' ? null : book}
          editable={manager}
          busy={saveBook.isPending}
          error={saveBook.error}
          onClose={() => setBook(null)}
          onSave={(input) => saveBook.mutate(input)}
        />
      )}

      {unitEditing && (
        <UnitEditor
          key={unitEditing === 'new' ? 'new-unit' : unitEditing.id}
          unit={unitEditing === 'new' ? null : unitEditing}
          busy={saveUnit.isPending}
          error={saveUnit.error}
          onClose={() => setUnitEditing(null)}
          onSave={(input) => saveUnit.mutate(input)}
        />
      )}
    </section>
  )
}

function CatalogRulesPanel({
  editable,
  settings,
  pending,
  error,
  onRetry,
  onSavedRule,
  onCreateUnit,
  onEditUnit,
  onSetDefaultUnit,
  onDeleteUnit,
  unitActionBusy,
}: {
  editable: boolean
  settings: { codeRule: ProductCodeRule; units: ProductUnit[] } | undefined
  pending: boolean
  error: unknown
  onRetry: () => void
  onSavedRule: () => void
  onCreateUnit: () => void
  onEditUnit: (unit: ProductUnit) => void
  onSetDefaultUnit: (unit: ProductUnit) => void
  onDeleteUnit: (unit: ProductUnit) => void
  unitActionBusy: boolean
}) {
  if (pending || error || !settings) {
    return <LoadState pending={pending} error={error} empty={!pending && !error} retry={onRetry} />
  }
  const activeCount = settings.units.filter((u) => u.active).length
  return (
    <div className="commercial-settings-stack">
      <CodeRuleCard
        key={`${settings.codeRule.updatedAt ?? 'default'}-${settings.codeRule.nextSequence}`}
        rule={settings.codeRule}
        editable={editable}
        onSaved={onSavedRule}
      />

      <section className="commercial-panel">
        <div className="commercial-panel-header">
          <div>
            <h2>计量单位管理</h2>
            <p>统一规范产品与报价单的计价单位（共 {settings.units.length} 个 · 已启用 {activeCount} 个）。已被产品使用的单位可停用保留历史记录。</p>
          </div>
          {editable && (
            <button type="button" className="button button-secondary" onClick={onCreateUnit}>
              <Plus size={15} />新增计量单位
            </button>
          )}
        </div>
        <div className="commercial-table-wrap">
          <table className="commercial-table">
            <thead>
              <tr>
                <th>单位名称</th>
                <th>单位编码</th>
                <th>符号 / 简称</th>
                <th>排序</th>
                <th>状态</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              {settings.units.map((u) => (
                <tr key={u.id}>
                  <td>
                    <strong>
                      {u.name}
                      {u.isDefault && <span className="commercial-tag-default">默认</span>}
                    </strong>
                  </td>
                  <td><code>{u.code}</code></td>
                  <td>{u.symbol || '—'}</td>
                  <td>{u.sortOrder}</td>
                  <td><span className={`commercial-status ${u.active ? 'status-signed' : ''}`}>{u.active ? '已启用' : '已停用'}</span></td>
                  <td>
                    <div className="commercial-row-actions">
                      <button
                        type="button"
                        className="commercial-icon"
                        title="编辑计量单位"
                        aria-label={`编辑单位 ${u.name}`}
                        disabled={!editable || unitActionBusy}
                        onClick={() => onEditUnit(u)}
                      >
                        <PencilSimple size={15} />
                      </button>
                      {!u.isDefault && u.active && (
                        <button
                          type="button"
                          className="commercial-icon"
                          title="设为默认单位"
                          aria-label={`设 ${u.name} 为默认单位`}
                          disabled={!editable || unitActionBusy}
                          onClick={() => onSetDefaultUnit(u)}
                        >
                          <Star size={15} />
                        </button>
                      )}
                      <button
                        type="button"
                        className="commercial-icon"
                        title="删除计量单位"
                        aria-label={`删除单位 ${u.name}`}
                        disabled={!editable || unitActionBusy}
                        onClick={() => onDeleteUnit(u)}
                      >
                        <Trash size={15} />
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  )
}

function CodeRuleCard({ rule, editable, onSaved }: { rule: ProductCodeRule; editable: boolean; onSaved: () => void }) {
  const [form, setForm] = useState<ProductCodeRuleInput>(() => ({
    enabled: rule.enabled,
    prefix: rule.prefix,
    dateFormat: rule.dateFormat,
    separator: rule.separator,
    sequenceLength: rule.sequenceLength,
    nextSequence: rule.nextSequence,
    allowManualOverride: rule.allowManualOverride,
  }))
  const [savedNotice, setSavedNotice] = useState('')
  const mutation = useMutation({
    mutationFn: (input: ProductCodeRuleInput) => saveProductCodeRule(input),
    onSuccess: (updated) => {
      setSavedNotice(`编码规则已保存，下一生成预览：${updated.preview}`)
      onSaved()
    },
  })

  const preview = buildCodePreview(form)

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    setSavedNotice('')
    mutation.mutate({
      ...form,
      prefix: form.prefix.trim().toUpperCase(),
      nextSequence: Math.max(1, Number(form.nextSequence) || 1),
    })
  }

  return (
    <section className="commercial-panel">
      <div className="commercial-panel-header">
        <div>
          <h2>产品编码规则</h2>
          <p>配置团队统一的 SKU 自动编码格式。开启后新建产品可按顺序自动编号并自动跳过冲突编码。</p>
        </div>
        <div className="commercial-code-preview">
          <span>下一编码预览</span>
          <code>{preview}</code>
        </div>
      </div>

      <form className="commercial-form" onSubmit={handleSubmit}>
        <div className="commercial-rule-switches">
          <label className="commercial-check">
            <input
              type="checkbox"
              disabled={!editable || mutation.isPending}
              checked={form.enabled}
              onChange={(e) => setForm((prev) => ({ ...prev, enabled: e.target.checked }))}
            />
            启用新建产品自动编码
          </label>
          <label className="commercial-check">
            <input
              type="checkbox"
              disabled={!editable || !form.enabled || mutation.isPending}
              checked={form.allowManualOverride}
              onChange={(e) => setForm((prev) => ({ ...prev, allowManualOverride: e.target.checked }))}
            />
            允许新建时手动修改 / 覆盖编码
          </label>
        </div>

        <div className="commercial-rule-grid">
          <label className="commercial-field">
            编码前缀
            <input
              required
              maxLength={16}
              pattern="[A-Za-z0-9_-]+"
              title="仅支持字母、数字、下划线或连字符"
              disabled={!editable || mutation.isPending}
              value={form.prefix}
              onChange={(e) => setForm((prev) => ({ ...prev, prefix: e.target.value.toUpperCase() }))}
            />
          </label>
          <div className="commercial-field">
            <span>日期段格式</span>
            <SelectField
              portal
              ariaLabel="日期段格式"
              disabled={!editable || mutation.isPending}
              value={form.dateFormat}
              options={DATE_FORMAT_OPTIONS}
              onChange={(v) => setForm((prev) => ({ ...prev, dateFormat: v as ProductCodeDateFormat }))}
            />
          </div>
          <div className="commercial-field">
            <span>分隔符</span>
            <SelectField
              portal
              ariaLabel="编码分隔符"
              disabled={!editable || mutation.isPending}
              value={form.separator}
              options={SEPARATOR_OPTIONS}
              onChange={(v) => setForm((prev) => ({ ...prev, separator: v as ProductCodeRuleInput['separator'] }))}
            />
          </div>
          <div className="commercial-field">
            <span>流水号位数</span>
            <SelectField
              portal
              ariaLabel="流水号位数"
              disabled={!editable || mutation.isPending}
              value={String(form.sequenceLength)}
              options={SEQUENCE_LENGTH_OPTIONS}
              onChange={(v) => setForm((prev) => ({ ...prev, sequenceLength: Number(v) }))}
            />
          </div>
          <label className="commercial-field">
            下一流水号
            <input
              required
              type="number"
              min={1}
              max={99999999}
              disabled={!editable || mutation.isPending}
              value={form.nextSequence}
              onChange={(e) => setForm((prev) => ({ ...prev, nextSequence: Math.max(1, Number(e.target.value) || 1) }))}
            />
          </label>
        </div>

        <ErrorNotice error={mutation.error} />
        {savedNotice && <div className="commercial-notice">{savedNotice}</div>}

        <div className="commercial-rule-footer">
          <span className="commercial-muted">仅团队经理及管理员可修改产品编码规则。</span>
          <button type="submit" className="button button-primary" disabled={!editable || mutation.isPending}>
            {mutation.isPending ? '保存中…' : '保存编码规则'}
          </button>
        </div>
      </form>
    </section>
  )
}

function UnitEditor({
  unit,
  busy,
  error,
  onClose,
  onSave,
}: {
  unit: ProductUnit | null
  busy: boolean
  error: unknown
  onClose: () => void
  onSave: (input: ProductUnitInput) => void
}) {
  const [form, setForm] = useState<ProductUnitInput>(() =>
    unit
      ? { code: unit.code, name: unit.name, symbol: unit.symbol, sortOrder: unit.sortOrder, isDefault: unit.isDefault, active: unit.active }
      : { code: '', name: '', symbol: '', sortOrder: 100, isDefault: false, active: true },
  )

  return (
    <Dialog
      title={unit ? '编辑计量单位' : '新增计量单位'}
      onClose={onClose}
      busy={busy}
      footer={
        <>
          <button className="button button-secondary" type="button" disabled={busy} onClick={onClose}>取消</button>
          <button className="button button-primary" type="submit" form="commercial-unit-form" disabled={busy}>
            {busy ? '保存中…' : '保存单位'}
          </button>
        </>
      }
    >
      <form
        id="commercial-unit-form"
        className="commercial-form"
        onSubmit={(e) => {
          e.preventDefault()
          onSave({ ...form, code: form.code.trim().toUpperCase(), name: form.name.trim(), symbol: form.symbol.trim() })
        }}
      >
        <div className="commercial-fields">
          <label className="commercial-field">
            单位名称
            <input required maxLength={30} placeholder="例如：台 / 套 / 千克 / 人天" value={form.name} onChange={(e) => setForm((p) => ({ ...p, name: e.target.value }))} />
          </label>
          <label className="commercial-field">
            单位编码
            <input required maxLength={30} pattern="[A-Za-z0-9_-]+" title="字母、数字、下划线或连字符" placeholder="例如：UNIT / SET / KG" value={form.code} onChange={(e) => setForm((p) => ({ ...p, code: e.target.value.toUpperCase() }))} />
          </label>
          <label className="commercial-field">
            符号 / 简称（可选）
            <input maxLength={16} placeholder="例如：pcs / kg / m" value={form.symbol} onChange={(e) => setForm((p) => ({ ...p, symbol: e.target.value }))} />
          </label>
          <label className="commercial-field">
            排序权重
            <input required type="number" min={0} max={9999} value={form.sortOrder} onChange={(e) => setForm((p) => ({ ...p, sortOrder: Number(e.target.value) || 0 }))} />
          </label>
          <label className="commercial-check">
            <input type="checkbox" checked={form.active} onChange={(e) => setForm((p) => ({ ...p, active: e.target.checked, isDefault: e.target.checked ? p.isDefault : false }))} />
            启用该计量单位
          </label>
          <label className="commercial-check">
            <input type="checkbox" disabled={!form.active} checked={form.isDefault} onChange={(e) => setForm((p) => ({ ...p, isDefault: e.target.checked }))} />
            设为新建产品默认单位
          </label>
        </div>
        <ErrorNotice error={error} />
      </form>
    </Dialog>
  )
}

function ProductEditor({
  product,
  codeRule,
  units,
  canManageSettings,
  busy,
  error,
  onClose,
  onOpenRules,
  onSave,
}: {
  product: Product | null
  codeRule: ProductCodeRule | undefined
  units: ProductUnit[] | undefined
  canManageSettings: boolean
  busy: boolean
  error: unknown
  onClose: () => void
  onOpenRules: () => void
  onSave: (input: ProductInput) => void
}) {
  const isNew = !product
  const autoCodeEnabled = Boolean(isNew && codeRule?.enabled)
  const lockedAutoCode = Boolean(autoCodeEnabled && !codeRule?.allowManualOverride)

  const [form, setForm] = useState<ProductInput>(() =>
    product
      ? { sku: product.sku, name: product.name, unit: product.unit, listPrice: product.listPrice, taxRate: product.taxRate, active: product.active, description: product.description, version: product.version }
      : { sku: '', name: '', unit: defaultUnitName(units), listPrice: '', taxRate: 6, active: true, description: '' },
  )
  const change = (key: keyof ProductInput, value: string | boolean) => setForm((p) => ({ ...p, [key]: value }))

  const activeUnitOptions: SelectOption[] = (units ?? [])
    .filter((u) => u.active)
    .map((u) => ({ value: u.name, label: u.symbol ? `${u.name}（${u.symbol}）` : u.name }))
  const unitOptions: SelectOption[] = activeUnitOptions.length > 0 ? [...activeUnitOptions] : [{ value: '项', label: '项' }]
  if (form.unit && !unitOptions.some((o) => o.value === form.unit)) {
    unitOptions.push({ value: form.unit, label: `${form.unit}（历史单位）` })
  }

  return (
    <Dialog
      title={product ? '编辑产品' : '新建产品'}
      onClose={onClose}
      busy={busy}
      footer={
        <>
          <button className="button button-secondary" disabled={busy} onClick={onClose}>取消</button>
          <button className="button button-primary" type="submit" form="commercial-product-form" disabled={busy}>{busy ? '保存中…' : '保存产品'}</button>
        </>
      }
    >
      <form
        id="commercial-product-form"
        className="commercial-form"
        onSubmit={(e) => {
          e.preventDefault()
          onSave({ ...form, sku: lockedAutoCode ? '' : form.sku.trim() })
        }}
      >
        <div className="commercial-fields">
          <div className="commercial-field">
            <label htmlFor="commercial-product-sku">产品编码</label>
            {lockedAutoCode ? (
              <input id="commercial-product-sku" disabled value={`自动生成：${codeRule?.preview ?? ''}`} />
            ) : (
              <div className="commercial-sku-row">
                <input
                  id="commercial-product-sku"
                  required={!autoCodeEnabled}
                  maxLength={40}
                  pattern="[A-Za-z0-9._-]+"
                  title="字母、数字、点、下划线或连字符"
                  placeholder={autoCodeEnabled ? `留空自动生成（如 ${codeRule?.preview ?? ''}）` : '例如：PRD-0001'}
                  value={form.sku}
                  onChange={(e) => change('sku', e.target.value)}
                />
                {autoCodeEnabled && codeRule?.preview && (
                  <button
                    type="button"
                    className="button button-secondary"
                    onClick={() => change('sku', codeRule.preview)}
                  >
                    预填
                  </button>
                )}
              </div>
            )}
            <div className="commercial-field-hint">
              <small>
                {lockedAutoCode
                  ? '已启用强制自动编码，保存时由系统顺序生成。'
                  : autoCodeEnabled
                    ? '留空保存将按规则自动生成，也可手动录入。'
                    : '手工录入或启用自动编码规则。'}
              </small>
              {canManageSettings && isNew && (
                <button type="button" className="commercial-link" onClick={onOpenRules}>配置规则</button>
              )}
            </div>
          </div>

          <label className="commercial-field">
            产品名称
            <input required maxLength={200} value={form.name} onChange={(e) => change('name', e.target.value)} />
          </label>

          <div className="commercial-field">
            <span>计价单位</span>
            <SelectField
              portal
              ariaLabel="计价单位"
              value={form.unit}
              options={unitOptions}
              onChange={(v) => change('unit', v)}
            />
            {canManageSettings && (
              <div className="commercial-field-hint">
                <small>来自团队计量单位库</small>
                <button type="button" className="commercial-link" onClick={onOpenRules}>管理单位</button>
              </div>
            )}
          </div>

          <label className="commercial-field">
            标准单价（元，未税）
            <input required type="number" min="0.01" max="999999999.99" step="0.01" value={form.listPrice} onChange={(e) => change('listPrice', e.target.value)} />
          </label>

          <label className="commercial-field">
            税率（%）
            <input required type="number" min="0" max="100" step="0.01" value={form.taxRate} onChange={(e) => change('taxRate', e.target.value)} />
          </label>

          <label className="commercial-check">
            <input type="checkbox" checked={form.active} onChange={(e) => change('active', e.target.checked)} />
            启用产品
          </label>
        </div>

        <label className="commercial-field">
          产品说明
          <textarea maxLength={2000} value={form.description} onChange={(e) => change('description', e.target.value)} />
        </label>
        <ErrorNotice error={error} />
      </form>
    </Dialog>
  )
}

function BookEditor({ detail, editable, busy, error, onClose, onSave }: { detail: PriceBookDetail | null; editable: boolean; busy: boolean; error: unknown; onClose: () => void; onSave: (input: PriceBookInput) => void }) {
  const [form, setForm] = useState<PriceBookInput>(() => detail ? { name: detail.book.name, validFrom: detail.book.validFrom, validUntil: detail.book.validUntil, active: detail.book.active, version: detail.book.version, entries: detail.entries.map((e) => ({ productId: e.productId, unitPrice: e.unitPrice })) } : { name: '', validFrom: today(), validUntil: today(), active: true, entries: [] })
  const [search, setSearch] = useState(''), query = useDeferredValue(search)
  const [pickedProducts, setPickedProducts] = useState<SelectOption[]>([])
  const products = useQuery({ queryKey: ['commercial', 'product-options', query], queryFn: () => getProducts(query, 0, true, 100) })
  const options = [...new Map([...pickedProducts.map((p) => [p.value, p] as const), ...(detail?.entries ?? []).map((e) => [e.productId, { value: e.productId, label: `${e.sku} · ${e.productName}` }] as const), ...(products.data?.content ?? []).map((p) => [p.id, { value: p.id, label: `${p.sku} · ${p.name}` }] as const)]).values()]
  function pickProduct(index: number, id: string) {
    const option = options.find((p) => p.value === id)
    if (option) setPickedProducts((previous) => [...previous.filter((p) => p.value !== id), option])
    setForm({ ...form, entries: form.entries.map((entry, i) => (i === index ? { productId: id, unitPrice: products.data?.content.find((p) => p.id === id)?.listPrice ?? '' } : entry)) })
  }
  const submit = (e: FormEvent) => { e.preventDefault(); onSave(form) }
  return (
    <Dialog title={detail ? detail.book.name : '新建价格表'} onClose={onClose} busy={busy} wide footer={<><button className="button button-secondary" disabled={busy} onClick={onClose}>{editable ? '取消' : '关闭'}</button>{editable && <button className="button button-primary" form="commercial-book-form" type="submit" disabled={busy || !form.entries.length || form.entries.some((e) => !e.productId)}>{busy ? '保存中…' : '保存价格表'}</button>}</>}>
      <form id="commercial-book-form" className="commercial-form" onSubmit={submit}>
        <div className="commercial-fields">
          <label className="commercial-field">价格表名称<input required maxLength={150} disabled={!editable} value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} /></label>
          <label className="commercial-check"><input type="checkbox" disabled={!editable} checked={form.active} onChange={(e) => setForm({ ...form, active: e.target.checked })} />启用价格表</label>
          <label className="commercial-field">生效日期<input required type="date" disabled={!editable} value={form.validFrom} onChange={(e) => setForm({ ...form, validFrom: e.target.value })} /></label>
          <label className="commercial-field">结束日期<input required type="date" min={form.validFrom} disabled={!editable} value={form.validUntil} onChange={(e) => setForm({ ...form, validUntil: e.target.value })} /></label>
        </div>
        {editable && <Search value={search} onChange={setSearch} placeholder="查找可添加的产品" />}
        <ErrorNotice error={products.error} />
        <div className="commercial-table-wrap">
          <table className="commercial-table commercial-editor-table">
            <thead><tr><th>产品</th><th>协议单价（元，未税）</th><th>操作</th></tr></thead>
            <tbody>
              {form.entries.map((entry, i) => (
                <tr key={i}>
                  <td><SelectField portal ariaLabel={`第 ${i + 1} 项产品`} disabled={!editable} value={entry.productId} options={options.map((o) => ({ ...o, disabled: form.entries.some((e, j) => j !== i && e.productId === o.value) }))} onChange={(value) => pickProduct(i, value)} /></td>
                  <td><input type="number" aria-label={`第 ${i + 1} 项单价`} required disabled={!editable} min="0.01" max="999999999.99" step="0.01" value={entry.unitPrice} onChange={(e) => setForm({ ...form, entries: form.entries.map((item, j) => (j === i ? { ...item, unitPrice: e.target.value } : item)) })} /></td>
                  <td><button className="commercial-icon" type="button" title="移除此项" aria-label={`移除第 ${i + 1} 项`} disabled={!editable} onClick={() => setForm({ ...form, entries: form.entries.filter((_, j) => j !== i) })}><Trash size={16} /></button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {editable && <button className="button button-secondary" type="button" onClick={() => setForm({ ...form, entries: [...form.entries, { productId: '', unitPrice: '' }] })}><Plus size={16} />添加产品</button>}
        <ErrorNotice error={error} />
      </form>
    </Dialog>
  )
}
