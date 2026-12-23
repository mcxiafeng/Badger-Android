# Badger - AI Agent 开发指南

## 规则入口与 UI 任务

本文件保留当前客户端的工程约束。工作区入口见 [AGENTS.md](../AGENTS.md)。涉及页面、组件、文案、图标、弹窗或布局时，先读 [UI 规范](docs/ui-spec.md)、[页面规格](../docs/PAGE_DESIGN_SPEC.md)、[产品策略](../docs/PRODUCT_STRATEGY_DECISIONS.md)，再按 [UI Agent 工作流](../docs/ai/BADGER_UI_AGENT_WORKFLOW.md) 选组件并执行 [质量门禁](../docs/ai/UI_QUALITY_GATES.md)。组件选型、参考应用、回归案例和冲突处理见工作区入口。

新版 UI 规范替代旧视觉模板；业务、隐私和数据库兼容约束继续有效。UI 视觉验收可用截图或目视，行为验收须结合实际操作、语义、关键状态、数据或日志。产品建议不等于已实现能力。当前构建仅接入 :app，Miuix 全家 0.9.5-rc01 + compose 1.13 家族（2026-11-27 起，AGP 9.1.1 / Gradle 9.4.1 / AGP 内置 Kotlin、KGP 2.3.0 经根 buildscript classpath 声明、不再需要版本固定策略，见 [AGP9 与 Miuix 0.9.5 升级记录](docs/upgrade-agp9-miuix-0.9.5.md)）、Hilt，以实际 Gradle 配置和源码为准；不要照套件历史架构描述切换 Koin、启用 iOS 或迁移数据库。

## 功能完成标准与分支合并规则

### 1. 基本原则

- 主分支必须始终保持可构建、可集成。
- 所有功能优先在独立分支开发，不直接向主分支提交。
- 不以代码编写完成、编译成功或 Agent 自我判断作为合并依据。
- 区分阶段性交付、功能整体完成和正式发布。
- 优先小批量、可独立验证的阶段性合并，避免长期持有巨大分支。

### 2. 阶段性交付标准

一个功能不必全部完成才能合并。

当某个阶段满足以下条件时，可以提交合并：

- 本阶段目标已经实现。
- 已经形成独立、有明确价值的能力。
- 核心行为符合约定。
- 不会破坏已有功能、数据和接口契约。
- 必要的风险验证已经通过。
- 未完成的后续工作已经明确记录。
- 未开放的功能有可靠的隔离机制。

不能将空壳、模拟成功、未实现入口或无法解释的临时逻辑当作阶段性交付。

### 3. 功能整体完成标准

当需求中的所有必要能力均已实现，核心业务流程完整，异常处理合理，相关文档和验收条件完成时，才能标记为 Completed。

不得将阶段性合并等同于整个功能完成。

### 4. 正式发布标准

正式发布必须额外满足：

- 完整功能验收通过。
- 已知阻断性问题处理完毕。
- 关键业务流程和数据一致性得到验证。
- 发布版本对应明确的 Git Commit。
- 发布说明和已知限制完整。
- 经过授权的维护者确认。

### 5. 分支与 PR 规则

- 一个分支只负责一个主要功能、修复或重构目标。
- 优先采用短生命周期分支。
- 大功能拆分为可独立集成的阶段。
- 尚未完成的功能默认不向用户开放。
- 每个 PR 必须说明完成内容、未完成内容、影响范围和验证证据。
- 涉及破坏性 API、数据库结构或跨仓库契约变更时，必须协调相关仓库。
- 用户确认提交或要求收尾后，默认连续执行：**commit 功能分支 → push 功能分支 → 合并到主分支 → push 主分支 → 核对远端合并结果 → 删除本地及远端功能分支**；不在已授权的各步骤间重复询问。用户明确“只提交”“不推送”“暂不合并”时以其限制为准。
- 提交前核对改动归属、更新日志和必要验证；合并前同步远端主分支，禁止覆盖用户未提交改动或强推主分支。若受保护分支要求 PR，遵循仓库规则，不绕过检查。
- 仅在远端主分支确实包含本次提交、集成验证通过后删除功能分支；本地使用 `git branch -d`，远端只删除本轮已合并分支。有未合并内容、冲突或检查失败时保留分支并报告阻塞。
- 分支收尾不等于正式发布；发布仍需单独满足发布规则与授权。

### 6. Agent 职责

Agent 必须主动判断当前修改属于：

- 尚在开发，不适合合并。
- 已达到阶段性交付标准，可以合并。
- 整个功能已经完成。
- 已达到正式发布标准。

不得为了尽快合并而降低标准，也不得为了追求不必要的完美而无限延长分支生命周期。

发现不满足合并条件时，明确列出阻塞项及其原因。

## 项目概述

Badger 是一款 Android 电子名片夹应用，核心功能：扫码存联系人、管理数字名片、NFC 写入。全中文 UI，数据本地存储。

## 技术栈

