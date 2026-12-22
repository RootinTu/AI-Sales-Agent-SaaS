# AI Sales Agent 系统验收标准（内部发版与对外交付通用版）

> **文档版本**：v1.1  
> **适用基线**：AI Sales Agent `v2.1.2+`（Web 工作台 + Windows Tauri 桌面客户端 + Spring Boot 4.1 后端 + Python FastAPI AI 服务 + PostgreSQL / `pgvector`）  
> **适用场景**：内部版本发布准出（Release Gate）、企业私有化 / SaaS 项目交付验收（UAT）  
> **关联文档**：[api-access-policy.md](api-access-policy.md) · [analytics-metrics.md](analytics-metrics.md) · [customer-import.md](customer-import.md) · [permission-matrix.md](permission-matrix.md) · [2.1.1.md](releases/2.1.1.md) · [2.1.2.md](releases/2.1.2.md)

---

## 1. 验收环境与角色矩阵

### 1.1 验收环境基线
| 环境项 | 最低要求 | 备注 |
| :--- | :--- | :--- |
| **Web 服务端** | Linux + Java 17 + Nginx（HTTPS）+ systemd + PostgreSQL（含 `pgvector`）+ Python 3.12 FastAPI（宝塔托管，端口 `8090`） | 生产/预发地址示例：`https://ai.likeasuka.icu` |
| **浏览器兼容性** | Chrome / Edge 最新两个大版本（1440×900 与 1280×720 常用分辨率，及移动端窄屏） | 官网引导页需自适应单栏/双栏 |
| **Windows 桌面端** | Windows 10 / 11（64 位 x64），安装 `AI.Sales.Agent_<version>_x64-setup.exe` | 桌面端协同用例需本机装有 Edge/Chrome、Excel 与 Microsoft Word |
| **外部模型与通道** | 已配置可用问答模型（如 `qwen4-max` / `qwen-plus`）与向量模型（`qwen3.7-text-embedding-flash` 1024 维） | SMTP、飞书、Telegram、企微按实际交付范围启用 |

### 1.2 标准验收账号与角色矩阵
| 角色标识 | 权限定位 | 验收覆盖重点 |
| :--- | :--- | :--- |
| `OWNER` / `ADMIN` | 组织所有者 / 管理员 | 成员管理、团队预算配额、审计日志、客户删除、商业目录批量写工具审批 |
| `MANAGER` | 团队经理 | 团队业务查看、商业目录写入（`product.batch_create`、`product.update`、`price_book.create`） |
| `SALES` | 常规销售 | 线索/客户/商机/报价/跟进、常规 AI 读写工具（不含商业目录管理写工具） |
| `VIEWER` | 只读成员 | 仅可浏览与只读查询，所有写操作返回 `403` |
| `GUEST`（游客） | 前端只读演示态 | 仅加载前端模拟数据，禁止匿名访问 `/api/v1/**` 真实接口，写操作阻断 |
| 平台超级管理员 | `PLATFORM_SUPER_ADMIN_EMAILS` | 平台运营后台、多租户与套餐兑换码管理 |

---

## 2. 总验收门禁与缺陷分级标准

### 2.1 缺陷分级定义（P0 – P3）
| 等级 | 严重程度 | 判定标准 | 本系统典型示例 |
| :---: | :--- | :--- | :--- |
| **P0** | 阻断级（一票否决） | 核心流程中断、数据丢失/损坏、安全越权、资损风险或不可绕过的风控失效 | 跨租户数据泄露；匿名访问 `/api/v1/**` 返回 200；AI 写工具跳过人工审批直接落库；已审批操作跨端重复写入数据库；桌面端黑名单热键/高危进程逃逸；Word 模板填充覆盖原文件；急停条无法中止 Sidecar；数据库迁移失败无法启动 |
| **P1** | 严重级 | 重要功能不可用、结果明显错误、严重性能超时，但存在临时人工规避手段 | 报价税额计算错误；SSE 流式被代理缓冲导致长时间无响应；知识库 0 引用拒答仍挂载大量无关来源；桌面端 `desktop-runs/resume` 状态卡死；线上 Nginx 高频 `504` |
| **P2** | 一般级 | 非核心功能异常、局部显示错位、文案不准确或偶发轻度体验瑕疵 | 表格列宽在窄屏出现轻微遮挡；备用下载镜像节点个别超时但主节点可用；非核心导出字段格式瑕疵 |
| **P3** | 建议级 | 视觉优化、交互打磨、可观测性增强建议 | 按钮动效微调、提示文案进一步口语化、日志补充额外耗时标签 |

