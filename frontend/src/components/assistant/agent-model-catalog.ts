export type AgentModelTier =
  | 'ADVANCED'
  | 'STANDARD'
  | 'FAST'
  | 'IMAGE'
  | 'VIDEO'
  | 'EMBEDDING'
  | 'AUDIO'
  | 'CUSTOM'

export interface AgentModelMeta {
  id: string
  tier: AgentModelTier
  tierLabel: string
  afpCoeff: number | null
  badgeLabel?: string
  chatCapable?: boolean
  recommended?: boolean
  retiring?: boolean
  summary: string
}

export const DEFAULT_AGENT_MODEL = 'doubao-seed-2.1-pro'

export const AGENT_PLAN_SMALL_DEFAULTS = {
  planName: 'Agent Plan Small',
  fiveHourAfp: 2000,
  weeklyAfp: 7000,
  monthlyAfp: 20000,
} as const

/**
 * 火山引擎方舟 Agent Plan 官方语言模型分层与 AFP 抵扣系数（不含音频输入）：
 * 公式：AFP = (输入 token × 系数 + 输出 token × 系数) / 10,000
 */
export const VOLCENGINE_AGENT_MODEL_CATALOG: AgentModelMeta[] = [
  // 极速档（0.25 AFP/万 token）
  {
    id: 'doubao-seed-2.0-mini',
    tier: 'FAST',
    tierLabel: '文本生成（极速）',
    afpCoeff: 0.25,
    chatCapable: true,
    summary: '极速低耗 · 适合高频轻量检索与摘要',
  },
  // 标准档（0.5 AFP/万 token）
  {
    id: 'doubao-seed-2.1-lite',
    tier: 'STANDARD',
    tierLabel: '文本生成（标准）',
    afpCoeff: 0.5,
    chatCapable: true,
    summary: '均衡标准 · 日常客户跟进与结构化整理',
  },
  {
    id: 'deepseek-v4-flash',
    tier: 'STANDARD',
    tierLabel: '文本生成（标准）',
    afpCoeff: 0.5,
    chatCapable: true,
    summary: '高性价比快速推理',
  },
  {
    id: 'glm-5.3-flash',
    tier: 'STANDARD',
    tierLabel: '文本生成（标准）',
    afpCoeff: 0.5,
    chatCapable: true,
    summary: '快速响应与中文长文本处理',
  },
  // 进阶档（2 ~ 8 AFP/万 token）
  {
    id: 'deepseek-v4.1-flash-economy',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 2,
    chatCapable: true,
    summary: '进阶经济档 · 多步工具调用性价比之选',
  },
  {
    id: 'doubao-seed-2.1-pro',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 2.5,
    chatCapable: true,
    recommended: true,
    summary: '默认推荐 · 复杂多步 ReAct 规划均衡首选',
  },
  {
    id: 'doubao-seed-evolving',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 2.5,
    chatCapable: true,
    summary: '进化版推理 · 适合复杂销售策略拆解',
  },
  {
    id: 'deepseek-v4.1-flash',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 2.5,
    chatCapable: true,
    summary: '快速深度推理与多工具协同',
  },
  {
    id: 'glm-5.3',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 4.5,
    chatCapable: true,
    summary: '强中文写作与商机方案起草',
  },
  {
    id: 'glm-5.4',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 4.5,
    chatCapable: true,
    summary: 'GLM 最新进阶模型',
  },
  {
    id: 'deepseek-v4-pro',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 5.5,
    chatCapable: true,
    summary: '强深度逻辑分析与复杂决策',
  },
  {
    id: 'kimi-k3.1-pro',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 7,
    chatCapable: true,
    summary: '超长上下文文档深度研读',
  },
  {
    id: 'kimi-k2.8-preview',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 8,
    chatCapable: true,
    summary: '高阶预览推理模型（高燃料消耗）',
  },
]