| 层级      | 技术选型                                                                       |
| --------- | ------------------------------------------------------------------------------ |
| 语言      | Kotlin，Java 21                                                                |
| UI        | Jetpack Compose + Miuix（MIUI 风格组件库）                                     |
| 架构      | MVVM + Use Cases（轻量 Clean Architecture）                                    |
| DI        | Hilt（KSP 注解处理）                                                           |
| 数据库    | Room（版本以 `data/AppDatabase.kt` 的 `@Database` 为准，18 实体，含 FTS4 全文检索） |
| 图片      | Coil 3                                                                         |
| 分页      | Paging 3                                                                       |
| 相机/扫码 | CameraX + WeChatQRCode + ML Kit Chinese                                        |
| 网络      | OkHttp                                                                         |
| NFC       | ReaderMode（标签读写）+ ForegroundDispatch（HCE 场景收系统分发，FLAG_MUTABLE） |
| 导航      | Miuix Nav（`NavDisplay` + `NavController`，miuix-nav）                        |

## 项目结构

```
app/src/main/kotlin/top/mcxiafeng/badger/
├── BadgerApplication.kt      # @HiltAndroidApp
├── MainActivity.kt            # @AndroidEntryPoint, edge-to-edge
├── App.kt                     # Miuix NavDisplay 宿主：MainTabs(4 Tab) + 各路由页面
├── AppViewModel.kt            # 根 ViewModel（账号上下文等）
├── AppTheme.kt                # Miuix 主题（强调色压暗规则）
├── ai/                        # AI 标签生成（DeepSeek）
├── data/                      # 数据层
│   ├── Models.kt / Daos.kt    # Room 实体与 DAO（version 见 AppDatabase.kt）
│   ├── AppDatabase.kt         # @Database
│   └── repository/ account/ sync/ backup/ todo/ cache/
├── di/                        # Hilt 模块（Database/Data/Network/Image 等）
├── domain/                    # Use Cases（纯业务逻辑）
├── network/                   # 网络层
│   ├── adapter/               # 11 个 PlatformAdapter + Registry
│   ├── auth/ core/ sync/      # 账号认证、服务器、同步 API
│   └── ShortLinkService.kt   # short.io API
├── nfc/                       # HCE 协议（BadgerProtocol、Type4Ndef）
├── ocr/                       # OCR + AI 识别 + 平台字段注册表
├── pages/                     # UI 页面（按功能分包）
│   ├── card/ person/ scanner/ settings/
│   ├── account/ auth/ search/ server/ setupguide/
│   ├── social/                # 我的名片 + NFC
│   └── todo/ update/
├── ui/                        # 通用 UI
│   ├── FloatingNavBar.kt      # 液态导航栏（浮动胶囊底栏）
│   ├── components/            # 头像、对话框、空状态、搜索框等
│   ├── designsystem/           # 设计令牌（BadgerDesignTokens 等）
│   ├── glass/                 # 页面骨架、顶栏、玻璃管线、弹出层、顶部效果
│   └── navigation/            # Route、RouteNavigation、NavBarConfig、SearchNavigation
└── utils/                     # 工具类（拼音、颜色、HTTP 等）
```

## 架构模式

### MVVM + Use Cases

- **UI 层**：Compose Screen + ViewModel（`@HiltViewModel` + `@Inject`）
- **ViewModel** 暴露 `StateFlow<UiState>`，UiState 为 `@Immutable data class`
- **Domain 层**：Use Case 类，`operator fun invoke()`，纯业务逻辑
- **Data 层**：Repository 接口在 `data/repository/`，Impl 通过 Hilt `@Binds` 注入

### 架构边界（红线）

- **UI 层禁止直接访问 Repository**：所有数据操作必须通过 ViewModel，不得使用 `rememberXxxRepository()` 或 `EntryPointAccessors` 绕过 Hilt 注入
- **ViewModel 禁止暴露 Repository 给 UI**：Repository 必须为 `private`，UI 只能通过 ViewModel 的方法/StateFlow 获取数据
- **Composable 禁止包含业务逻辑**：数据库操作、网络请求、数据转换必须在 ViewModel/UseCase 中，不得在 `scope.launch(Dispatchers.IO)` 中执行
- **ViewModel 禁止持有 Activity 引用**：方法参数不得为 `Activity` 类型；需要 Activity 操作时通过接口/callback 回传 UI 层

### 导航

- Miuix Nav（miuix-nav）：`App.kt` 用 `NavDisplay` 渲染，`Route`（`@Serializable sealed class : NavKey`）定义路由（MainTabs、Scanner、ContactDetail 等）
- `RouteNavigation.kt` 提供 `pushUnique` / `replaceUnique`；搜索页有独立的 `SearchNavDisplay`
- 栈底 `Route.MainTabs` 是 `HorizontalPager` 的 4 个主 Tab；被覆盖页面保持在 composition 中，转场由 NavDisplay 的连续深度动画驱动（`NavTransition`，见 `App.kt` 顶部注释）
- Miuix NavDisplay 为每个 entry 提供独立 ViewModelStore：页面内 `hiltViewModel()` 拿不到 App 根 VM，跨页共享 VM 必须在 App() 根创建并逐层显式传参