### 2.2 版本准出 / 交付签收阈值
| 门禁维度 | 内部发版（Release Gate） | 对外客户交付（UAT 签收） |
| :--- | :--- | :--- |
| **自动化 CI 流水线** | 100% 通过（后端 `clean verify`、前端 `lint`/`test`/`build`、Python `pytest`、Tauri `cargo check`） | 100% 通过，且提供当次发布构建 SHA 与测试报告 |
| **P0 缺陷数** | **= 0** | **= 0** |
| **P1 缺陷数** | ≤ 2（须附评审结论与明确规避/修复排期） | **= 0** |
| **P2 缺陷留存率** | ≤ 5%（不影响主流程） | ≤ 5%（须列入已知问题清单并获甲方确认） |
| **核心与安全用例通过率** | **100%** | **100%** |
| **全量功能用例通过率** | ≥ 98% | ≥ 98%（未通过项仅限 P2/P3 且有双方书面确认） |
| **备份与回滚就绪** | 确认 Flyway 脚本向后兼容 | 至少完成 1 次真实备份恢复与版本切换演练 |

---

## 3. 分模块功能与技术验收清单

> 结果列取值：`PASS`（通过）/ `FAIL`（不通过）/ `BLOCKED`（阻塞）/ `N/A`（本期不涉及）。标记 **[P0 必过]** 的条目任一不通过即整体不予验收。

### 3.1 模块一：官网门户、认证与权限边界（`AC-AUTH`）
| 编号 | 验收项 | 操作与核验要点 | 量化通过标准 / 预期结果 | 级别 | 结果 |
| :--- | :--- | :--- | :--- | :---: | :---: |
| `AC-AUTH-01` | 官网引导页与端云路由分流 | 分别用浏览器与 Tauri 桌面端访问 `/`、`/welcome`、`/download` | 浏览器 `/` 展示完整产品引导页；`/welcome` 与 `/download` 正常可达并定位下载区；Tauri 桌面端 `/` 直达 `/app/today` | P1 | `[ ]` |
| `AC-AUTH-02` | 动态版本清单与多通道下载 | 请求 `GET /api/public/desktop/latest`；切换国内加速节点与 GitHub 直连；模拟上游故障 | 接口返回 HTTP `200` JSON、`Cache-Control: public, max-age=120`；默认推荐通道与直连均返回 HTTP `200` 可下载 `.exe`；上游失败时优雅降级为 `stale-cache` 或 `fallback` | P1 | `[ ]` |
| `AC-AUTH-03` | `llms.txt` 与 SEO 静态文件 | 请求 `/llms.txt`、`/robots.txt`、`/sitemap.xml` | 均返回 HTTP `200`；`/llms.txt` 的 `Content-Type` 为纯文本（`text/plain; charset=utf-8`），**非 HTML**，首行为 `# AI Sales Agent`，符合 `llmstxt.org` 规范；`/robots.txt` 屏蔽 `/app/` 与 `/api/v1/` | P2 | `[ ]` |
| `AC-AUTH-04` | JWT 双令牌与加密登录 | 使用 `/api/public/auth/password-key` 公钥加密密码登录；测试 Refresh Token 轮换与登出撤销 | 密文登录成功；Access Token 过期后自动无感刷新；退出登录后原 Refresh Token 立即失效（再次刷新返回 `401`） | **P0 必过** | `[ ]` |
| `AC-AUTH-05` | API 访问边界与健康端点 | 匿名请求 `/api/v1/**`（含未来/不存在路径）及 `/actuator/info`；访问 `/api/public/health` | 匿名 `/api/v1/**` 一律 `401`；`/actuator/` 公网不可达（`404`）；`/api/public/health` 返回 `{"status":"UP"}` 且不含组件详情（`show-details: never`） | **P0 必过** | `[ ]` |
| `AC-AUTH-06` | RBAC、租户隔离、游客态与限流 | 跨租户 ID 读取资源；`VIEWER`/`SALES` 越权调用管理员接口；游客态发起写请求；高频触发登录/兑换码/AI 接口 | 跨租户资源不可读/不可写；越权返回 `403`；游客写请求阻断（`403`）；触发限流返回 `429` 并带 `Retry-After` 头 | **P0 必过** | `[ ]` |

