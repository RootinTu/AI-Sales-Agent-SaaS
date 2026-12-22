import axios, { AxiosHeaders } from 'axios'
import { ApiError, apiClient } from './axios-client'

/**
 * 通过带鉴权的 apiClient 下载二进制报表文件（兼容浏览器与 Windows Tauri WebView）。
 * 当服务端返回 ProblemDetail JSON 错误时，解析 detail 字段抛出清晰错误信息。
 */
export async function downloadAuthenticatedFile(path: string, fallbackFilename: string): Promise<string> {
  try {
    const response = await apiClient.request<Blob>({
      url: path,
      method: 'GET',
      responseType: 'blob',
      headers: { Accept: '*/*' },
    })

    const blob = response.data
    const filename = extractFilename(response.headers, fallbackFilename)
    triggerBrowserDownload(blob, filename)
    return filename
  }
  catch (error) {
    if (error instanceof ApiError) throw error
    if (axios.isAxiosError(error) && error.response?.data instanceof Blob) {
      const status = error.response.status ?? 0
      try {
        const text = await error.response.data.text()
        const parsed = JSON.parse(text) as { detail?: string; title?: string }
        throw new ApiError(parsed.detail ?? parsed.title ?? '导出文件失败', status)
      }
      catch (parseError) {
        if (parseError instanceof ApiError) throw parseError
      }
      throw new ApiError(`导出文件失败（状态码 ${status}）`, status)
    }
    throw error instanceof Error ? error : new ApiError('导出文件失败', 0)
  }
}

function extractFilename(headers: unknown, fallback: string): string {
  const getHeader = (name: string): string | undefined => {
    if (!headers) return undefined
    if (typeof (headers as AxiosHeaders).get === 'function') {
      const value = (headers as AxiosHeaders).get(name)
      return value == null ? undefined : String(value)
    }
    const record = headers as Record<string, unknown>
    const direct = record[name] ?? record[name.toLowerCase()]
    return direct == null ? undefined : String(direct)
  }

  const encodedHeader = getHeader('x-export-filename')
  if (encodedHeader) {
    try {
      return decodeURIComponent(encodedHeader)
    }
    catch {
      return encodedHeader
    }
  }

  const disposition = getHeader('content-disposition')
  if (disposition) {
    const utf8Match = /filename\*=UTF-8''([^;\n]+)/i.exec(disposition)
    if (utf8Match?.[1]) {
      try {
        return decodeURIComponent(utf8Match[1].trim())
      }
      catch {
        return utf8Match[1].trim()
      }
    }
    const plainMatch = /filename="?([^";\n]+)"?/i.exec(disposition)
    if (plainMatch?.[1]) {
      return plainMatch[1].trim()
    }
  }

  return fallback
}

function triggerBrowserDownload(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.style.display = 'none'
  document.body.appendChild(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 10_000)
}
