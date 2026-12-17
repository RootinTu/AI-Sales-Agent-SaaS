import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { createWriteStream, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, copyFileSync } from 'node:fs'
import https from 'node:https'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const OCU_VERSION = '1.1.6'
const EXPECTED_SHA256 = '26d0e99233475547d72c0508055a69204d9606b2ef6cba51649cbeee496ebe5f'
const TARBALL_URL = `https://registry.npmjs.org/open-computer-use/-/open-computer-use-${OCU_VERSION}.tgz`
const ARCHIVE_ENTRY = 'package/dist/windows/amd64/open-computer-use.exe'

const scriptDir = path.dirname(fileURLToPath(import.meta.url))
const frontendDir = path.resolve(scriptDir, '..')
const outputPath = path.join(frontendDir, 'src-tauri', 'binaries', 'open-computer-use-x86_64-pc-windows-msvc.exe')

function sha256File(filePath) {
  const hash = createHash('sha256')
  hash.update(readFileSync(filePath))
  return hash.digest('hex').toLowerCase()
}

function downloadFile(url, destPath, redirects = 0) {
  if (redirects > 5) {
    return Promise.reject(new Error(`下载重定向次数过多: ${url}`))
  }
  return new Promise((resolve, reject) => {
    const req = https.get(url, { timeout: 30_000 }, (res) => {
      if (res.statusCode && res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
        res.resume()
        resolve(downloadFile(res.headers.location, destPath, redirects + 1))
        return
      }
      if (res.statusCode !== 200) {
        res.resume()
        reject(new Error(`下载 ${url} 失败，HTTP ${res.statusCode}`))
        return
      }
      const stream = createWriteStream(destPath)
      res.pipe(stream)
      stream.on('finish', () => stream.close(resolve))
      stream.on('error', reject)
    })
    req.on('timeout', () => req.destroy(new Error(`下载超时: ${url}`)))
    req.on('error', reject)
  })
}

function verifyAndFinish(sourceLabel) {
  const actual = sha256File(outputPath)
  if (actual !== EXPECTED_SHA256) {
    rmSync(outputPath, { force: true })
    throw new Error(`Sidecar SHA-256 校验失败: expected=${EXPECTED_SHA256}, actual=${actual}`)
  }
  const sizeMb = (readFileSync(outputPath).byteLength / (1024 * 1024)).toFixed(2)
  console.log(`[ocu-sidecar] 已就绪 (${sourceLabel}): ${outputPath} (${sizeMb} MB, sha256=${actual})`)
}

async function main() {
  if (existsSync(outputPath) && sha256File(outputPath) === EXPECTED_SHA256) {
    console.log(`[ocu-sidecar] 已存在且 SHA-256 匹配，跳过下载: ${outputPath}`)
    return
  }

  mkdirSync(path.dirname(outputPath), { recursive: true })

  const envSource = process.env.OCU_BINARY_SOURCE
  if (envSource && existsSync(envSource)) {
    copyFileSync(envSource, outputPath)
    verifyAndFinish(`OCU_BINARY_SOURCE=${envSource}`)
    return
  }

  const tmpDir = mkdtempSync(path.join(os.tmpdir(), 'ocu-sidecar-'))
  try {
    const tgzPath = path.join(tmpDir, `open-computer-use-${OCU_VERSION}.tgz`)
    console.log(`[ocu-sidecar] 正在下载 ${TARBALL_URL} ...`)
    await downloadFile(TARBALL_URL, tgzPath)

    execFileSync('tar', ['-xzf', tgzPath, '-C', tmpDir, ARCHIVE_ENTRY], { stdio: 'inherit' })
    const extracted = path.join(tmpDir, ARCHIVE_ENTRY)
    if (!existsSync(extracted)) {
      throw new Error(`压缩包中未找到 ${ARCHIVE_ENTRY}`)
    }
    copyFileSync(extracted, outputPath)
    verifyAndFinish(`npm open-computer-use@${OCU_VERSION}`)
  } finally {
    rmSync(tmpDir, { recursive: true, force: true })
  }
}

main().catch((err) => {
  console.error(`[ocu-sidecar] 准备失败: ${err instanceof Error ? err.message : String(err)}`)
  process.exitCode = 1
})