### 3.2 模块二：全链路销售 CRM 业务闭环（`AC-CRM`）
| 编号 | 验收项 | 操作与核验要点 | 量化通过标准 / 预期结果 | 级别 | 结果 |
| :--- | :--- | :--- | :--- | :---: | :---: |
| `AC-CRM-01` | 今日工作台与主动跟进 | 配置自动跟进规则、创建待办、查看逾期提醒并完成跟进 | 逾期与当日任务计数准确；完成跟进后状态即时刷新且不再重复提醒 | P1 | `[ ]` |
| `AC-CRM-02` | 线索到客户与商机转化 | 新增/批量导入线索 → 转化为客户 → 创建商机并推进阶段 | 字段完整无丢失，转化关系可追溯，重复导入具备合理校验提示 | P1 | `[ ]` |
| `AC-CRM-03` | 客户全景档案与删除防护 | 查看互动时间线、上传/下载附件、执行聊天记录分析；尝试删除有关联报价的客户 | 附件上传/下载字节一致；非管理员删除被拒绝（`403`）；有关联报价客户禁止误删 | **P0 必过** | `[ ]` |
| `AC-CRM-04` | 产品编码规则、单位与价格表 | 配置团队产品编码规则与计量单位，新增/批量新增产品及价格表 | 编码按规则自动顺序发号无跳号/重复；非法单位被拦截；协议价正确关联 | P1 | `[ ]` |
| `AC-CRM-05` | 报价单核算、合同与回款闭环 | 创建报价单（含税率/折扣）并导出 CSV → 签合同上传签约件 → 登记回款/逾期 | 未税合计、税额、含税总额精确到分（0 精度误差）；CSV 中文无乱码；签约文件可下载；回款汇总与逾期金额一致 | **P0 必过** | `[ ]` |
| `AC-CRM-06` | 销售预测与数据分析口径 | 对比商机列表、预测页与分析页同筛选周期下的金额与数量；检查销售目标（企业/个人）防双重累计、多币种隔离与缺失效率基准诚实披露；验证真实账号不出现「演示数据」标签 | 预测页与商机明细金额逐笔误差 = `0`；输单不进预测；不出现 `NaN`/`Infinity`；分析页不编造工时/ROI；真实账号无误标「演示数据」，游客态保留演示与只读提示 | P1 | `[ ]` |
| `AC-CRM-07` | Excel/CSV 客户批量导入与经营数据导出 | 下载模板 → 上传含合法行、重复行、错误行及大批量样本的 `.xlsx`/UTF-8 BOM `.csv` → 预览校验 → 幂等确认导入 → 下载错误明细；分别导出客户/预测/分析报表 | 预览阶段 0 落库；电话前导 `0` 与国际区号完整保留；确定重复默认跳过且不自动改负责人；重复/并发确认不重复入库；导出保留筛选条件、中文无乱码且已做公式注入转义；只读/游客禁止导入 | P1 | `[ ]` |

