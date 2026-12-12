import { clearAuthTokens, replaceAuthTokens, saveAuthTokens, type AuthTokens } from '../auth/auth-token-storage'
import { encryptPasswordIfAvailable } from '../auth/password-transport'
import { getJson, requestJson } from './axios-client'

export interface AuthSession {
  userId: string
  memberId: string
  organizationId: string
  email: string
  displayName: string
  organizationName: string
  role: string
  expiresAt: string
  platformAdmin?: boolean
}

export interface AuthWorkspace {
  id: string
  slug: string
  name: string
  role: string
  planCode: string
  timezone: string
  locale: string
  totalMembers: number
  activeMembers: number
  current: boolean
  createdAt: string
}

export interface LoginInput {
  email: string
  password: string
  rememberMe: boolean
}

interface AuthTokenResponse extends AuthTokens {
  tokenType: 'Bearer'
  session: AuthSession
}

export async function getAuthSession() {
  return getJson<AuthSession>('/api/v1/auth/session')
}

export async function getMyWorkspaces() {
  return getJson<AuthWorkspace[]>('/api/v1/auth/workspaces')
}

export async function switchWorkspace(organizationId: string) {
  const result = await requestJson<AuthTokenResponse>('/api/v1/auth/switch-workspace', {
    method: 'POST',
    data: { organizationId },
  })
  replaceAuthTokens(result)
  return result.session
}

export async function login(input: LoginInput) {
  const passwordPayload = await encryptPasswordIfAvailable(input.password)
  const result = await requestJson<AuthTokenResponse>('/api/public/auth/login', {
    method: 'POST',
    data: {
      email: input.email,
      rememberMe: input.rememberMe,
      ...passwordPayload,
    },
  })
  saveAuthTokens(result, input.rememberMe)
  return result.session
}

export async function logout() {
  try {
    await requestJson<void>('/api/v1/auth/logout', { method: 'POST' })
  }
  finally {
    clearAuthTokens()
  }
}
