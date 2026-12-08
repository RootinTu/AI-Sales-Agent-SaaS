import { ArrowLeft, CheckCircle, Lock } from '@phosphor-icons/react'

export function CustomerServiceLockedView({
  title,
  reason,
  highlights,
  backLabel = '返回今日工作台',
  onBack,
  compact = false,
}: {
  title: string
  reason: string
  highlights: string[]
  backLabel?: string
  onBack: () => void
  compact?: boolean
}) {
  return (
    <section
      className={compact ? 'surface settings-section tg-locked-inline' : 'agent-locked-page'}
      aria-label={`${title}权限说明`}
    >
      <div className="agent-locked-card">
        <span className="agent-locked-icon"><Lock size={26} /></span>
        <h1>{title}</h1>
        <p>{reason}</p>
        {highlights.length > 0 ? (
          <ul className="tg-locked-highlights">
            {highlights.map((item) => (
              <li key={item}><CheckCircle size={15} weight="duotone" /><span>{item}</span></li>
            ))}
          </ul>
        ) : null}
        <button type="button" className="button button-primary" onClick={onBack}>
          <ArrowLeft size={16} />{backLabel}
        </button>
      </div>
    </section>
  )
}