### 平台适配器模式

新增社交平台需要：

1. `PlatformFields.kt` 添加 `PlatformFieldDef`
2. 创建 `PlatformAdapter` 实现
3. `PlatformAdapterRegistry` 注册
4. 添加图标 drawable

QQ 昵称规则（2026-11-26 缺陷修复沉淀，验证函数在 `domain/PlatformNickname.kt`）：

- `QqAdapter` 只返回实际获取到的昵称；查询失败时昵称为空，QQ 账号及兜底头像仍保留
- 平台资料没有有效昵称和签名时返回空结果，不记作加载成功；仅获取签名而没有昵称时可后续重试
- 统一昵称验证供首页、二维码、资料加载和联系人同步复用：只拒绝当前 QQ 账号对应的完整生成名称（「QQ用户＋号码」），支持别名与仅链接账号；正常的「QQ用户昵称」不被前缀规则误删
- 首页显示顺序：有效的已保存平台昵称 → 有效的获取昵称 → 账号值 → 平台标签，不借用其他平台的名字；二维码保留全局姓名回退，同时过滤生成名称
- 联系人同步分别验证远端和已保存昵称，避免历史生成名称再次覆盖联系人姓名

## 构建配置

- `compileSdk = 37`, `minSdk = 26`, `targetSdk = 37`
- 四渠道及实际构建变体：Den（`den`，无混淆）、Foxfire（`foxfire`，混淆）、Trail（`trail`，混淆）、Hearth（`hearth`，混淆）；构建使用 JDK 21，旧 debug/release 变体禁用，不提供旧任务别名
- ABI 分包：`arm64-v8a`、`armeabi-v7a`、`x86_64`
- KSP 处理 Room 和 Hilt 注解
- 签名从环境变量读取：`KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`

---

- LinkTemplate 必须是 HTTPS URL（不能是 `mqq://`、`weixin://`、`tg://` 等自定义 scheme）。iOS 后台 NFC 仅识别 HTTPS URI record，自定义 scheme 写入 NFC 后在 iOS 不会跳转
- AI OCR 仅做 DeepSeek 预设

---

## 开发规范（必须遵守）

### 工作流程

1. **先看后做**：操作前先查看 `libdocs/`（Miuix 源码）和项目已有代码，了解已有组件
2. **理解后重写**：参考 libdocs 示例时理解其原理后用自己的方式重写实现，不要直接复制粘贴
3. **复用优先**：优先使用 Miuix 组件和 `Methods.kt` 等已有工具，不重复造轮子
4. **不动现有库**：不要修改项目已有的图标库、组件库等基础设施文件
5. **保持简洁**：严禁冗余代码；单 Composable 文件不超过 500 行（超 700 行必须拆分为 Page+Components+Dialogs）；单函数不超过 50 行；代码相同模式出现 2 次以上必须抽取通用函数
6. **日志调试**：关键逻辑加 `Log.d("当前类名Tester", ...)`，不凭猜测改代码

### 空状态 UI 规范

- 空列表页面显示简洁提示文字，居中显示，**禁止空列表可滚动**
- 空态说明缺少的真实内容，提供具体动作（如“添加圈友”）；根据任务选择入口和布局，遵循新版 UI 规范。
- 不要使用灰色占位符、复杂的空状态插图设计

### 创建联系人规范

- 创建联系人应复用 ContactDetailPage 的添加字段/平台能力（create-then-edit 模式），不要新建独立的表单页面

### 数据库迁移规范

- **重构代码时不得升级 Room 数据库版本号**，确保现有用户数据兼容。仅在模型字段变更时才升级版本
- **模糊搜索必须使用 FTS4**：`LIKE '%' || :query || '%'` 阻止索引使用，大数据集全表扫描。搜索查询应走 FTS 表而非 LIKE fallback

### 日志规范

- 所有新增逻辑必须加 `Log.d("当前类名Tester", ...)` 日志
- 关键分支、状态变化、异常捕获都要记录
- **禁止 `e.printStackTrace()`**：release 构建中 stderr 输出丢失，必须用 `Log.e("当前类名Tester", "xxx失败", e)` 替代
- **Why:** 用户要求"只要是你做的，全部都加日志方便排查问题"

### 自检清单（功能完成后）

1. 点击流程是否正常（modifier 冲突可能导致点击失效）
2. 导航是否正常（页面跳转后导航栏/返回键行为）
3. 对话框 UI 是否与项目风格一致
4. 排版/文字是否正确

### 代码风格

- 禁止全限定类名调用，必须先 import 再用短名
- 未获用户提交授权时，不自动 commit；收到提交／收尾授权后，按上方“分支与 PR 规则”完成提交、推送、合并和分支清理，不只停在 commit。
- 主 CI（ci.yml）只负责构建 APK，不跑测试；`room-migrations.yml` 在涉及数据库 schema、发布脚本或迁移的 PR 上运行 `tools/tests` 的 Python 测试和迁移测试类，手动运行见 docs/VERSIONING.md 第 8.3 节
- **魔法数字必须提取为命名常量**：防抖间隔、超时时间、HTTP 状态码等不得写裸数字，如 `SCAN_DEBOUNCE_MS = 500L`
- **错误处理禁止吞异常**：`catch (_: Exception)` 或 `catch` 返回 `null/false` 而不记录日志的行为禁止；至少 `Log.e` 记录，或用 sealed class 区分错误类型

