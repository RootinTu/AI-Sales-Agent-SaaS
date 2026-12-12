# 生产运维手册：PostgreSQL 自动加密备份、防刷限流与平台超管配置

## 1. 平台超级管理员配置（P0-2）

在后端 `.env` 或部署环境变量中配置平台超管邮箱（支持逗号分隔多个邮箱）：

```bash
PLATFORM_SUPER_ADMIN_EMAILS=admin@yourcompany.com
```

也可直接在数据库给指定用户授予平台超管标记：

```sql
UPDATE app_user SET is_platform_admin = true WHERE lower(email) = lower('admin@yourcompany.com');
```

配置后重新登录或刷新页面，左侧管理员菜单将出现 **「平台运营」** 入口（`/app/platform`），可用于：
- 查看全平台租户数、有效 SVIP 数、近 30 天 AI 调用与 Token 消耗；
- 手动给任意租户开通/续期/降级/停用套餐并调整成员席位上限；
- 批量生成套餐激活码（如 `SVIP-XXXX-XXXX-XXXX`），发给客户在「团队管理」页面自助核销。

---

## 2. 应用层与 Nginx 双层限流（P0-4）

后端内置 `ApiRateLimitFilter`（默认开启），环境变量可按需微调：

```bash
APP_RATE_LIMIT_ENABLED=true
APP_RATE_LIMIT_TRUST_PROXY_HEADERS=true
APP_RATE_LIMIT_LOGIN_PER_MINUTE=15
APP_RATE_LIMIT_REFRESH_PER_MINUTE=30
APP_RATE_LIMIT_WEBHOOK_PER_MINUTE=120
APP_RATE_LIMIT_AI_PER_MINUTE=40
```

建议同时在 Nginx 入口层补充一层连接与速率防护（示例）：

```nginx
limit_req_zone $binary_remote_addr zone=auth_limit:10m rate=10r/m;
limit_req_zone $binary_remote_addr zone=api_limit:20m rate=30r/s;

location = /api/public/auth/login {
    limit_req zone=auth_limit burst=10 nodelay;
    limit_req_status 429;
    proxy_pass http://127.0.0.1:8080;
}

location = /api/v1/customer-service/events {
    proxy_pass http://127.0.0.1:8080;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 3600s;
}
```

---

## 3. PostgreSQL 每日自动加密备份与异地容灾（P0-4）

### 3.1 准备备份密钥文件（仅 root 可读）

```bash
sudo mkdir -p /etc/ai-sales-agent /var/backups/ai-sales-agent
sudo chmod 700 /etc/ai-sales-agent /var/backups/ai-sales-agent

sudo tee /etc/ai-sales-agent/backup.env >/dev/null <<'EOF'
PGHOST=127.0.0.1
PGPORT=5432
PGDATABASE=ai_sales_agent
PGUSER=ai_sales_agent
PGPASSWORD=替换为真实数据库密码
BACKUP_DIR=/var/backups/ai-sales-agent
BACKUP_RETENTION_DAYS=14
# 使用 openssl rand -base64 32 生成并离线安全保管（切勿丢失，否则无法解密！）
BACKUP_ENCRYPTION_KEY=替换为32字节随机密钥
# 可选：rclone 远程目标（阿里云 OSS / 腾讯云 COS / Cloudflare R2 / AWS S3）
# RCLONE_REMOTE=oss:your-bucket/ai-sales-agent-backups
# 可选：飞书自定义机器人 Webhook，失败时自动告警
# FEISHU_ALERT_WEBHOOK=https://open.feishu.cn/open-apis/bot/v2/hook/xxxx
FEISHU_NOTIFY_ON_SUCCESS=false
EOF
sudo chmod 600 /etc/ai-sales-agent/backup.env
```

### 3.2 配置每日凌晨 03:30 定时备份（cron）

```bash
chmod +x ops/backup/pg-backup.sh ops/backup/pg-restore.sh
(crontab -l 2>/dev/null; echo "30 3 * * * set -a && . /etc/ai-sales-agent/backup.env && set +a && /path/to/repo/ops/backup/pg-backup.sh >> /var/log/ai-sales-agent-backup.log 2>&1") | crontab -
```

### 3.3 定期演练校验与恢复（建议每月一次）

```bash
# 仅校验备份文件哈希、解密与对象列表（不改动生产库）
set -a && . /etc/ai-sales-agent/backup.env && set +a
./ops/backup/pg-restore.sh /var/backups/ai-sales-agent/ai_sales_agent_20261212T033000Z.dump.enc --verify-only

# 恢复到临时演练库验证（确认后再用于灾备恢复）
PGDATABASE=ai_sales_agent_drill ./ops/backup/pg-restore.sh /var/backups/ai-sales-agent/ai_sales_agent_20261212T033000Z.dump.enc --confirm
```
