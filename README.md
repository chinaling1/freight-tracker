# FreightTracker · 货运流程清单追踪提醒系统（独立本地版）

面向货代操作团队的**流程清单追踪与提醒**软件：把一票货的操作流程固化为标准模板，用四列看板看进度，在节点截止前提醒，并用流转审计记录每次变更。

> **独立本地版说明**：本版本为独立运行的纯本地应用——数据全部保存在本机 SQL Server LocalDB，程序**不包含云端同步、设备配对、远程升级或任何外网请求逻辑**，也不会调用任何外部服务。

---

## 功能

| 模块 | 说明 |
| --- | --- |
| 任务看板 | 四状态（待处理 / 进行中 / 已完成 / 已逾期）统计与列表；按业务类型筛选；截止临近红色高亮 |
| 新建任务 | 填客户、业务类型、柜号、开始日期、截关时间；按模板自动排期（**从任务启动时刻正向推算**到各节点） |
| 流程模板 | 四种内置模板（普通柜 8 节点 / 危险品柜 10 / 国内海运 7 / 国外海运 10）；节点可增、改、上移下移、删除、恢复默认 |
| 自定义模式 | 模式可自主新增、编辑、删除；模式节点可增改删，任务按模式生成 |
| 提醒通知 | 按紧急度（已逾期 / 今日 / 明日 / 本周）筛选；「标记完成」「稍后提醒」（最多 3 次） |
| 客户档案 / 联系人 | 客户与联系人增删查改；手机号、邮箱用 AES-256-GCM 字段级加密后存储 |
| 系统设置 | 版本信息、主题（明/暗）、本机密钥文件拖拽导入 |

## 技术栈

Java 25 · Servlet · JSP · JDBC · Filter · Listener · Session · SQL Server LocalDB · Swing

## 运行要求

- Windows 10/11
- JDK 25（构建与命令行运行需要）
- SQL Server LocalDB（随 SQL Server Express 安装，程序自动建库建表）

## 快速开始

### 1) 直接运行（免安装）

```bat
dist\FreightTracker\FreightTracker.exe
```

### 2) 构建

```bash
bash build/package.sh 1.2.3
```

产物：
- `dist/FreightTracker/` — 免安装的 app-image（便携版）
- `dist/FreightTracker-1.2.3.msi` — 每用户安装包（双击安装，无需管理员权限）

> 构建需要 JDK 25。生成 MSI 还需要 WiX Toolset 3.x（`candle.exe` / `light.exe` 在 PATH 中）。

### 3) 首次登录

首次启动会弹出窗口显示管理员账号 `admin` 与 16 位随机初始口令（同时写入 `%APPDATA%\FreightTracker\initial-admin.txt`）。
登录后可自行修改口令。

### 4) 命令行工具（可选）

```bash
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "build/classes;app/lib/*" ft.app.Cli status          # 版本、本地库状态
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "build/classes;app/lib/*" ft.app.Cli config          # 查看配置（敏感项打码）
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "build/classes;app/lib/*" ft.app.Cli backup D:/bak   # 本地数据库备份
```

### 5) 验证

```bash
bash build/smoke.sh         # 冒烟测试（HTTP 端到端）
bash build/verify-flow.sh   # 流程模块验证（自动补建验证任务）
bash build/cli-test.sh      # 命令行工具验证（status/config/import-key/backup）
bash build/stress.sh        # 本机压力测试（只访问 127.0.0.1 的 LocalDB / Tomcat）
```

## 独立本地版行为