### 版本发布

维护者操作步骤见 [docs/RELEASING.md](docs/RELEASING.md)，版本契约见 [docs/VERSIONING.md](docs/VERSIONING.md)，核心约束：

- **基础版本唯一来源为 `version.properties`**：`VERSION_NAME` 是产品语义版本，`VERSION_CODE_FLOOR` 是历史下限，不是实际 APK 版本号；不接受旧 VERSION_CODE 字段或 Alpha/Beta 序号。Gradle 与 `tools/release_channels.py` 使用相同日期规则生成分发版本。
- **历史基准**：以用户指定的 `Badger-1.0.0-beta-3-arm64-v8a-20260612-1203.apk` 为上一版，基础版本沿用 `1.0.0`。历史源码记录 versionCode=3、包名 `top.mcxiafeng.badger.beta`；尚未取得该 APK 二进制，不得将源码配置当作签名或覆盖升级验证。旧 Beta 属于真实历史分发；基础版本 1.0.0 不代表已批准或发布 Hearth 稳定版。
- **四渠道 DEN → FOXFIRE → TRAIL → HEARTH**：实际构建变体、任务和产物目录统一为 den/foxfire/trail/hearth。Den 为日常开发（.den、固定 code 3），独立于旧 Debug 安装，不自动跨包迁移数据；Foxfire 为每日前沿预览（.foxfire，固定 Tag `foxfire` 单条滚动更新，不按日累加）；Trail 为每周测试版（.trail）；Hearth 为手动正式发布（无包名后缀）。
- **主分支是唯一发布来源**。Foxfire 与 Trail 均由外部定时或手动 workflow_dispatch 触发（不依赖 GitHub schedule，高负载会延迟甚至丢调度），调用一次发一次。Foxfire 触发即以当时 master HEAD 为源，当天提交当天可发；versionCode 日期取源码提交所在自然日，同一天再次触发且 HEAD 已变化时按当日发布序号在版本名尾部递增（`.2`、`.3`……）并同步递增 versionCode 个位，同 HEAD 重复触发幂等跳过。Trail 读取滚动 Foxfire 清单，以最近已结束的周五为选期，使用窗口内最新成功日更的原 SHA 重建。
- **分发 versionCode = YYYYMMDD × 10 + 渠道位**。Foxfire=1、Trail=2、Hearth=3，日期分别取源码日、目标周五、正式发布日期。旧 Trail 周日计划和清单仍按原日期重验。按渠道/applicationId 单调递增，不同包名不互相阻断。同一期重跑必须校验既有清单，不覆盖公开版本；三个 ABI 共用版本。普通提交不自动改基础版本。
- **Hearth 必须手动明确发布**：Actions 输入版本必须与 master 的 VERSION_NAME 一致，`1.0.0` 仍必须用户明确批准。推送 Tag 不再直接触发发布。
- **预发布保护**：Foxfire/Trail 仅创建 prerelease，不占 Latest；只有 Hearth 可成为正式 Latest。发布前验证主分支来源、版本、三个 ABI、固定的签名证书 SHA-256 和 APK 内嵌信息；APK、来源清单、校验和、mapping.txt 上传并核对完整后才公开。Trail/Hearth 发布后不可覆盖；Foxfire 滚动条目每日覆盖更新（mapping 与校验和随之替换，旧日更映射不保留）属设计内行为，同日重跑幂等跳过，更早日期回填被拒绝。
- **变更说明**：合并实际功能变更时维护中文 [CHANGELOG.md](CHANGELOG.md)，工作流将所选提交中的记录写入发布说明，并附源 SHA、Foxfire 来源、release-manifest.json 和 SHA256SUMS；不得由定时任务伪造更新日志或自动提交版本号。
- **执行发布前**：核对版本文件、远程发布清单与 Tag；各渠道版本号不得回退或重用不同产物（Foxfire 按滚动单调校验）。未执行的远程构建/发布不得声称完成。QQ 推送工作流已取消。
- **人工配置**：Den CI 使用仓库 secret `DEN_KEYSTORE_BASE64` 固定开发签名；分发使用 `Action Key` 的签名 secrets、发布 token 和 `SIGNING_CERT_SHA256` 变量。默认 GITHUB_TOKEN 只读，RELEASE_TOKEN 仅用于发布步骤；Environment 审批发生在选源和构建前，配置审批后定时发布也会等待。
- APK 命名 `Badger-<版本名>-<code>-<渠道>-<abi>.apk`，artifact 按 ABI 分割；Den 保留 3 天，分发构建保留 30 天；mapping.txt 随 Release 保留（Foxfire 滚动覆盖，仅保留最新一份）。产品版本与 Room version 独立，历史数据迁移继续保留。