const EXTRA_KNOWN_MODELS: AgentModelMeta[] = [
  {
    id: 'doubao-seed-2.0-pro',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 2.5,
    chatCapable: true,
    summary: '豆包 Seed 2.0 进阶推理模型',
  },
  {
    id: 'doubao-seed-2.0-lite',
    tier: 'STANDARD',
    tierLabel: '文本生成（标准）',
    afpCoeff: 0.5,
    chatCapable: true,
    summary: '豆包 Seed 2.0 标准均衡模型',
  },
  {
    id: 'doubao-seed-2.0-code',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: null,
    badgeLabel: '代码',
    chatCapable: true,
    summary: '豆包代码与工具编排进阶模型',
  },
  {
    id: 'doubao-seed-code',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: null,
    badgeLabel: '代码',
    chatCapable: true,
    summary: '豆包代码与工具编排进阶模型',
  },
  {
    id: 'ark-code-latest',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: null,
    badgeLabel: '代码',
    chatCapable: true,
    summary: '方舟最新代码与 Agent 编排路由',
  },
  {
    id: 'ark-auto',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: null,
    badgeLabel: '智能路由',
    chatCapable: true,
    summary: '方舟智能路由 · 按任务复杂度自动匹配模型',
  },
  {
    id: 'glm-latest',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 4.5,
    chatCapable: true,
    summary: 'GLM 最新进阶别名',
  },
  {
    id: 'kimi-k3',
    tier: 'ADVANCED',
    tierLabel: '文本生成（进阶）',
    afpCoeff: 7,
    chatCapable: true,
    retiring: true,
    summary: '即将下线，建议改用 kimi-k3.1-pro',
  },
  {
    id: 'doubao-embedding-vision',
    tier: 'EMBEDDING',
    tierLabel: '向量与检索（Embedding）',
    afpCoeff: 0.5,
    badgeLabel: '0.5x',
    chatCapable: false,
    summary: '多模态向量模型 · 用于知识库与记忆召回，不用于文本对话',
  },
  {
    id: 'doubao-seedream-5.0-lite',
    tier: 'IMAGE',
    tierLabel: '图像生成与编辑',
    afpCoeff: null,
    badgeLabel: '生图',
    chatCapable: false,
    summary: '豆包 Seedream 图像生成模型 · 套餐权益内可用，不用于文本对话',
  },
  {
    id: 'doubao-seedream-5.0-pro',
    tier: 'IMAGE',
    tierLabel: '图像生成与编辑',
    afpCoeff: null,
    badgeLabel: '生图',
    chatCapable: false,
    summary: '豆包 Seedream 旗舰生图模型 · 套餐权益内可用，不用于文本对话',
  },
  {
    id: 'doubao-seedance-1.5-pro',
    tier: 'VIDEO',
    tierLabel: '视频生成',
    afpCoeff: null,
    badgeLabel: '生视频',
    chatCapable: false,
    summary: '豆包 Seedance 视频生成模型 · 套餐权益内可用，不用于文本对话',
  },
  {
    id: 'doubao-seedance-2.0',
    tier: 'VIDEO',
    tierLabel: '视频生成',
    afpCoeff: null,
    badgeLabel: '生视频',
    chatCapable: false,
    summary: '豆包 Seedance 2.0 视频生成模型 · 套餐权益内可用，不用于文本对话',
  },
  {
    id: 'doubao-seedance-2.0-fast',
    tier: 'VIDEO',
    tierLabel: '视频生成',
    afpCoeff: null,
    badgeLabel: '生视频',
    chatCapable: false,
    summary: '豆包 Seedance 2.0 极速视频生成模型 · 套餐权益内可用，不用于文本对话',
  },
]

const CATALOG_MAP = new Map<string, AgentModelMeta>(
  [...VOLCENGINE_AGENT_MODEL_CATALOG, ...EXTRA_KNOWN_MODELS].map((item) => [item.id.toLowerCase(), item]),
)

export const VOLCENGINE_AGENT_PRESET_MODELS: string[] = VOLCENGINE_AGENT_MODEL_CATALOG.map((item) => item.id)

function normalizeModelLookupKeys(rawId: string): string[] {
  const lower = rawId.trim().toLowerCase()
  const candidates = new Set<string>([lower])
  // 去掉常见日期版本后缀，如 -260628 / -20260628 / -250415
  const withoutDate = lower.replace(/-(?:20\d{6}|\d{6})$/, '')
  candidates.add(withoutDate)
  // 将版本号中的连字符归一化为点号，例如 doubao-seed-2-1-pro -> doubao-seed-2.1-pro
  const dotted = withoutDate.replace(/(\d)-(\d)/g, '$1.$2')
  candidates.add(dotted)
  // 也尝试去掉末尾 -latest / -preview 后匹配基础目录
  const withoutTag = dotted.replace(/-(?:latest|preview)$/, '')
  candidates.add(withoutTag)
  return Array.from(candidates)
}

