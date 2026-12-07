import { Smiley } from '@phosphor-icons/react'
import { useEffect, useRef, useState } from 'react'

const EMOJI_GROUPS: Array<{ label: string; emojis: string[] }> = [
  {
    label: '常用互动',
    emojis: ['😊', '😄', '😂', '😉', '🤝', '👍', '👌', '🙏', '👏', '🎉', '❤️', '🔥', '✨', '💯', '🫡', '🥳'],
  },
  {
    label: '商务沟通',
    emojis: ['💼', '📄', '📊', '💰', '📦', '🚚', '🚢', '✈️', '🏭', '🌍', '⏰', '📅', '📞', '📧', '✅', '📌'],
  },
  {
    label: '情绪与提示',
    emojis: ['😅', '🤔', '😎', '🚀', '💡', '⚡', '🎯', '❗'],
  },
]

export function EmojiPickerButton({
  disabled,
  onSelect,
}: {
  disabled?: boolean
  onSelect: (emoji: string) => void
}) {
  const [open, setOpen] = useState(false)
  const wrapRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (!open) return
    function handleOutside(event: MouseEvent) {
      if (wrapRef.current && !wrapRef.current.contains(event.target as Node)) {
        setOpen(false)
      }
    }
    function handleKey(event: KeyboardEvent) {
      if (event.key === 'Escape') setOpen(false)
    }
    document.addEventListener('mousedown', handleOutside)
    document.addEventListener('keydown', handleKey)
    return () => {
      document.removeEventListener('mousedown', handleOutside)
      document.removeEventListener('keydown', handleKey)
    }
  }, [open])

  return (
    <div className="tg-emoji-wrap" ref={wrapRef}>
      <button
        type="button"
        className="tg-emoji-trigger"
        disabled={disabled}
        aria-label="插入 Emoji 表情"
        aria-expanded={open}
        title="插入 Emoji 表情"
        onClick={() => setOpen((prev) => !prev)}
      >
        <Smiley size={20} />
      </button>

      {open ? (
        <div className="tg-emoji-popover" role="dialog" aria-label="Emoji 表情面板">
          {EMOJI_GROUPS.map((group) => (
            <div key={group.label} className="tg-emoji-group">
              <span className="tg-emoji-group-title">{group.label}</span>
              <div className="tg-emoji-grid">
                {group.emojis.map((emoji) => (
                  <button
                    key={emoji}
                    type="button"
                    className="tg-emoji-item"
                    aria-label={`表情 ${emoji}`}
                    onClick={() => {
                      onSelect(emoji)
                      setOpen(false)
                    }}
                  >
                    {emoji}
                  </button>
                ))}
              </div>
            </div>
          ))}
        </div>
      ) : null}
    </div>
  )
}