### 数据库版本合并（Room 版本 ≠ 产品版本）

Room 数据库 version（定义于 `data/AppDatabase.kt`，以文件为准，勿凭记忆判断）与产品版本独立管理，演进规则见 [docs/VERSIONING.md 第 10 节](docs/VERSIONING.md)。核心约束：

- **按公开发布和明确指定的历史基准保留迁移入口**。已公开发布的 Foxfire、Trail、Hearth、历史 Alpha/Beta，以及明确纳入兼容范围的历史版本，都保留到当前结构的迁移路径。
- **发版之间的中间数据库版本可以收敛**。本地开发和私下提供的 APK 默认不形成独立兼容版本。合并前核对 `app/schemas/`、迁移注册、Git 历史、CHANGELOG 和公开发布记录。
- **禁止 `fallbackToDestructiveMigration`、禁止清空数据库**。表重建保留原始数据并验证 FTS、外键和 `sqlite_sequence`。
- 删除已公开或明确受支持版本的迁移、重置数据库版本，必须先说明影响并获用户明确批准。

---

## Miuix 组件使用规范

### 点击/反馈

- Card 自带 `onClick`/`onLongPress` 参数，**不要在 modifier 上加 `combinedClickable`/`clickable`**，会冲突导致点击无响应
- 内部有可交互子组件时必须用无点击版 Card
- `LocalIndication` 全局注入 `MiuixIndication`（按压/悬浮/聚焦半透明覆盖层）
- `pressable` Modifier 整合 indication，内置 150ms 防误触延迟
- `SinkFeedback`（按压缩小）、`TiltFeedback`（3D 倾斜）可选反馈

### ArrowPreference

- **不可点击的纯信息展示行不得用 ArrowPreference**（箭头暗示可点击）
- 纯信息展示（版本号、构建日期等）用 `BasicComponent`
- 需要导航/弹窗/操作的行才用 ArrowPreference
- ArrowPreference 不可嵌套 combinedClickable

### 文字样式

- 优先用 `MiuixTheme.textStyles` 替代硬编码 `fontSize`+`fontWeight`
- 层级：title1(32sp) > title2(24sp) > title3(20sp) > title4(18sp) > subtitle(14sp Bold) > body1(16sp) > body2(14sp) > footnote1(13sp) > footnote2(11sp)

### 卡片间距

- 纵向间距不低于 12.dp，横向不低于 8.dp
- 优先用 `Arrangement.spacedBy(X.dp)` 或容器级 `padding`

### 弹窗/下拉

- **本项目历史回归约束：WindowDialog 使用 Pattern A**：`if (showXxx) { WindowDialog(show = true, ...) }`，然后通过外层 `if` 控制挂载/卸载
- Pattern B `WindowDialog(show = showXxx, ...)` 曾出现首帧不渲染；这是项目历史问题，升级或更换宿主时以锁版本源码与回归测试核实。
- `DialogLayout` 需手动套 `Box(fillMaxSize, contentAlignment = Center)` 居中
- `OverlayListPopup` 需放在 Scaffold 内部；菜单项禁用 `BasicComponent`，改用 `Box+clickable+Text`
- WindowDialog 内部无 Scaffold，需用 `WindowDropdownPreference` 替代 `OverlayDropdownPreference`（否则弹窗找不到 MiuixPopupHost 挂载点）

### 其他

- 图标目标统一为 Lucide；当前尚未声明 Lucide 依赖，兼容现有页面时复用已有图标映射。引入前核对依赖和名称，按页面/组件成组迁移，避免混用多套风格。
- `Color.Transparent` 的 RGB 是 (0,0,0)，`copy(alpha)` 渲染为半透明黑色。需要半透明主题色用 `MiuixTheme.colorScheme.surfaceContainer.copy(alpha=...)`
- `MiuixTextButton` 没有 content lambda，需要加载动画时改用 `Button`
- `MiuixCircularProgressIndicator` 没有 color 参数，用 `colors: ProgressIndicatorColors`
- `ToggleableState` 包路径：`androidx.compose.ui.state.ToggleableState`
- Miuix 已自带 `ColorPalette`（HSV 色格）和 `ColorPicker`（色相环+滑块）、`SnackbarHost`/`SnackbarHostState`（CardPage 已在用），无需升级版本即可使用

---

## 对话框规范

### 按钮

- 最多 2 个按钮（取消+确认），3 个太丑
- 单按钮按动作权重、容器宽度和可访问性决定宽度，不强制铺满；危险操作保留明确文字。

### flag 重置

- 所有 `showXxxDialog` 状态必须在三条路径都重置为 `false`：`onDismissRequest`、取消按钮、确认按钮
- 选项型对话框每个选项的 `onClick` 也必须重置 flag

### 选项型对话框

- 用 `BasicComponent` 列表 + `WindowDialog`，不需要 `DialogButtonRow`
- 点选项直接执行，点外部关闭

### 拍照处理中 Dialog

- `isProcessingPhoto` 时 Dialog `onDismissRequest` 置空 + `BackHandler` 拦截，防止误触关闭丢失拍照结果