function classifyByPattern(modelId: string, normalized: string): AgentModelMeta {
  // 1. 视频生成模型（优先于 fast/lite/pro 避免被误归为文本档）
  if (/(seedance|pixeldance|seaweed|cogvideo|jimeng-video|kling|vidu|sora|wan2|(^|[-_])(t2v|i2v|video)([-_]|$))/.test(normalized)) {
    return {
      id: modelId,
      tier: 'VIDEO',
      tierLabel: '视频生成',
      afpCoeff: null,
      badgeLabel: '生视频',
      chatCapable: false,
      summary: '多模态视频生成模型 · 套餐权益内可用，不用于文本对话',
    }
  }

  // 2. 图像生成与编辑模型（优先于 lite/pro）
  if (/(seedream|jimeng-image|imagen|wanx|flux|dall-e|kolors|cogview|midjourney|(^|[-_])(t2i|i2i|image)([-_]|$))/.test(normalized)) {
    return {
      id: modelId,
      tier: 'IMAGE',
      tierLabel: '图像生成与编辑',
      afpCoeff: null,
      badgeLabel: '生图',
      chatCapable: false,
      summary: '多模态图像生成模型 · 套餐权益内可用，不用于文本对话',
    }
  }

  // 3. 向量化与重排模型（Embedding / Rerank）
  if (/(embedding|(^|[-_])embed([-_]|$)|rerank|(^|[-_])(bge|m3e)-)/.test(normalized)) {
    return {
      id: modelId,
      tier: 'EMBEDDING',
      tierLabel: '向量与检索（Embedding）',
      afpCoeff: null,
      badgeLabel: '向量',
      chatCapable: false,
      summary: '向量检索与语义嵌入模型 · 用于知识库召回，不用于文本对话',
    }
  }

  // 4. 语音与音频模型（ASR / TTS / Realtime Audio）
  if (/(cosyvoice|paraformer|sensevoice|whisper|speech|audio|voice|realtime|(^|[-_])(tts|asr)([-_]|$))/.test(normalized)) {
    return {
      id: modelId,
      tier: 'AUDIO',
      tierLabel: '语音与音频（ASR / TTS）',
      afpCoeff: null,
      badgeLabel: '语音',
      chatCapable: false,
      summary: '语音识别或合成模型 · 套餐权益内可用，不用于文本对话',
    }
  }

  // 5. 文本生成（极速）
  if (/(^|[-_])(mini|nano|tiny|micro|haiku|speed|instant)([-_.]|$)/.test(normalized)
    || (/(^|[-_])fast([-_.]|$)/.test(normalized) && !normalized.includes('v4.1'))) {
    return {
      id: modelId,
      tier: 'FAST',
      tierLabel: '文本生成（极速）',
      afpCoeff: null,
      chatCapable: true,
      summary: '极速低耗文本模型 · 适合高频轻量检索与摘要',
    }
  }

  // 6. 文本生成（进阶）中的明确后缀/高阶系列（优先于标准档，避免 v4.1-flash-economy 等被降级）
  if (/(v4\.1|(^|[-_])(pro|max|ultra|evolving|thinking|reasoner|reasoning|code|coder|r1|auto)([-_.]|$))/.test(normalized)) {
    return {
      id: modelId,
      tier: 'ADVANCED',
      tierLabel: '文本生成（进阶）',
      afpCoeff: null,
      chatCapable: true,
      summary: '进阶推理文本模型 · 适合复杂多步规划与深度分析',
    }
  }

  // 7. 文本生成（标准）
  if (/(^|[-_])(lite|flash|air|turbo|standard|economy|plus)([-_.]|$)/.test(normalized)) {
    return {
      id: modelId,
      tier: 'STANDARD',
      tierLabel: '文本生成（标准）',
      afpCoeff: null,
      chatCapable: true,
      summary: '均衡标准文本模型 · 适合日常跟进与结构化整理',
    }
  }

  // 8. 已知主流旗舰文本家族（未带 lite/mini/flash 后缀的默认归入进阶文本档）
  if (/^(doubao|dola-seed|deepseek|glm|kimi|minimax|qwen|claude|gpt|gemini|o1|o3|o4|moonshot|ark)/.test(normalized)) {
    return {
      id: modelId,
      tier: 'ADVANCED',
      tierLabel: '文本生成（进阶）',
      afpCoeff: null,
      chatCapable: true,
      summary: '通用大语言模型 · 支持自主 Agent 对话与工具编排',
    }
  }

  return {
    id: modelId,
    tier: 'CUSTOM',
    tierLabel: '其他可用模型',
    afpCoeff: null,
    chatCapable: true,
    summary: '未归类模型',
  }
}