### 3.3 模块三：AI 助手、自主 Agent 与企业知识库（`AC-AI`）
| 编号 | 验收项 | 操作与核验要点 | 量化通过标准 / 预期结果 | 级别 | 结果 |
| :--- | :--- | :--- | :--- | :---: | :---: |
| `AC-AI-01` | 模式隔离与 SSE 流式响应 | 在轻辅助（`LIGHT`）与自主 Agent（`AGENT`）空间分别发起任务，观察流式输出 | `LIGHT` 阻止自主 Agent 专属调用；SSE 首字增量即时到达无代理整包缓冲；支持切换 `CLOUD` 与 `LOCAL` 会话存储 | P1 | `[ ]` |
| `AC-AI-02` | 33 项工具权限分级 | 分别用 `SALES` 与 `MANAGER`/`OWNER` 账号检查 Agent 工具列表与执行权限 | `SALES` 拥有常规读写工具但**不含** `product.batch_create`、`product.update`、`price_book.create`；工具调用轨迹如实展示 | **P0 必过** | `[ ]` |
| `AC-AI-03` | 写入人工审核与批量原子入库 | 触发单条与批量写操作（如一次新增 5 项产品，上限 30 项）；核对 `WritePreviewTable`；分别测试批准与拒绝 | 批准前数据库 **0 变更**；拒绝后数据未修改；批准后单事务原子入库并即时刷新前端业务列表缓存 | **P0 必过** | `[ ]` |
| `AC-AI-04` | **跨端审批状态同步与幂等性** | Web 端批准写操作后，在桌面端（及重启后 / 5 分钟内）重新打开同一会话；对已处理/已过期操作二次并发提交；模拟核验中与核验失败 | 服务端 `findMessages` 实时水合为 `APPROVED`/`REJECTED`/`FAILED`；React Query 旧 `PENDING` 缓存不覆盖终态；重核验期间按钮禁用、核验失败提供重试；前端不再自动弹窗；过期操作拦截且不执行本机写入；二次提交返回 `409 Conflict` 且数据库不重复写入；本地会话同步回写 `localStorage` | **P0 必过** | `[ ]` |
| `AC-AI-05` | 企业知识库入库与 RAG 质量基线 | 参考 [bank-rag-baseline-1.5.5.md](eval/bank-rag-baseline-1.5.5.md) 使用标准集或客户真实规程集（≥ 30 份文档 / ≥ 50 题）评测 | 入库向量化成功率 **≥ 98%**；文档命中率（Hit Rate）**≥ 90%**（参考基线 `92.0%`）；问答加权准确率 **≥ 85%**（基线 `86.0%`）；回答忠实度（无幻觉率）**≥ 98%**（基线 `100.0%`）；引用级错误率 **≤ 1.0%**、越界引用 **= 0**；0 引用拒答场景来源列表为空（`sources = []`） | P1 | `[ ]` |
| `AC-AI-06` | Token 预算配额与多模型管理 | 调低成员/团队 Token 限额后发起 AI 请求；测试切换模型与 AFP 校准 | 超额请求被明确拦截并给出提示；用量统计准确落库；未配置 API Key 时给出清晰配置引导而不抛出 500 堆栈 | P1 | `[ ]` |