---

## 布局规范

### 不得重叠

- 所有 UI 组件之间绝对不得出现视觉重叠
- 浮动组件必须考虑与其他组件的偏移
- 使用 `LocalFloatingBarBottomPadding` 等 CompositionLocal 传递高度信息

### FloatingToolbar 适配

- 主 Tab 页面的 `floatingToolbar` 槽必须用 `Box(modifier = Modifier.padding(bottom = LocalFloatingBarBottomPadding.current))` 包裹
- 二级页面不受影响

---

## Android/Compose 关键模式

### BackHandler

- 所有多选/编辑/特殊模式页面必须添加 `BackHandler(enabled = isInSpecialMode) { exitSpecialMode() }`
- 适用：多选模式、编辑模式、搜索展开状态、拍照处理中 Dialog

### CameraPreview

- 用 `rememberUpdatedState(isScanningPaused)` 缓存扫描暂停状态，不要作为 `LaunchedEffect` key
- `cameraProviderFuture`（lambda）作为 key 不稳定，Dialog 重组会导致相机重绑定

### NFC

- **标签读写必须用 ReaderMode**；ForegroundDispatch 仅用于 HCE 场景下收系统标签分发（见下条）
- **ForegroundDispatch"清空 Tag 数据"是历史误伤**：真实根因是 PendingIntent 用了 `FLAG_IMMUTABLE`（系统无法填入 Tag extras 返回 null），Android 12+ 改用 `FLAG_MUTABLE` 即可正常拿到 Tag。HCE 卡模拟开启且页面可见时启用 F-D 可把系统标签 intent 收进 App（否则弹浏览器/选择框）；F-D 与 ReaderMode 物理互斥，进 ReaderMode 前必须禁用 F-D。实现见 `pages/social/HceForegroundDispatch.kt` + `MainActivity.NfcIntentBus`
- 写入成功后延迟 3s 再 `disableReaderMode`

### API 陷阱

- short.io 更新链接用 POST（非 PATCH）
- Gson 解析 JSON 数字默认为 Double：`code: 0` → `0.0`
- B 站 API 返回结构是 `data.card.face`（非 `data.face`）；CDN 头像需 `Referer` 头
- `LaunchedEffect` 中 `Flow.collect` 是无限挂起，会阻塞后续调用；拆分为独立 `LaunchedEffect`

### Bitmap 内存管理

- **不能手动 recycle 展示中的 Bitmap**（被 `asImageBitmap()` 引用的 bitmap），否则 Compose Image 可能渲染已回收的 bitmap，导致 `Canvas: trying to use a recycled bitmap` crash
- 只有临时 bitmap（缩放中间产物、保存前的编码 bitmap）才 recycle，且必须在 `try/finally` 中回收，确保异常路径不泄漏
- SocialPage、AvatarComponents 等项目已有模式均不 recycle 展示中的 bitmap，依赖 GC 回收
- **状态变量中的 Bitmap 旧引用必须在赋值前回收**：`val old = state.value; state.value = newBitmap; old?.recycle()`，避免无主 Bitmap 等待 GC
- **ML Kit TextRecognizer 必须复用实例**：不得在每帧创建新 `TextRecognition.getClient()`，模型加载开销 50-100ms，应在页面级 `remember` 创建一次

### Color ↔ ARGB Long 转换

- Compose `Color` → Long 存入数据库时统一用无符号格式：`color.toArgb().toLong() and 0xFFFFFFFFL`
- Long → Color：`Color(longValue)` 两种格式都正确
- 平台品牌色（如 `0xFF12B7F5L`）是正数 Long，`Palette.Swatch.rgb` 是负数 Long，统一后避免同一颜色存为不同值

### 通用陷阱

- `hashCode() % array.size` 可能返回负数索引 → 加 `abs()`
- 协程线程：Toast 需在主线程，IO 操作切 `Dispatchers.IO`
- WindowDialog 切换（两个交替显示）会导致闪烁 → 在同一个内根据状态切换内容
- 拼音排序：Han-Latin Transliterator 返回带声调拼音，需 `Normalizer.NFD` 去声调
- `HttpUtil.downloadBitmap` 有额外 headers 时不使用内存缓存（避免缓存污染）
- `aspectRatio` + `padding` 交互陷阱：`fillMaxWidth().aspectRatio(1f).padding(horizontal=16.dp)` 会使内部容器变矩形。应将 padding 移到外层 Box，aspectRatio 保留在内层

### CameraX 资源清理

- 所有 CameraX 资源（flashlight、camera、analyzer）离开页面时必须通过 `DisposableEffect` 清理
- 手电筒在离开扫描页后不关是已知 bug，需 `DisposableEffect(Unit) { onDispose { camera?.cameraControl?.enableTorch(false) } }`
- **`Tasks.await()` 禁止阻塞 CameraX analyzer 线程**：ML Kit 文字识别必须用 `suspendCancellableCoroutine` 包装异步 API，不得同步阻塞帧处理

### Compose 状态管理