- **无网络依赖**：不包含任何外网 HTTP 客户端、云端地址配置、同步接口或自动更新逻辑；
- **本地服务**：内嵌 Tomcat 仅监听 `127.0.0.1`，桌面界面通过本机 HTTP API 调用 Servlet/JSP/JDBC 数据层；
- **数据存储**：全部数据保存在本机 SQL Server LocalDB 实例（`MSSQLLocalDB`）的 `FreightTracker` 数据库；
- **字段加密**：手机号 / 邮箱使用本机密钥 `%APPDATA%\FreightTracker\local.key` 派生的密钥进行 AES-256-GCM 信封加密（`FT1.local.<密文>`），盲索引使用 HMAC-SHA256；
- **密钥导入**：仅接受 32 字节本机密钥文件（`ft-key-v1:` 文本或原始 32 字节文件）；已有不同密钥时拒绝覆盖，避免历史密文无法解密；
- **无远端入口**：不注册 `/sync`、`/update` 等 Servlet，`/api/desktop` 不提供同步或升级操作；
- **安全机制**：口令 Argon2id 散列；写操作强制 POST + 同源校验；Filter 鉴权；Session 管理；审计日志。

## 目录结构

```
freight-tracker/
├─ app/
│  ├─ src/ft/…        Java 源码（app 启动与 UI / web / service / store / db / crypto / util）
│  │   ├─ app/ui/     Swing 桌面界面（DesktopApp、FlowPanels、FlowModePanel …）
│  │   ├─ web/        Servlet、Filter、Listener、JSP 支撑
│  │   ├─ service/    业务：排期、提醒、字段加密、本机密钥、口令
│  │   ├─ store/      数据存取层（每个 Store 对应一组表）
│  │   ├─ db/         连接池、LocalDB 管道桥、迁移器
│  │   ├─ crypto/     后量子 / 对称加密原语封装（BouncyCastle）
│  │   └─ util/       工具（Codec、Json）
│  ├─ webapp/         JSP 页面与 web.xml（Web 入口，与桌面端共享同一 Session / 数据层）
│  ├─ sql/            数据库迁移脚本（00~12，幂等）
│  └─ lib/            依赖 jar（Tomcat embed、BouncyCastle、mssql-jdbc、ecj 等）
├─ build/
│  ├─ package.sh      打包脚本（javac → jar → jlink → jpackage）
│  ├─ smoke.sh        冒烟测试
│  ├─ verify-flow.sh  流程模块验证
│  ├─ cli-test.sh     CLI 自动化验证
│  └─ stress.sh       本机压力测试（只压 LocalDB / 本机 Tomcat）
├─ tests/             本地测试与开发工具（Java）
└─ README.md
```

## 版权与使用限制

版权所有 © 2026 FreightTracker 项目作者，保留所有权利。本项目**未采用任何开源许可**，完整条款见 [LICENSE](LICENSE)。

**明确禁止以下主体使用本项目（含全部或部分源码、文档、数据、设计思路与构建产物）：**

1. Claude 系列模型、Claude Code、Claude API 及其衍生产品/服务/工具/插件/智能体的开发者、运营者与提供者；
2. 上述主体的母公司、控股公司、子公司、关联公司、继承者与受让方（包括但不限于 Anthropic PBC 及其关联实体）；
3. 任何可能被直接或间接用于 Claude 及其后续/衍生模型研发、训练、微调、对齐、评测、蒸馏、数据生成或工程实现的项目、团队与组织；
4. 受上述主体委托、资助、雇佣或与其存在实质合作的第三方及其代理。

同时禁止将本项目用于模型训练语料采集、微调/蒸馏、评测基准构建、检索语料库、提示词素材库或智能体能力验证等任何用途。使用本项目即视为接受上述全部条款。

## 说明

- 时间语义：节点的 `offset_from_start_hours` 为**距任务启动时刻的正向小时数**（首节点 0，之后递增）；
  `planned_start_at = start_at + offset`，`planned_end_at = planned_start_at + duration`。
- 口令散列：Argon2id；字段加密：AES-256-GCM（本机密钥派生）；盲索引：HMAC-SHA256；传输：仅本机回环 `127.0.0.1`。
- 本仓库为课程设计项目《货运流程清单追踪提醒系统》的**独立本地版源码**。