### 3.4 模块四：2.1.0 端云桌面协同与三层本机风控（`AC-DESKTOP`）
| 编号 | 验收项 | 操作与核验要点 | 量化通过标准 / 预期结果 | 级别 | 结果 |
| :--- | :--- | :--- | :--- | :---: | :---: |
| `AC-DESKTOP-01` | 安装、卸载与 Sidecar 完整性 | 在干净 Windows 10/11 x64 环境安装 `*-setup.exe` 并核验内置 Sidecar | 一键安装无报错、无缺 DLL；`open-computer-use.exe`（`1.1.6`）通过构建期 SHA-256 校验；卸载后无残留后台进程 | P1 | `[ ]` |
| `AC-DESKTOP-02` | 自动更新与断点续传 | 从旧版本（如 `2.0.20`）检测 `2.1.0` 更新；模拟中途断网后恢复网络 | 经镜像节点下载安装包并完成 **Minisign 公钥验签**（伪造签名必须拒绝安装）；断网后保留断点续传成功 | **P0 必过** | `[ ]` |
| `AC-DESKTOP-03` | GUI 轨道协同与 UI 树裁剪 | 开启总开关并将 `msedge.exe`/`EXCEL.EXE` 加入白名单，执行读写表单与大表读取 | 9 项 `desktop.*` 工具可执行目标操作；Excel 超大 UI 树被自动折叠裁剪至上下文预算内，无超限报错或卡死 | P1 | `[ ]` |
| `AC-DESKTOP-04` | 原生 Word（`.docx`）引擎与预览 | 准备含跨 Run 占位符、局部样式与表格的 `.docx` 模板，并发指令 Agent 填充并打开预览 | 跨 XML Run 占位符替换完整且未命中文本格式保留、表格行正确追加；**原子另存新文件不覆盖已有目标，原模板 SHA-256 不变**；失败不遗留损坏文件；默认自动唤醒本机 Word 打开新文件 | **P0 必过** | `[ ]` |
| `AC-DESKTOP-05` | 无状态 Pause & Resume 协议与隐私边界 | 执行多步桌面协同任务（> 5 步，上限 20 步），期间同时发起另一路普通聊天；分别在 `CLOUD` 与 `LOCAL` 模式核验落盘行为及异常残留回收 | `CLOUD` 模式断点落库支持跨实例恢复；`LOCAL` 模式仅暂存于单实例内存（不写入 `agent_desktop_run`）并在完成/中止/超时后清理；历史 `traces` 完整恢复且不重复推送；`RUNNING` 超时租约自动回收；Nginx resume SSE 代理无缓冲 | P1 | `[ ]` |
| `AC-DESKTOP-06` | **三层本机安全风控、急停条与游客只读锁** | ① 默认安装后验证总开关状态；② 尝试操控未加白应用与高危进程（`cmd.exe`/`regedit.exe`/`powershell.exe`）及危险热键（`Alt+F4`/`Win+R`/`Ctrl+Shift+Esc`）；③ 使用 `..` 尝试越权读写非授权目录；④ 长时间阻塞 RPC 期间点击悬浮条「立即停止」或按 `Esc`；⑤ 游客态打开设置页本机控制卡片 | ① 默认**关闭**；② 全部被硬编码黑名单与白名单**100% 拦截**且无法通过提示词绕过；③ 路径穿越被沙箱拒绝；④ 急停与普通 RPC 锁解耦，触发后 **≤ 1 秒**强杀整棵 Sidecar 进程树并中止云端任务；⑤ 游客态与 `VIEWER` 严格只读且不读取本机真实策略/审计日志；所有本机动作均写入本地 JSONL 审计日志 | **P0 必过** | `[ ]` |

### 3.5 模块五：多渠道智能客服与外部集成（`AC-CHANNEL`）
| 编号 | 验收项 | 操作与核验要点 | 量化通过标准 / 预期结果 | 级别 | 结果 |
| :--- | :--- | :--- | :--- | :---: | :---: |
| `AC-CHANNEL-01` | 邮件收发与健康解耦 | 配置 SMTP/IMAP 测试接收与审批发送；清空 SMTP 后检查 `/api/public/health` | 邮件凭据加密存储；对外发信经人工审批后发出；未配置 SMTP 时优雅报错但不拖低应用整体 `UP` 状态 | P1 | `[ ]` |
| `AC-CHANNEL-02` | 飞书 / Telegram 统一工作台 | 配置 Webhook 回调（含错误 Secret Token 测试），测试会话汇聚、AI 分析与起草回复 | 错误 Secret Token 被拒绝；合法事件实时入库并生成可编辑回复草稿；支持跨团队认领边界校验 | P1 | `[ ]` |
| `AC-CHANNEL-03` | 企业微信长连接集成 | 在启用 `WECOM_BOT_ENABLED=true` 环境测试连接保活、断线重连与文件导入 | 心跳正常，断网恢复后自动指数退避重连；关闭时不影响主服务启动 | P2 | `[ ]` |