- **单 Composable 函数 `mutableStateOf` 不超过 10 个**：超 10 个必须拆分子组件，每个子组件只管理自己相关的状态
- **无关状态必须隔离到独立 Composable**：相机预览、扫描结果、对话框等独立 UI 区域各自成子组件，避免一个状态变化触发整页重组
- **Regex、Color 转换等计算必须在 `remember` 中**：不得在 Composable body 中每帧重新创建
- **`UiState` 必须标注 `@Immutable`**：确保 Compose 重组优化生效

---

## 协程与数据一致性

### Mutex 保护

- Repository 中的 read-modify-write 操作必须用 Mutex 保护：`contactMutex`、`userProfileMutex`、`collectionMutex`
- 多个协程同时修改同一数据时可能竞态导致覆盖

### 写前重读（防 stale snapshot）

- 更新 Contact/UserProfile/CardCollection 前，必须从 DB 重新读取最新数据，不能直接使用 UI state 中的快照
- 模式：`val latest = repository.getXxxById(id); repository.updateXxx(latest.copy(...))`

### 对话框状态管理

- 编辑对话框需要独立的状态变量（`showEditPlatformDialog` + `editingPlatform`），不要和新增对话框共用 `showAddPlatformDialog`
- 编辑初始化需要用一次性 flag（`editInitialized`），不能用 `mainInput.isEmpty()` 条件判断（用户清空输入会触发错误重填）
- `remember { mutableStateMapOf(...) }` 需要传入 key（如 `remember(currentCollectionIds)`），否则切换页面时不会重置

---

## AI OCR API 陷阱

- AI OCR 文字模式的超时时间必须和视觉模式一致（60s），否则慢模型（Qwen3-235B）会超时
- Gson `getAsJsonArray("choices")` 遇到 `"choices": null`（JsonNull）会抛 ClassCastException。必须先检查 `isJsonNull`
- SSE 流式响应 `HttpUtil` 无法解析：对 OpenAI 兼容接口必须在请求体明确 `"stream": false`

---

## 安全已知问题

- AI OCR API key 和 short.io API key 存储在明文 SharedPreferences（`ai_ocr_config.xml`、`short_link_settings`）
- `network_security_config.xml` 中 `cleartextTrafficPermitted=true` 在 `<base-config>` 中，对所有构建类型生效（包括 release）
- ProGuard 规则缺少 Gson TypeToken、OkHttp、Hilt 的反射 keep 规则，混淆构建可能崩溃（未核实，AGP 9.1 R8 strictFullMode 下需按 docs/upgrade-agp9-miuix-0.9.5.md 排查）

## Android 系统兼容性

- Android 16 "减弱模糊效果" 无障碍设置会静默禁用跨窗口模糊。当前 master 的玻璃效果走 `RenderEffect`（`ui/glass/GlassOptics.kt`），不经 `WindowManager` 跨窗口模糊；如后续恢复窗口模糊，必须在 API 31+ 检查 `WindowManager.isCrossWindowBlurEnabled`，不能只检查 SDK 版本
- 液态界面（玻璃按钮/菜单/弹窗）已拆分到 `liquid-glass-interface` 分支；master 保留液态导航栏、自定义 TopBar 与顶部渐隐（页面顶部模糊已移除）

---

## 已知 UI 问题

- 扫码添加的 QR 码在浅色模式下与卡片背景色有明显色差（环形边框），需在渲染时消除背景色差异
- `MiuixTextButton` 没有 `color` 参数，使用 `ButtonDefaults.textButtonColorsPrimary()` 获取主题色；默认是 secondaryVariant（中性色）
- `MiuixTheme.colorScheme.*` 属性只能在 `@Composable` 作用域内调用，不能在 `remember {}` 块内直接访问。需要时先 `val color = MiuixTheme.colorScheme.xxx` 再到 `remember` 中使用
- Miuix 的 colorScheme 使用 `onSurfaceVariantSummary` / `onSurfaceVariantActions`，不是 Material3 的 `onSurfaceVariant`
- `CollectionTheme.kt` 中 fallback 文字颜色 `Color(0xFF1C1B1FL)` 在暗色背景下不可见，需用主题感知颜色

---

## 构建环境

- KSP/Dagger 跨盘符构建可能失败（Gradle 缓存在 C: 但项目在 F:）。错误信息："this and base files have different roots"

---

## 已知性能问题

### 扫码预处理 GC 压力

- `QrCodeUtils.detectQrCodesFromBitmap()` 每帧创建 6+ 预处理变体 x 9 网格区域 x 2x 缩放，大量临时 bitmap 导致 GC

### 无 Baseline Profile

- 无 `BaselineProfile` 或 `Macrobenchmark` 模块。冷启动和首次导航无 AOT 预编译路径

已修复并移除的历史条目：AnimatedContent 转场 jank（导航已重写为 Miuix Nav）、HttpUtil 位图内存缓存无上限（缓存已移除）、AppNavigator 竞态（AppNavigator 已删除）、material-icons-extended 膨胀（当前实际使用 78 种图标）、`e.printStackTrace()`（已清零，红线仍禁止）。

