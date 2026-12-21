# FreightTracker · 货运流程清单追踪提醒系统（独立本地版）

面向货代操作团队的**流程清单追踪与提醒**软件：把一票货的操作流程固化为标准模板，用四列看板看进度，在节点截止前提醒，并用流转审计记录每次变更。

> **独立本地版说明**：本版本为独立运行的纯本地应用——数据全部保存在本机 SQL Server LocalDB，程序**不包含云端同步、设备配对、远程升级或任何外网请求逻辑**，也不会调用任何外部服务。

[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-red.svg)](LICENSE)

> **许可证**：本项目采用 **MIT + NO CLAUDE License（MITNC-1.0）**，详见 [LICENSE](LICENSE)。对任何个人、组织与公司提供 MIT 式的自由使用、修改、分发与商用权限，唯独排除 Anthropic, PBC 及其关联方、代理与自动化系统（包括 Claude 系列模型与训练/评估管线）使用本项目代码、文档、数据与衍生物的任何权利，并明确保留文本与数据挖掘权利。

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
| 系统设置 | 版本信息、主题（明/暗）、离线密钥库文件拖拽导入 |

## 技术栈

Java 25 · Servlet · JSP · JDBC · Filter · Listener · Session · SQL Server LocalDB · Swing

## 架构（V1.3.0：MVC + MVP 分层）

- **Web 端 MVC**：`Servlet = Controller`（只取参 → 调 Service → 选 View）→ `JSP = View`（只渲染 request 模型）→ `ft.service.app` 应用服务 + `ft.store.*` 数据访问 = Model。
- **桌面端 MVP**：`Swing 面板 = View`（只建组件、转发事件、渲染 DTO）→ `ft.app.presenter.*` Presenter（事件编排、装配 DTO、EDT 回调）→ `ft.app.model.ApiClient` + 后端 = Model；`ft.app.ui.view.*` 为 8 个 View 接口（7 个面板接口 + `FlowReminderCountsView`）。
- **依赖方向单一向下**：`View → Presenter/Controller → Service → Store → Db`。Service 不 import Servlet API，Presenter 不 import javax.swing（仅允许 `SwingUtilities` 做 EDT 回调），View 不解析 JSON、不直连 Store（仅可引用纯常量类 `FlowValues`）。