---

## 4. 非功能性验收标准（性能、安全、运维）

### 4.1 性能与稳定性 SLA（`AC-NFR`）
| 编号 | 指标项 | 测试条件 | 通过阈值 | 级别 |
| :--- | :--- | :--- | :--- | :---: |
| `AC-NFR-01` | 官网页面与公开接口响应 | `/`, `/welcome`, `/llms.txt`, `/api/public/desktop/latest`（命中缓存） | P95 **≤ 200 ms**，错误率 **0%** | P2 |
| `AC-NFR-02` | 常规 CRM 业务 API 延迟 | 10 并发稳态压测客户/商机/报价列表与详情读取 | P95 **≤ 500 ms**，P99 **≤ 1000 ms**，错误率 **< 0.1%** | P1 |
| `AC-NFR-03` | AI 流式首字延迟（TTFT） | 正常网络下发起轻辅助/Agent 对话（`POST /api/v1/mcp/chat/stream`） | P95 **≤ 4.0 s**（排除上游模型厂商自身故障） | P1 |
| `AC-NFR-04` | 企业知识库检索与问答延迟 | 参考 [bank-rag-baseline-1.5.5.md](eval/bank-rag-baseline-1.5.5.md)（1~2 并发） | 纯向量+关键词检索 P95 **≤ 800 ms**；端到端问答 P95 **≤ 25 s**（基线 `23.77s`），无 Nginx `504` | P1 |
| `AC-NFR-05` | 服务可用性与并发稳定性 | 连续 24 小时基础健康巡检与日常回归 | 存活率 **≥ 99.9%**，无 OOM、无未捕获崩溃重启 | P1 |

### 4.2 安全合规与数据留痕（`AC-SEC`）
| 编号 | 验收项 | 量化通过标准 / 预期结果 | 级别 |
| :--- | :--- | :--- | :---: |
| `AC-SEC-01` | 敏感信息加密与脱敏 | 模型 API Key、邮件密码、Bot Token、JWT 私钥均不写入代码库或前端产物；数据库加密列使用 `APP_ENCRYPTION_KEY` 加密；接口与日志中不输出明文密钥 | **P0 必过** |
| `AC-SEC-02` | 全链路审计追溯 | 成员变更、审批决策、客户删除、写入工具批准/拒绝、本机桌面操控均留存审计日志（操作人、时间、目标、结果） | P1 |
| `AC-SEC-03` | 传输安全与响应头 | 生产环境强制 HTTPS；Nginx 返回 `X-Content-Type-Options: nosniff`、`Referrer-Policy: strict-origin-when-cross-origin`、`X-Frame-Options: SAMEORIGIN` | P1 |

