#!/usr/bin/env bash
# PostgreSQL 备份校验与安全恢复脚本
# 用法：
#   1) 仅校验备份可读性与完整性：./pg-restore.sh /var/backups/ai-sales-agent/ai_sales_agent_xxx.dump.enc --verify-only
#   2) 恢复到目标数据库：        ./pg-restore.sh /var/backups/ai-sales-agent/ai_sales_agent_xxx.dump.enc --confirm

set -euo pipefail

if [[ $# -lt 1 ]]; then
  echo "用法: $0 <backup_file(.dump|.dump.enc)> [--verify-only | --confirm]" >&2
  exit 1
fi

BACKUP_FILE="$1"
MODE="${2:---verify-only}"
PGHOST="${PGHOST:-127.0.0.1}"
PGPORT="${PGPORT:-5432}"
PGDATABASE="${PGDATABASE:-ai_sales_agent}"
PGUSER="${PGUSER:-ai_sales_agent}"
BACKUP_ENCRYPTION_KEY="${BACKUP_ENCRYPTION_KEY:-}"

if [[ ! -f "${BACKUP_FILE}" ]]; then
  echo "ERROR: 备份文件不存在: ${BACKUP_FILE}" >&2
  exit 1
fi

if [[ -f "${BACKUP_FILE}.sha256" ]]; then
  echo "正在校验 SHA256..."
  sha256sum -c "${BACKUP_FILE}.sha256"
fi

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

DUMP_FILE="${BACKUP_FILE}"
if [[ "${BACKUP_FILE}" == *.enc ]]; then
  if [[ -z "${BACKUP_ENCRYPTION_KEY}" ]]; then
    echo "ERROR: 备份文件已加密，请先设置 BACKUP_ENCRYPTION_KEY 环境变量" >&2
    exit 1
  fi
  DUMP_FILE="${WORK_DIR}/decrypted.dump"
  openssl enc -d -aes-256-cbc -pbkdf2 -iter 100000 \
    -in "${BACKUP_FILE}" \
    -out "${DUMP_FILE}" \
    -pass env:BACKUP_ENCRYPTION_KEY
fi

echo "正在校验归档目录完整性（pg_restore --list）..."
ENTRY_COUNT="$(pg_restore --list "${DUMP_FILE}" | wc -l | tr -d ' ')"
echo "校验通过：归档包含 ${ENTRY_COUNT} 个数据库对象条目。"

if [[ "${MODE}" == "--verify-only" ]]; then
  echo "verify-only 模式完成，未修改目标数据库。"
  exit 0
fi

if [[ "${MODE}" != "--confirm" ]]; then
  echo "ERROR: 未知参数 ${MODE}；执行实际恢复请显式传入 --confirm" >&2
  exit 1
fi

echo "警告：正在将归档恢复到 ${PGHOST}:${PGPORT}/${PGDATABASE} ..."
pg_restore \
  --host="${PGHOST}" \
  --port="${PGPORT}" \
  --username="${PGUSER}" \
  --dbname="${PGDATABASE}" \
  --clean \
  --if-exists \
  --no-owner \
  --no-acl \
  --single-transaction \
  "${DUMP_FILE}"

echo "恢复成功完成！"