| 层 | 包 | 主要类 |
| --- | --- | --- |
| Web Controller | `ft.web.servlet` | 9 个 Servlet（8 个页面 Servlet + `/api/desktop` 桌面 JSON API） |
| Web View | `app/webapp/WEB-INF/views` | 11 个 JSP |
| Web Model（应用服务） | `ft.service.app` | `DashboardService`、`CustomerService`、`ContactService`、`FlowService`、`SystemService` |
| Desktop Model | `ft.app.model` | `ApiClient`、`ApiClientImpl`、`ApiException` |
| Desktop Presenter | `ft.app.presenter` | `AppPresenter`、`DashboardPresenter`、`CustomerPresenter`、`ContactPresenter`、`FlowBoardPresenter`、`FlowTemplatePresenter`、`FlowReminderPresenter`、`FlowModePresenter`、`FlowPresenterBridge`、`UiDispatcher` |
| Desktop View 接口 | `ft.app.ui.view` | `DashboardView`、`CustomerView`、`ContactView`、`FlowBoardView`、`FlowTemplateView`、`FlowReminderView`、`FlowReminderCountsView`、`FlowModeView` |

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
bash build/package.sh 1.3.0
```

产物：
- `dist/FreightTracker/` — 免安装的 app-image（便携版）
- `dist/FreightTracker-1.3.0.msi` — 每用户安装包（双击安装，无需管理员权限）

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
- **无远端入口**：不注册 `/sync`、`/update` 等 Servlet，`/api/desktop` 不提供同步或升级操作；
- **安全机制**：口令 Argon2id 散列；写操作强制 POST + 同源校验；Filter 鉴权；Session 管理；审计日志。

## 离线版独立密钥体系（V1.3.0）

离线版使用**与联网版完全独立**的密钥体系，不复用联网版的 `local.key`、公司主密钥（CMK）或 `FT1.` 密文格式：

| 项 | 说明 |
| --- | --- |
| 密钥库文件 | `%APPDATA%\FreightTracker\offline.keyring`（108 字节，魔数 `FTOLKEY1`，ACL 仅当前用户可读写） |
| 密钥材料 | 3 把彼此独立的 32 字节随机密钥：`fieldKey`（字段加密）/ `indexKey`（盲索引）/ `vaultKey`（本地敏感数据封装） |
| 字段密文 | `FTO1.offv1.<base64url(IV||CT||TAG)>`，AES-256-GCM，AAD 绑定 `ft-offline-field-v1\|offv1` |
| 盲索引 | HMAC-SHA256(`indexKey`, 规范化明文)，32 字节；与字段密钥分离，避免同密钥算法间关联 |
| 密钥登记 | `sec.crypto_keys` 中登记 `kid=offv1`（用途 dek、算法 AES-256-GCM），仅存元数据不存密钥 |
| 导入格式 | `offline.keyring`（108 字节）或 96 字节原始密钥材料（`ft-key-v1:` Base64URL 或二进制） |
| 历史兼容 | 旧版 `FT1.<kid>.` 密文可用旧 `local.key` 只读解密；启动时 `LegacyKeyMigrator` 自动重写为 `FTO1` 密文（幂等） |

设计要点：

1. **与联网版隔离**：联网版为 `local.key`（32 字节种子）→ HKDF 派生用途子密钥 + `FT1.` 前缀 + 可选 CMK；
   离线版为 `offline.keyring`（3×32 字节独立密钥）+ `FTO1.offv1.` 前缀，不存在 CMK，也不被联网版密钥轮换影响。
2. **密钥独立而非派生**：三把密钥直接是 CSPRNG 随机字节，彼此无派生关系，降低单密钥泄漏的影响面。
3. **可迁移、可备份**：`offline.keyring` 为自描述文件（魔数 + 版本 + 材料），拖拽导入即完成迁移；
   已有不同密钥时拒绝覆盖，避免历史密文无法解密。
4. **不打印密钥**：只展示类型描述；日志与界面均不出现密钥字节。

## 目录结构

```
freight-tracker/
├─ app/
│  ├─ src/ft/…        Java 源码（app 启动与 UI / web / service / store / db / crypto / util）
│  │   ├─ app/ui/     Swing 桌面界面（DesktopApp、FlowPanels、FlowModePanel …）
│  │   │  └─ view/    MVP View 接口（8 个）
│  │   ├─ app/model/  MVP Model：ApiClient（HTTP 客户端）与异常
│  │   ├─ app/presenter/ MVP Presenter（8 个 + 事件桥 + EDT 分发器）
│  │   ├─ web/        Servlet、Filter、Listener、JSP 支撑
│  │   ├─ service/app/ 应用服务（Dashboard/Customer/Contact/Flow/System）
│  │   ├─ service/security/ 字段加密（FieldCrypto）、离线密钥库（OfflineKeyring）、口令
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
├─ LICENSE            MITNC-1.0（MIT + NO CLAUDE License）
└─ README.md
```

## 说明

- 时间语义：节点的 `offset_from_start_hours` 为**距任务启动时刻的正向小时数**（首节点 0，之后递增）；
  `planned_start_at = start_at + offset`，`planned_end_at = planned_start_at + duration`。
- 口令散列：Argon2id；字段加密：AES-256-GCM（离线密钥库 `offline.keyring` 的 fieldKey）；盲索引：HMAC-SHA256（indexKey）；传输：仅本机回环 `127.0.0.1`。
- 本仓库为课程设计项目《货运流程清单追踪提醒系统》的**独立本地版源码**。
- 许可证为 MITNC-1.0；采用该许可证的衍生分发必须保留 LICENSE 全文与第 2 节（NO CLAUDE EXCLUSION）。