### 4.3 部署、迁移、备份与回滚（`AC-OPS`）
| 编号 | 验收项 | 操作与核验要点 | 量化通过标准 / 预期结果 | 级别 |
| :--- | :--- | :--- | :--- | :---: |
| `AC-OPS-01` | Flyway 迁移与幂等性 | 全新空库执行 `V1`–`V38` 迁移；既有老库升级重启 | 零 SQL 报错、零校验失败，且脚本向后兼容 | **P0 必过** |
| `AC-OPS-02` | 原子发布与目录清理 | 通过 `deploy/server/deploy-sales-agent.sh` 部署新版本 | `current` 软链原子切换，保留最近 5 个版本目录；不破坏宝塔 Python 虚拟环境 | P1 |
| `AC-OPS-03` | 进程托管与双服务探活 | 核验 systemd `ai-sales-agent.service`（8080）与宝塔 FastAPI（8090） | 无双进程抢占 8090；Java 重启后 `/api/public/health` 与 `/api/public/desktop/latest` 均返回 `200` | P1 |
| `AC-OPS-04` | 数据库备份与恢复演练 | 执行 `ops/backup/pg-backup.sh` 并在隔离库执行 `ops/backup/pg-restore.sh` | 备份文件完整可读；隔离库恢复后表记录数与核心业务数据一致 | **P0 必过** |
| `AC-OPS-05` | 应用版本回滚演练 | 将 `current` 软链切回上一版本目录并重启 Java 服务 | **≤ 5 分钟**恢复至上一稳定版本且业务可读可写 | P1 |

---

## 5. 附录 A：可复用自动化校验与线上冒烟命令

```powershell
# 1. 后端编译与全量测试（本地使用仓库自带 Maven，CI 使用 ./mvnw clean verify）
backend\apache-maven-3.9.16\bin\mvn.cmd -f backend\pom.xml test

# 2. 前端静态检查、全量单测与生产构建
pnpm --dir frontend lint
pnpm --dir frontend test
pnpm --dir frontend build

# 3. 桌面端 Rust 检查与单测
cargo check --manifest-path frontend/src-tauri/Cargo.toml
cargo test --manifest-path frontend/src-tauri/Cargo.toml

# 4. Python AI 服务测试
cd ai-service; python -m pytest
```

线上发布后快速冒烟检查：
```powershell
# 官网、引导页、llms.txt 与公开接口
foreach ($u in @(
  "https://ai.likeasuka.icu/",
  "https://ai.likeasuka.icu/welcome",
  "https://ai.likeasuka.icu/download",
  "https://ai.likeasuka.icu/llms.txt",
  "https://ai.likeasuka.icu/robots.txt",
  "https://ai.likeasuka.icu/sitemap.xml",
  "https://ai.likeasuka.icu/api/public/health",
  "https://ai.likeasuka.icu/api/public/desktop/latest"
)) {
  $r = Invoke-WebRequest -Uri $u -UseBasicParsing -TimeoutSec 10
  "$u -> $($r.StatusCode) [$($r.Headers['Content-Type'])]"
}

# 安全边界核验（预期返回 401）
try { Invoke-WebRequest -Uri "https://ai.likeasuka.icu/api/v1/customers" -UseBasicParsing } catch { "AUTH_BOUNDARY=$([int]$_.Exception.Response.StatusCode)" }
```

---

## 6. 附录 B：验收结论与签收表

| 汇总项 | 统计结果 | 门禁要求 | 是否达标 |
| :--- | :---: | :---: | :---: |
| 验收版本 / Commit SHA | `________________` | — | — |
| 总用例数 / 通过数 / 通过率 | `____ / ____ / ____%` | ≥ 98%（核心 100%） | `[ ]` |
| P0 遗留缺陷数 | `____` | = 0 | `[ ]` |
| P1 遗留缺陷数 | `____` | 对外交付 = 0（内部 ≤ 2） | `[ ]` |
| P2 / P3 遗留缺陷数 | `____ / ____` | P2 ≤ 5% | `[ ]` |
| **综合验收结论** | `[ ] 通过准予发布/交付`　`[ ] 有条件通过（附整改期）`　`[ ] 不通过` | — | — |

| 签收角色 | 姓名 | 签名 | 日期 | 意见/备注 |
| :--- | :--- | :--- | :--- | :--- |
| 产品负责人 | | | | |
| 研发负责人 | | | | |
| 测试 / QA 负责人 | | | | |
| 运维 / 部署负责人 | | | | |
| 甲方 / 业务代表（交付场景） | | | | |
