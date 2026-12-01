import { describe, expect, it } from 'vitest'
import { getAgentModelMeta, groupAgentModelsByTier, isChatCapableAgentModel } from './agent-model-catalog'

describe('agent-model-catalog', () => {
  it('按日期后缀与连字符版本号归一化匹配已知模型与 AFP 系数', () => {
    const pro = getAgentModelMeta('doubao-seed-2-1-pro-260628')
    expect(pro.tier).toBe('ADVANCED')
    expect(pro.afpCoeff).toBe(2.5)
    expect(pro.chatCapable).toBe(true)

    const economy = getAgentModelMeta('deepseek-v4-1-flash-economy-20260501')
    expect(economy.tier).toBe('ADVANCED')
    expect(economy.afpCoeff).toBe(2)

    const lite = getAgentModelMeta('doubao-seed-2-1-lite-260515')
    expect(lite.tier).toBe('STANDARD')
    expect(lite.afpCoeff).toBe(0.5)
  })

  it('将多模态模型（生图/生视频/向量/语音）准确分类且不与 fast/lite 文本档冲突', () => {
    expect(getAgentModelMeta('doubao-seedream-5.0-lite')).toMatchObject({
      tier: 'IMAGE',
      chatCapable: false,
      badgeLabel: '生图',
    })
    expect(getAgentModelMeta('doubao-seedance-2.0-fast')).toMatchObject({
      tier: 'VIDEO',
      chatCapable: false,
      badgeLabel: '生视频',
    })
    expect(getAgentModelMeta('doubao-embedding-vision')).toMatchObject({
      tier: 'EMBEDDING',
      chatCapable: false,
      afpCoeff: 0.5,
    })
    expect(getAgentModelMeta('cosyvoice-v2')).toMatchObject({
      tier: 'AUDIO',
      chatCapable: false,
      badgeLabel: '语音',
    })
    expect(isChatCapableAgentModel('doubao-seedance-2.0-fast')).toBe(false)
    expect(isChatCapableAgentModel('ark-code-latest')).toBe(true)
  })

  it('看板展示全部分类，对话选择器 chatOnly 模式自动过滤非对话模型', () => {
    const synced = [
      'doubao-seed-2.1-pro',
      'doubao-seed-2.0-mini',
      'doubao-seed-2.1-lite',
      'doubao-seedream-5.0-lite',
      'doubao-seedance-2.0-fast',
      'doubao-embedding-vision',
      'custom-private-model',
    ]

    const allGroups = groupAgentModelsByTier(synced)
    expect(allGroups.map((group) => group.tier)).toEqual([
      'ADVANCED',
      'STANDARD',
      'FAST',
      'IMAGE',
      'VIDEO',
      'EMBEDDING',
      'CUSTOM',
    ])

    const chatGroups = groupAgentModelsByTier(synced, { chatOnly: true })
    expect(chatGroups.map((group) => group.tier)).toEqual([
      'ADVANCED',
      'STANDARD',
      'FAST',
      'CUSTOM',
    ])
  })
})
