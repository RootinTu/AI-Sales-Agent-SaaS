#!/usr/bin/env bash
# PostgreSQL 生产环境每日自动加密备份脚本
# 支持：pg_dump 自定义压缩归档 + AES-256-CBC 加密 + SHA256 校验 + 本地保留清理 + 可选 rclone/S3 异地上传 + 飞书告警

set -euo pipefail

PGHOST="${PGHOST:-127.0.0.1}"
PGPORT="${PGPORT:-5432}"
PGDATABASE="${PGDATABASE:-ai_sales_agent}"
PGUSER="${PGUSER:-ai_sales_agent}"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/ai-sales-agent}"
BACKUP_RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-14}"
BACKUP_ENCRYPTION_KEY="${BACKUP_ENCRYPTION_KEY:-}"
RCLONE_REMOTE="${RCLONE_REMOTE:-}"
FEISHU_ALERT_WEBHOOK="${FEISHU_ALERT_WEBHOOK:-}"
FEISHU_NOTIFY_ON_SUCCESS="${FEISHU_NOTIFY_ON_SUCCESS:-false}"

TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
WORK_DIR="$(mktemp -d)"
ARCHIVE_BASE="${PGDATABASE}_${TIMESTAMP}.dump"
RAW_FILE="${WORK_DIR}/${ARCHIVE_BASE}"

notify_feishu() {
  local level="$1"
  local msg="$2"
  if [[ -z "${FEISHU_ALERT_WEBHOOK}" ]]; then
    return 0
  fi
  curl -fsS -X POST "${FEISHU_ALERT_WEBHOOK}" \
    -H 'Content-Type: application/json' \
    -d "{\"msg_type\":\"text\",\"content\":{\"text\":\"[AI Sales Agent 备份${level}] ${msg}\"}}" >/dev/null || true
}

cleanup() {
  rm -rf "${WORK_DIR}"
}
on_error() {
  local exit_code=$?
  notify_feishu "失败" "数据库 ${PGDATABASE} 备份异常退出（exit=${exit_code}），主机 $(hostname)，请立即排查！"
  cleanup
  exit "${exit_code}"
}
trap on_error ERR
trap cleanup EXIT

mkdir -p "${BACKUP_DIR}"
chmod 700 "${BACKUP_DIR}"

echo "[$(date -Is)] 开始导出数据库 ${PGDATABASE} ..."
pg_dump \
  --host="${PGHOST}" \
  --port="${PGPORT}" \
  --username="${PGUSER}" \
  --dbname="${PGDATABASE}" \
  --format=custom \
  --compress=6 \
  --no-owner \
  --no-acl \
  --file="${RAW_FILE}"

if [[ ! -s "${RAW_FILE}" ]]; then
  echo "ERROR: pg_dump 产物为空" >&2
  exit 1
fi

FINAL_NAME="${ARCHIVE_BASE}"
FINAL_TEMP="${RAW_FILE}"

if [[ -n "${BACKUP_ENCRYPTION_KEY}" ]]; then
  FINAL_NAME="${ARCHIVE_BASE}.enc"
  FINAL_TEMP="${WORK_DIR}/${FINAL_NAME}"
  openssl enc -aes-256-cbc -pbkdf2 -iter 100000 -salt \
    -in "${RAW_FILE}" \
    -out "${FINAL_TEMP}" \
    -pass env:BACKUP_ENCRYPTION_KEY
  rm -f "${RAW_FILE}"
fi

FINAL_PATH="${BACKUP_DIR}/${FINAL_NAME}"
mv "${FINAL_TEMP}" "${FINAL_PATH}"
chmod 600 "${FINAL_PATH}"
sha256sum "${FINAL_PATH}" > "${FINAL_PATH}.sha256"
chmod 600 "${FINAL_PATH}.sha256"

FILE_SIZE="$(du -h "${FINAL_PATH}" | awk '{print $1}')"
echo "[$(date -Is)] 本地备份完成：${FINAL_PATH} (${FILE_SIZE})"

if [[ -n "${RCLONE_REMOTE}" ]]; then
  echo "[$(date -Is)] 正在同步至异地存储 ${RCLONE_REMOTE} ..."
  rclone copy "${FINAL_PATH}" "${RCLONE_REMOTE}"
  rclone copy "${FINAL_PATH}.sha256" "${RCLONE_REMOTE}"
  echo "[$(date -Is)] 异地上传完成"
fi

echo "[$(date -Is)] 清理超过 ${BACKUP_RETENTION_DAYS} 天的历史备份..."
find "${BACKUP_DIR}" -maxdepth 1 -type f \( -name "${PGDATABASE}_*.dump" -o -name "${PGDATABASE}_*.dump.enc" -o -name "${PGDATABASE}_*.sha256" \) -mtime "+${BACKUP_RETENTION_DAYS}" -delete

if [[ "${FEISHU_NOTIFY_ON_SUCCESS}" == "true" ]]; then
  notify_feishu "成功" "数据库 ${PGDATABASE} 已完成加密备份：${FINAL_NAME}（${FILE_SIZE}），主机 $(hostname)。"
fi

echo "[$(date -Is)] 全部备份流程完成。"