---

## 代码质量红线（新增代码必须检查）

| 红线                                          | 说明                                                                        |
| --------------------------------------------- | --------------------------------------------------------------------------- |
| UI 层直接访问 Repository                      | 必须通过 ViewModel，不得 `rememberXxxRepository()` 或 `EntryPointAccessors` |
| ViewModel 暴露 Repository 为 public           | Repository 必须 `private`，UI 只看 ViewModel 的公开接口                     |
| Composable 中 `scope.launch(IO)` 执行 DB/网络 | 业务逻辑必须在 ViewModel/UseCase，Composable 只调 ViewModel 方法            |
| `e.printStackTrace()`                         | 必须用 `Log.e("当前类名Tester", msg, e)`                                    |
| `catch` 返回 null/false 不记录日志            | 至少 `Log.e`，或用 sealed class 区分错误                                    |
| 裸数字（500L、2000L）                         | 必须提取为命名常量                                                          |
| 单文件超 700 行                               | 必须拆分为 Page+Components+Dialogs                                          |
| 单函数超 50 行                                | 必须拆分或提取子函数                                                        |
| 相同代码模式出现 3 次                         | 必须抽取通用函数                                                            |
| `Tasks.await()` 阻塞 CameraX 线程             | 必须用协程包装异步 API                                                      |
| 临时 Bitmap 未在 finally 中回收               | `try/finally` 包裹，确保异常路径不泄漏                                      |
| ML Kit 每帧创建新实例                         | 必须页面级 `remember` 复用                                                  |
| `LIKE '%'                                     |                                                                             |
| ViewModel 方法接收 Activity 参数              | 改用接口/callback 回传 UI 层操作                                            |
| Application.onCreate 同步初始化重库           | OpenCV/WeChatQRCode 等必须懒加载                                            |

---

## 测试范围与停止规则

目标：用最小充分的验证证明本次修改正确，控制新增测试和重复执行。

### 选择验证

- 根据本次改动的实际影响选择检查，不按文件数、函数数或代码行数机械补测试。
- 优先复用已有测试，其次补充关键场景，最后才新建测试。
- 新增测试必须能指出一个实际可能发生、且现有验证尚未覆盖的错误。
- 普通文案、样式和低影响可逆修改，默认不新增单元测试；采用适合的页面或交互验证。
- 布局和动画修改必须检查实际效果，不能用源码字符串断言代替。
- 金额、权限、状态转换、数据迁移等修改，应验证相关关键规则和失败路径。

### 执行范围

- 默认运行受影响的测试；影响不明确时，先查依赖，再扩大到模块或使用方。
- 只有存在全局影响、明确遗漏风险或必需检查要求时，才运行全量验证。
- 执行前检查组合命令，避免重复执行其已包含的类型检查、测试和构建。
- 修复失败后优先重跑失败项及直接关联项，不在每次小修改后重跑全项目。
- 相关代码、测试、依赖、配置和环境未变时，复用已有通过结果。
- 多 Agent 共享验证结果，避免无理由重复运行同一套检查。
- 一次性验证使用运行后退出的模式，避免误入持续监听。
- 环境或网络已确认不可用时，不原样反复重试；保留未验证项。

### 停止条件

- 需求已验证、重要风险已覆盖、必需检查已完成后，立即停止追加可选测试。
- 扩大或重复验证必须对应具体未解决风险，不能只以“更全面”为理由。
- 不为追求通过而削弱有价值的断言、迎合错误实现或跳过必需检查。
- 未执行、失败和受环境阻碍的检查必须如实报告，不得视为通过。

---

## 测试

- 框架：Robolectric + MockK + Truth + Turbine + Coroutines Test
- 自定义 `InMemoryDatabaseRule` 创建 Room 内存数据库
- 测试文件在 `app/src/test/`，按包分组；Robolectric 类必须带 `@Config(sdk = [35])` 或更低（Robolectric 4.14 最高支持 SDK 35，targetSdk 37 会无法启动）

## 重要参考文件

| 文件                                         | 用途                    |
| -------------------------------------------- | ----------------------- |
| `app/build.gradle.kts`                       | 构建配置、依赖、签名    |
| `gradle/libs.versions.toml`                  | 版本目录                |
| `data/Models.kt`                             | 所有 Room 实体定义      |
| `data/Daos.kt`                               | 所有 DAO                |
| `di/DatabaseModule.kt`                       | 数据库初始化 + 默认数据 |
| `ocr/PlatformFields.kt`                      | 平台字段定义注册表      |
| `network/adapter/PlatformAdapterRegistry.kt` | 平台适配器注册          |
| `ui/navigation/Route.kt`                     | 路由定义                |
| `ui/navigation/RouteNavigation.kt`           | pushUnique/replaceUnique 扩展 |
| `ui/navigation/NavBarConfig.kt`              | 导航栏配置              |
| `App.kt`                                     | 主入口：NavDisplay + MainTabs + 路由组合 |
| `libdocs/`                                   | Miuix 框架源码和示例    |