export function getAgentModelMeta(modelId: string): AgentModelMeta {
  const trimmed = modelId.trim()
  if (!trimmed) {
    return {
      id: modelId,
      tier: 'CUSTOM',
      tierLabel: '其他可用模型',
      afpCoeff: null,
      chatCapable: true,
      summary: '自定义模型',
    }
  }
  for (const key of normalizeModelLookupKeys(trimmed)) {
    const exact = CATALOG_MAP.get(key)
    if (exact) {
      return { ...exact, id: trimmed }
    }
  }
  const normalized = trimmed.toLowerCase().replace(/(\d)-(\d)/g, '$1.$2')
  return classifyByPattern(trimmed, normalized)
}

export function isChatCapableAgentModel(modelId: string): boolean {
  return getAgentModelMeta(modelId).chatCapable !== false
}

export interface AgentModelTierGroup {
  tier: AgentModelTier
  label: string
  hint: string
  chatCapable: boolean
  models: AgentModelMeta[]
}

const TIER_ORDER: Array<{ tier: AgentModelTier; label: string; hint: string; chatCapable: boolean }> = [
  { tier: 'ADVANCED', label: '文本生成（进阶）', hint: '2x ~ 8x AFP', chatCapable: true },
  { tier: 'STANDARD', label: '文本生成（标准）', hint: '0.5x AFP', chatCapable: true },
  { tier: 'FAST', label: '文本生成（极速）', hint: '0.25x AFP', chatCapable: true },
  { tier: 'IMAGE', label: '图像生成与编辑', hint: '多模态生图 · 不用于文本对话', chatCapable: false },
  { tier: 'VIDEO', label: '视频生成', hint: '多模态生视频 · 不用于文本对话', chatCapable: false },
  { tier: 'EMBEDDING', label: '向量与检索（Embedding）', hint: '知识库与记忆召回', chatCapable: false },
  { tier: 'AUDIO', label: '语音与音频（ASR / TTS）', hint: '语音识别与合成', chatCapable: false },
  { tier: 'CUSTOM', label: '其他可用模型', hint: '自定义 / 未归类', chatCapable: true },
]

export function groupAgentModelsByTier(
  modelIds: string[],
  options?: { chatOnly?: boolean },
): AgentModelTierGroup[] {
  const chatOnly = Boolean(options?.chatOnly)
  const buckets = new Map<AgentModelTier, AgentModelMeta[]>()
  const seen = new Set<string>()
  for (const rawId of modelIds) {
    const id = rawId.trim()
    if (!id || seen.has(id)) continue
    seen.add(id)
    const meta = getAgentModelMeta(id)
    if (chatOnly && meta.chatCapable === false) continue
    const list = buckets.get(meta.tier) ?? []
    list.push({ ...meta, id })
    buckets.set(meta.tier, list)
  }
  return TIER_ORDER
    .map((entry) => {
      const models = (buckets.get(entry.tier) ?? []).sort((left, right) => {
        if (left.afpCoeff != null && right.afpCoeff != null && left.afpCoeff !== right.afpCoeff) {
          return left.afpCoeff - right.afpCoeff
        }
        if (left.afpCoeff != null && right.afpCoeff == null) return -1
        if (left.afpCoeff == null && right.afpCoeff != null) return 1
        return left.id.localeCompare(right.id)
      })
      return {
        ...entry,
        models,
      }
    })
    .filter((group) => group.models.length > 0)
}

export function formatAfpValue(value: number | null | undefined) {
  if (value == null || !Number.isFinite(value)) return '0'
  if (value === 0) return '0'
  if (value < 0.01) return '<0.01'
  return value >= 100 ? value.toFixed(1) : value.toFixed(2).replace(/\.?0+$/, '')
}

export function formatAfpCoeff(coeff: number | null | undefined) {
  if (coeff == null) return ''
  return `${coeff}x`
}
