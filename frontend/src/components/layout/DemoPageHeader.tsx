import type { ReactNode } from 'react'

export type DataSource = 'LIVE' | 'DEMO' | 'MIXED'

interface DemoPageHeaderProps {
  title: string
  description: string
  actions?: ReactNode
  source?: DataSource
  sourceNote?: string
  /** @deprecated 请优先使用显式 source 属性（LIVE / DEMO / MIXED） */
  demo?: boolean
}

export function DemoPageHeader({
  title,
  description,
  actions,
  source,
  sourceNote,
  demo,
}: DemoPageHeaderProps) {
  const resolvedSource: DataSource = source ?? (demo ? 'DEMO' : 'LIVE')
  return (
    <header className="page-heading module-heading">
      <div>
        <div className="eyebrow-row">
          <p className="eyebrow">销售运营中心</p>
          {resolvedSource === 'DEMO' ? <span className="demo-badge">演示数据</span> : null}
          {resolvedSource === 'MIXED' ? (
            <span className="demo-badge is-mixed" title={sourceNote}>
              {sourceNote || '实时数据（含估算口径）'}
            </span>
          ) : null}
        </div>
        <h1>{title}</h1>
        <p>{description}</p>
      </div>
      {actions ? <div className="page-actions">{actions}</div> : null}
    </header>
  )
}
