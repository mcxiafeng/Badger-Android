# Badger 版本与发布规则

本文定义基于 `master` 的 Den → Foxfire → Trail → Hearth 渠道契约。人工配置、首次接入、发布与排障步骤见 [发布操作手册](RELEASING.md)。发布记录以 GitHub Releases 的实际产物为准；本地构建、测试或配置检查通过不等于远端发布已完成。基础版本以 `version.properties` 为准，渠道改造本身不升级产品版本。

## 1. 渠道与安装身份

| 对外渠道 | 定位 | Gradle 变体 / 任务 | Application ID | 版本名格式 |
| --- | --- | --- | --- | --- |
| Den | 开发、PR 验证，仅构建产物 | `den` / `:app:assembleDen` | `top.mcxiafeng.badger.den` | `1.0.0-den.YYYYMMDD.HHmmss.sha[.dirty]` |
| Foxfire | 每日 Edge 预发布 | `foxfire` / `:app:assembleFoxfire` | `top.mcxiafeng.badger.foxfire` | `1.0.0-foxfire.YYYYMMDD` |
| Trail | 每周精选预发布 | `trail` / `:app:assembleTrail` | `top.mcxiafeng.badger.trail` | `1.0.0-trail.YYYYMMDD` |
| Hearth | 手动授权的正式发布 | `hearth` / `:app:assembleHearth` | `top.mcxiafeng.badger` | `1.0.0` |

四个渠道对应真实的 Gradle buildType：`den`、`foxfire`、`trail`、`hearth`，各自的 `BuildConfig.BUILD_TYPE` 与渠道名一致。内置 `debug` / `release` 变体通过 `beforeVariants` 禁用，旧构建任务不再可用。Den 专属资源位于 `app/src/den/`，由历史 `app/src/debug/` 迁移而来。

四个渠道可以同时安装，数据空间独立。Den 使用新的 `.den` 包名、固定 `versionCode=3` 和首次自动生成的独立开发密钥，具有独立安装身份，不覆盖旧 Debug 应用，也不自动迁移其数据。渠道变更不授权卸载旧应用或删除旧数据。Hearth 保留原正式包名和签名身份，签名配置名称改为 `hearth`，不更换原密钥。升级已有安装仍须满足 Android 的签名与版本检查。

旧 `.alpha` / `.beta` 安装不会被 Foxfire / Trail 覆盖。渠道更名不执行静默数据库迁移，不自动搬运跨包数据，也不授权卸载旧包或删除其资料。旧 Alpha/Beta 的真实历史数据继续受第 10 节保护。

渠道顺序表示用途与来源关系，不表示逐级晋升同一个 APK。Trail 重建 Foxfire 的同一源码 SHA；Hearth 独立选择当前 `origin/master`，不自动选取 Trail。

Releases 页面预期形态：Foxfire 全程只有固定 Tag `foxfire` 上的一个滚动条目（每日更新，见 2.2）；Trail 每周一个、Hearth 每版本一个，均为不可变发布。

## 2. 时间、版本名与来源选择

发布日和选期按 `Asia/Shanghai`（UTC+8）解释，GitHub Actions cron 使用 UTC。日期输入使用 `YYYY-MM-DD`，版本名与 Tag 日期使用 `YYYYMMDD`。APK 的 `BuildConfig.BUILD_DATE` 记录实际 UTC+8 构建日。

首次选源以原始 workflow run 的 `created_at` 转为 UTC+8 后的日期作为 `prepare --as-of` 基准，计算空 `date` 的默认选期。已有计划时直接恢复，保留原选期。

### 2.1 Den 构建标识

Den 使用构建时的 UTC+8 本地时间、7 位 Git SHA 和可选 `.dirty` 后缀，例如 `1.0.0-den.20261202.011700.a1b2c3d.dirty`。无法获取 Git 信息时使用 `nogit`。标识自动生成，不修改版本文件，不消耗分发版本号。

### 2.2 Foxfire 每日选源与滚动发布

Foxfire 不再依赖 GitHub schedule（高负载会延迟甚至丢弃调度），由外部定时或手动 workflow_dispatch 触发。触发即以当时 `origin/master` HEAD 为源，当天提交当天可发；源码日取该提交所在自然日。同一天再次触发且 HEAD 已变化时，按当日发布序号在版本名尾部递增（首次无后缀，重发依次 `.2`、`.3`……，上限 `.9`），versionCode 个位同步递增（`YYYYMMDD × 10 + 1 + 序号偏移`）；同 HEAD 重复触发与已发布条目完全一致，幂等跳过。显式指定 `date` 时仍按日期规则补发（见下）。

- 默认（不填 `date`）选取触发时的 `origin/master` HEAD，源码日取该提交所在自然日，区间为当天 00:00（含）到次日 00:00（不含）。
- 显式指定 `date` 时沿 `origin/master` 的 first-parent 历史选择该日最后一个提交，以 committer time 判断日期归属；不按 author time，也不选尚未合入主线的侧分支提交。
- HEAD 与已发布滚动条目相同时跳过，不重复发布；补发模式下该日没有符合条件的提交就跳过，不借用更早日期的提交。
- 选定提交构建失败就失败，不回退到当天更早或前一天的提交。
- Tag 固定为 `foxfire`，不带基础版本、不带日期。GitHub 上全程只有一个 Foxfire Release 条目：每日发布复用同一 Tag 和同一 Release，把内容整体替换为当日构建。

滚动只改变 GitHub Release 的呈现方式，不改变安装升级条件：APK 内 `versionName` 仍为 `<基础版本>-foxfire.YYYYMMDD`（同日重发带 `.序号` 后缀），`versionCode` 仍为 `YYYYMMDD × 10 + 1`（同日重发时个位按序号递增，上限 9），既有 `.foxfire` 安装照常收到升级。

每日更新按固定顺序执行：先把 Release 转回草稿隐藏 → 把 `foxfire` Tag 引用移到当日源码 SHA → 以 `--clobber` 整体替换三个 APK、`mapping.txt`、`release-manifest.json` 和 `SHA256SUMS` → 完成第 7 节校验 → 重新公开，保持 prerelease=true、latest=false。发布说明同步改写为当日构建信息。

- 同日重跑幂等：滚动 Release 清单已是当日构建时，校验一致后直接结束，不重复上传。
- 更早日期补发被拒绝：旧日期的 versionCode 低于滚动 Release 当前编号；基础语义化版本回退同样被拒绝。滚动模式下没有把旧日期构建送回 Releases 页面的途径。
- 滚动覆盖会丢失更早日期日更的 `mapping.txt` 与 `SHA256SUMS`，无法还原被覆盖日更的混淆堆栈；预览渠道接受该取舍，用户应更新到最新日更（第 6 节）。需要保留最近 N 天映射时另行扩展，不作为当前契约。

### 2.3 Trail 每周选源

Trail 每周六 UTC+8 **09:30** 独立运行，对应 UTC cron `30 1 * * 6`。新计划默认选最近已结束的周五。以该周五为 D，上周六至本周五的七次晚间 Foxfire 各选前一自然日，因此合格源码日期为 D−7 至 D−1（上周五至本周四，含首尾）。

读取固定 Tag `foxfire` 的滚动 Release 当前清单。清单的源码日期在窗口内时，使用该窗口最后一次成功日更的 SHA；早于窗口则跳过。清单晚于窗口说明目标来源已被覆盖，只能恢复已保存的原计划。清单缺失或损坏时失败；Release 处于草稿态时先按 8.2 修复。

Trail 使用该来源的**完整同一 SHA**执行 `:app:assembleTrail`，为 `.trail` 包名和 Trail 版本信息重新构建。不能直接复制或重新命名 Foxfire 二进制作为 Trail。发布清单和说明记录来源 Foxfire Tag（`source_tag`，即固定 Tag `foxfire`）及 SHA。

版本名为 `<基础版本>-trail.YYYYMMDD`，Tag 在版本名前加 `v`，日期取目标周五。例如 2026-12-05（周六）运行时，源码日期窗口为 11 月 27 日至 12 月 3 日，版本名为 `1.0.0-trail.20261204`。旧周日计划和清单保留原日期与原周一至周日的源码窗口，可按原规则重验。

### 2.4 Hearth 正式发布

Hearth 只通过 Actions 的手动入口发布，在准备计划时冻结当前 `origin/master` 的精确 SHA。之后构建、发布及原运行重试均使用该 SHA；即使 master 已前进，也不切换到新 HEAD。来源仍须属于 `origin/master` 的祖先链，历史被改写导致校验失败时中止。`version` 输入必填，必须与冻结来源的 `VERSION_NAME` 完全一致，不带 `v` 或渠道后缀。Tag 为 `v<基础版本>`，APK 版本名无渠道后缀。

维护者明确选择 `hearth` 并点击运行，视为对本次正式稳定发布的授权；`1.0.0` 仍须事先获得用户明确批准。发布流程不自动提升基础版本，不从 Tag 推送事件触发。仅 Hearth 可设为正式 Release 和 GitHub Latest；Foxfire / Trail 必须标为 prerelease，且不得争夺 Latest。

## 3. 版本信息来源

根目录 [version.properties](../version.properties) 只保留两个字段：

| 字段 | 当前值 | 含义 |
| --- | --- | --- |
| `VERSION_NAME` | `1.0.0` | 产品语义化基础版本，格式为 `MAJOR.MINOR.PATCH` |
| `VERSION_CODE_FLOOR` | `3` | 历史版本号下限，不再作为每轮分发自动加一的计数器 |

仅接受这两个字段；旧 `VERSION_CODE` 没有兼容别名，`ALPHA_SEQUENCE` / `BETA_SEQUENCE` 也已移除。包含旧字段的源码不支持新发布流程。Gradle 和发布脚本从所选源码读取基础版本，不能在工作流重复硬编码。普通提交、修复、重构、CI、Den 构建及日/周发布均不自动修改该文件，也不产生机器人版本提交。

### 3.1 历史发布基准与证据边界

当前基础版本校正为 `1.0.0`，依据是用户指定的上一份已发布 Beta；此前按 `0.1.0` 重新起步的假设不再适用。`VERSION_CODE_FLOOR=3` 保持不变。本次只校正基准，不决定下一次 PATCH/MINOR，不授权 `1.0.0` Hearth 稳定发布。

| 项目 | 已知信息与证据边界 |
| --- | --- |
| 历史 APK 文件名 | 用户指定 `Badger-1.0.0-beta-3-arm64-v8a-20260612-1203.apk` 为上一发布版本 |
| 历史版本名 | `1.0.0-beta`：历史源码中的基础版本 `1.0.0` 加 `-beta` 后缀；未读取 APK Manifest 验证 |
| 历史 versionCode | `3`：历史构建配置支持；未读取实际 APK 验证 |
| 历史包名 | `top.mcxiafeng.badger.beta`：历史基础包名加 `.beta` 后缀；未读取实际 APK 验证 |
| Git 证据 | `d83b7f6a:app/build.gradle.kts` 支持上述配置与文件名规则；`d83b7f6a` 不是已确认的该 APK 构建 SHA |
| 二进制与签名 | 指定 APK 尚未找到，未核验安装 Manifest、签名证书、证书指纹或文件 SHA-256，须取得实际文件后核验 |
| 时间边界 | 文件名含构建时间标识，不能据此认定真实发布时间 |

该历史 Beta 按已分发版本保护数据与数据库迁移，不能因缺少 GitHub Tag/Release 就认定从未分发。新 `.foxfire` / `.trail` 不覆盖旧 `.beta`；更大的 versionCode 不能替代相同包名和相同签名的升级条件。本次基准修正不改变 Trail 的 `.trail` 包名，也不自动迁移、清空或删除旧数据；覆盖升级或跨包迁移方案需要另行明确确认。历史签名连续性与可信证书固定值必须结合实际旧 APK 核对，不能从文件名或历史源码推断。

## 4. 分发 versionCode 与重试

Foxfire、Trail、Hearth 使用 `YYYYMMDD × 10 + 渠道序位`。Foxfire 为 `1`，取目标源码日；Trail 为 `2`，取目标周五；Hearth 为 `3`，取选定发布日。结果必须高于历史下限，且不超过 Android 上限 `2100000000`。三个 ABI 共用同一版本名与版本号。

例如 2026-12-04（周五）晚的 Foxfire 选 12 月 3 日源码，编号为 `202612031`。次日上午的 Trail 以 12 月 4 日命名，编号为 `202612042`。这些是规则示例。

**新公开发布的版本号按渠道 / Application ID 分别严格递增，不再使用旧的全局递增计数器。** 各包独立安装，其他渠道已发布的较大编号不阻止本渠道发布。因此，当天先发布 Hearth，不会阻止次日发布以当天为源码日的 Foxfire，也不会阻止补发上一完整周的 Trail。

- 同一渠道新版本的 `versionCode` 必须严格高于该渠道已公开发布的编号，也必须严格高于来源 `VERSION_CODE_FLOOR` 历史下限，不能等于下限。Foxfire 的比较对象是滚动 Release 当前清单记录的编号，较旧日期补发一律更低，必须拒绝，不得伪造日期绕过检查；Trail / Hearth 与各自渠道全部已公开版本比较。
- 同一渠道的基础语义化版本也不得回退，按 `MAJOR.MINOR.PATCH` 数值比较，Foxfire 对滚动 Release 当前清单比较。日期编号更大不能使较低的基础版本合法；Foxfire / Trail 可以保持相同基础版本继续发布。
- 同一天只能发布一个新的 Hearth 版本。即使基础版本不同，其日期版本号也会相同，第二个版本因冲突被拒绝。
- Trail / Hearth 已公开的精确 Tag 重试须核对 Tag SHA、渠道、版本名、版本号、日期、来源清单及公开附件完整性。一致则幂等结束；这不是一次新发布，即使同渠道已有更新版本，也不得重写原 Release。Foxfire 的同日重跑按 2.2 幂等结束；更早日期重试因编号更低被拒绝，不构成新发布。
- Actions **Re-run jobs** 恢复原运行保存的计划，包括 SHA、日期、Trail 的 `source_tag` 和版本号，不重新选源。计划过期、存在多个同名候选或在重跑时缺失，均须拒绝；即使初次运行在保存计划前失败，也不能在重跑时静默重新选择。
- 手动点击新的 **Run workflow** 会创建新运行并重新选源。补发须显式填写目标 `date`；它不等同于原运行重试，也不能保证得到原 SHA。新选择与已有 Tag 或草稿冲突时中止；Foxfire 补发只接受比滚动 Release 当前编号更新的日期。
- 只允许修复来源 SHA 一致、元数据匹配的草稿。Trail / Hearth 公开后的附件、清单和 Tag 不可覆盖；Foxfire 滚动 Release 是唯一例外，仅按 2.2 的固定顺序整体替换为当日构建，不允许只修补历史附件。缺少或冲突的清单必须报错，不能推测来源。

## 5. 产品语义化版本

基础版本仅在明确的产品版本决策中修改，以 `version.properties` 为准；渠道配置调整本身不升级产品版本。发布工作流的 `version` 输入用于校验，不用于修改版本文件。

0.x.y 阶段，PATCH 用于 Bug 修复和性能优化；MINOR 用于重要功能或较大的业务能力调整，增加 MINOR 时 PATCH 归零。基础版本 1.0.0 及以后，PATCH 用于兼容性修复，MINOR 用于向后兼容的新功能，MAJOR 用于重大不兼容变化。`1.0.0-beta`、`1.0.0-foxfire.*`、`1.0.0-trail.*` 都是预发布标识，不能据此认定已经发布 `1.0.0` 稳定版。

产品版本与 Room 数据库版本完全独立；不得因渠道或产品版本变更删除历史数据库迁移。

## 6. 中文更新日志与来源清单

涉及用户或维护者的实际改动应在相关变更合入时更新 [CHANGELOG.md](../CHANGELOG.md)，按「新增 / 优化 / 修复 / 注意事项」分类，用中文描述。未分发内容明确标为未分发，不编造发布记录；涉及历史数据时说明影响。日/周发布不生成机器人 CHANGELOG 提交。

发布说明写明渠道、选期日期、版本号、完整源码 SHA；Trail 另写来源 Foxfire Tag。Foxfire 滚动 Release 的发布说明随每日更新整体改写为当日构建信息。随后附上**所选源码 SHA 中的中文 CHANGELOG**，不能误用当前工作区或其他提交的日志。选期日期不等于 GitHub 实际公开时间。

每次分发附带 `mapping.txt`、`release-manifest.json` 和 `SHA256SUMS`。清单记录渠道、SHA、Tag、版本名、版本号、日期、构建任务、技术变体、Trail 的 `source_tag`，以及三个 APK 的文件名、ABI、大小和 SHA-256；另含 `mapping` 记录，保存该次混淆映射的名称、大小与 SHA-256。`SHA256SUMS` 共四行，包含三个 APK 和 `mapping.txt` 的文件校验和。

`mapping.txt` 不随 Actions artifact 过期而清理；Trail / Hearth 的映射作为该 Release 的永久附件保留。Foxfire 滚动 Release 仅保留当日构建的映射：每日整体替换会丢失更早日期日更的 `mapping.txt` 与 `SHA256SUMS`，被覆盖后无法还原旧日更的混淆堆栈。预览渠道接受该取舍，用户应更新到最新日更；需要保留最近 N 天映射时另行扩展，不作为当前契约。还原混淆崩溃必须使用对应版本、渠道和该次构建的映射，不能复用其他版本的文件。

## 7. 签名、产物校验与公开边界

Den 使用仓库外的 `~/.android/badger-den.keystore`，别名为 `den`。`validateSigningDen` 依赖 `generateDenKeystore`：本地密钥不存在时自动生成，存在时复用，使用固定开发凭据，无需用户提供密码。非 PR CI 必须从仓库 Secret **`DEN_KEYSTORE_BASE64`** 恢复固定密钥，保证不同运行的 Den 安装签名一致；缺少 Secret 就失败。PR 不读取该 Secret，使用临时生成的开发密钥且不上传 APK。Den 密钥与分发密钥独立。

Foxfire、Trail、Hearth 使用 GitHub Environment **`Action Key`** 的五个 Secret：`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`、`RELEASE_TOKEN`。密钥必须是维护者实际确认的文件和别名，不按文件名猜测；工作流将其解码到临时文件，通过 `KEYSTORE_FILE` 提供给 Gradle，结束后清理。不得把私密值写入仓库或发布说明。

Environment 必填变量 **`SIGNING_CERT_SHA256`** 固定预期发布证书身份，接受冒号和大小写；它必须来自独立确认的密钥或可信历史 APK，不能从待验证 APK 自动推导。证书指纹与 APK 文件 SHA-256 含义不同。全部分发 APK 必须有且仅有一个签名者，证书与预期指纹相符；工作流校验和公开发布 CLI 均执行此检查。

发布入口和可复用工作流默认 token 仅使用 `contents: read`、`actions: read` 读取源码、Release、原运行和计划。仅最终发布步骤使用 `RELEASE_TOKEN`，其 fine-grained PAT 只限本仓库，具备 Contents 和 Workflows 的读写权限；历史来源提交涉及工作流差异时，默认 `GITHUB_TOKEN` 无法满足 Workflows 写授权。配置与官方依据见 [操作手册](RELEASING.md#41-创建受限发布令牌)。Den CI 只需要 `contents: read`。

`Action Key` 仅允许 master，Required reviewers 可选；启用后每日、每周与手动发布都会在选源和构建前等待审批。Hearth 点击运行代表正式发布授权，不是试运行或构建后审批；其首次 SHA 冻结发生在审批通过后的实际准备步骤。

所有分发渠道共用并发组，以避免版本竞争。`cancel-in-progress: false` 保护正在运行的任务，但 GitHub 只保留一个 pending 运行，后续请求可能替换已等待的运行；不能把它视作可靠发布队列。

公开发布前必须验证：

1. 恰好三个 ABI APK：`arm64-v8a`、`armeabi-v7a`、`x86_64`。
2. 每个 APK 的签名有效、唯一签名者的证书匹配 `SIGNING_CERT_SHA256`，文件名与发布计划一致。
3. 每个 APK 内 Android Manifest 的包名、`versionName`、`versionCode` 正确，且 `debuggable=false`。
4. 每个 APK 的原生 `.so` 实际 ABI 与文件名对应，不能只检查名称。
5. 同次构建的 `mapping.txt` 存在且纳入清单与校验和。全部 APK、映射、`release-manifest.json` 和 `SHA256SUMS` 上传完成后，才将草稿一次性转为公开 Release。

上传失败保留草稿，不能提前公开不完整的版本。Trail / Hearth 的重试只修复匹配来源的草稿附件，绝不覆盖公开版本；Foxfire 日更中断会把滚动 Release 留在草稿态（当日构建部分上传），按 8.2 用原运行同日重跑修复。工作流运行期间，人工不得编辑或公开同一草稿，代码校验无法单独消除此类竞态；草稿出现意外附件时须等运行结束后人工核对，不能自动删除来凑齐预期集合。不要启用 GitHub 原生不可变发布保护（Settings → General → Releases → Enable release immutability）：滚动 Foxfire 需要每日移动 Tag 并替换附件，与该保护互斥；Trail / Hearth 的不可变由本节发布校验保证。

复用已公开版本或将 Foxfire 作为 Trail 来源时，还须校验公开清单与附件：清单恰好包含三个不同 ABI 的 APK 记录及一份映射记录；名称正确，大小为正且与附件一致，SHA-256 为有效的 64 位十六进制值。公开附件集合须恰好包含三个 APK、`mapping.txt`、`release-manifest.json` 和 `SHA256SUMS`，均已处于 `uploaded` 状态；GitHub 自动生成的源码下载入口不计入这六个附件。该元数据校验不代表下载远端 APK 或映射重新计算哈希，也不代表已比对 `SHA256SUMS` 文件内容。

缺少清单、附件不完整或元数据冲突的已公开版本必须使相关操作失败；不能推测来源。Trail / Hearth 的公开记录不可删除或覆盖；Foxfire 滚动 Release 仅在当前清单元数据通过校验后按 2.2 整体替换，清单损坏时同样失败。由维护者依据可信原计划与产物调查，单纯提高新版本也未必能绕过损坏元数据的校验。

## 8. Actions 使用与故障补跑

工作流文件为 [ci.yml](../.github/workflows/ci.yml)、[release.yml](../.github/workflows/release.yml) 和 [publish-channel.yml](../.github/workflows/publish-channel.yml)。QQ 自动推送已移除，发布不再依赖 QQ 推送配置。

### 8.1 Den CI

`Build Den APK` 用于针对 master 的 PR、master 推送和手动构建，执行 `:app:assembleDen`；手动构建只允许选择 master。PR 仅做构建验证；master 推送和手动运行另上传按 ABI 分开的 artifact，请求最多保留 **3 天**。Den 不创建 GitHub Release。主 CI 按仓库要求只构建 APK，不运行测试。

### 8.2 手动发布与补跑

新工作流合入默认分支后，在 GitHub **Actions → Release channels → Run workflow** 中选择 `master`。发布入口仅允许 master；不需要手动推送 Tag。

| 输入 | Foxfire | Trail | Hearth |
| --- | --- | --- | --- |
| `channel` | `foxfire` | `trail` | `hearth` |
| `date` 留空 | 原始运行 UTC+8 日期的前一天 | 该基准日期之前最近已结束的周五 | 原始运行的 UTC+8 日期 |
| `date` 显式填写 | 已结束的目标日 | 已结束的目标周五 | 本次发布固定日期，不得为未来日 |
| `version` | 留空，读取来源基础版本 | 留空，读取来源基础版本 | 必填，精确匹配准备时 master 的 `VERSION_NAME` |

`channel` 另有历史值 `first-trail`：首个 Trail 支持手动从已批准的 master 提交 `fcdf1a3d` 构建，清单以 `source_kind=first-trail-master` 记录来源；后续周版继续使用 Foxfire 清单选源。

上述默认值以原始运行 `created_at` 为基准，通过 `--as-of` 传入首次选源；跨日排队或 Re-run 不会把默认日期推进到执行当天。首次运行前确认所选源码已经包含新渠道配置。Foxfire 补发只接受比滚动 Release 当前编号更新的日期，更早日期因 versionCode 更低被拒绝（第 4 节）。

选源完成后，工作流在源码构建前将 `release-plan.json` 上传为 **`release-plan-<channel>`** artifact，例如 `release-plan-foxfire`，请求最多保留 **30 天**。计划固定 SHA、日期、Tag、Trail 的 `source_tag`、版本名、版本号和构建任务；无来源的跳过结果也保存在计划中。计划上传失败不能继续构建。先检查选源摘要与计划，再检查构建、签名校验与公开结果。

恢复失败运行时区分两种操作：

- **Re-run jobs / Re-run all jobs**：读取同一个原始 run 的计划并校验后恢复，继续使用原 SHA、选期和版本号；Hearth 不因 master 新增提交而切换来源，Trail 不重新挑选后来发布的 Foxfire，已保存的无来源跳过结果也不会重新选源。重跑仍须通过来源祖先关系、版本与公开产物校验。
- **新的 Run workflow**：创建新运行，重新选择源码。用于补发时必须显式填写目标 `date`；Hearth 重新冻结准备时的 master，不能把新运行视作旧计划恢复。

原计划过期、同名候选不唯一或重跑时找不到计划，必须停止，不能自动重新选择。手动删除 artifact 后的缺失也适用；即使初次运行尚未成功保存计划，也须新建运行并显式指定选期。新运行仍受已存在 Tag、草稿、同渠道版本号和语义化版本检查约束，不能借此覆盖 Trail / Hearth 公开版本，也不能把 Foxfire 回退到更早日期。

旧周日 Trail 计划可在原运行中重验。缺少计划时，新建 Trail 运行须显式填写已结束的周五。GitHub Re-run 限制在原始运行起 30 天内，重跑不重置该窗口。

分发 APK artifact 按三个 ABI 分开，请求最多保留 **30 天**；仓库或组织的 artifact/log retention 策略可能缩短实际保留期。首次配置须核对 Settings → Actions → General 的实际限制。计划与 APK artifact 的保留期都不等于 Release 附件保留期。

GitHub 定时任务可能延迟、漏跑；公共仓库长期无活动时，计划任务还可能被停用。检查 Actions 运行记录，必要时恢复定时任务并新建运行，以显式 `date` 补发。手动 Trail 同样检查滚动 Foxfire 清单的源码日期是否落在目标周五之前的七天内。

### 8.3 Agent 执行与验证记录

准备分发前读取所选 SHA 的 `version.properties`、CHANGELOG、Git Tag 和现有 Release 清单；核对安装身份、来源、同渠道版本顺序与签名配置。不得自动提交、递增版本或声称未执行的构建/发布已成功。

维护发布脚本时，可在仓库根目录手动执行 `python -m unittest discover -s tools/tests -p 'test_*.py' -v`，并用 `actionlint` 检查工作流；这些检查不加入主 CI。本地测试通过也不能替代 GitHub Environment、真实签名、上传和发布路径的远端验收。首次改造必须分别记录本地检查与远端未验证项。

## 9. 构建环境与 APK 命名

本地与 CI 使用 JDK **21**，Gradle daemon toolchain 不限定厂商；Actions 当前通过 Temurin 提供 JDK 21。不要添加机器专属的 `org.gradle.java.home` 路径。Android SDK 需要 `platforms;android-37` 与 `build-tools;36.0.0`。

共用的 [setup-android action](../.github/actions/setup-android/action.yml) 下载指定版本的 Android 命令行工具，用 `android sdk install` 安装本项目所需的 platform 与 build-tools 组件（不依赖 runner 预装 SDK、不单独处理许可证）。缺少 SDK 或组件安装失败都必须中止构建，不能忽略错误继续发布。

APK 命名为 `Badger-<版本名>-<versionCode>-<对外渠道>-<abi>.apk`，对外渠道使用小写 `den`、`foxfire`、`trail`、`hearth`，不额外附加构建时间戳。Den 时间已经包含在版本名中。

| 示例用途（非发布记录） | 文件名示例 |
| --- | --- |
| Den | `Badger-1.0.0-den.20261202.011700.a1b2c3d.dirty-3-den-arm64-v8a.apk` |
| Foxfire | `Badger-1.0.0-foxfire.20261203-202612031-foxfire-arm64-v8a.apk` |
| Trail | `Badger-1.0.0-trail.20261204-202612042-trail-arm64-v8a.apk` |
| Hearth | `Badger-1.0.0-202612073-hearth-arm64-v8a.apk` |

输出目录与渠道一致：`app/build/outputs/apk/den/`、`app/build/outputs/apk/foxfire/`、`app/build/outputs/apk/trail/`、`app/build/outputs/apk/hearth/`。禁止使用 `app-release.apk`、`latest.apk` 等含糊名称。

## 10. 数据库版本合并与迁移收敛规则

数据库版本（Room `@Database` 的 `version`，定义于 `data/AppDatabase.kt`，以文件为准）与产品版本完全独立，本节约束其演进与收敛。

### 10.1 基本原则

用公开发版记录和维护者明确指定的历史基准确定 Room 迁移起点。本地构建和私下提供的 APK 默认不形成独立兼容版本。数据库结构在两个受支持版本之间的中间步骤可以收敛。

### 10.2 允许合并

保留上一个受支持版本到下一目标结构的完整迁移。已确认只出现在本地构建或私下预览中的版本可以跳过其独立入口。当前支持的历史例子是保留 `v3→v7→v8`，将中间的 v4、v5 和 v6 收进 `v3→v7`。

### 10.3 必须保留迁移

- 已公开分发的 Foxfire、Trail、Hearth、Den 及历史 Alpha/Beta 对应的数据库版本。
- 维护者明确纳入兼容范围的历史基准，包括用户指定的 `1.0.0-beta`。实际旧 APK 与构建 SHA 的证据状态见第 3.1 节。

### 10.4 合并前必须执行的检查

1. 检查 Room Schema 历史文件（`app/schemas/`）和应用数据库、备份临时库的迁移注册。
2. 检查 Git 历史、CHANGELOG、公开发布产物的来源提交和已指定的历史基准。
3. 检查涉及的表、字段、索引、外键、触发器（含 FTS）和自增序列。
4. 检查备份、JSON 导出和账号目录中的文件数据对旧结构的依赖。

### 10.5 合并实施要求

- 不删除含真实数据的历史迁移；所有受支持旧版本必须有到最新结构的升级路径。
- 字段重命名、表重建、数据转换必须保留原始数据。
- 验证外键、索引、FTS 和 `sqlite_sequence`。表重建保留已分配过的自增高水位。
- **不得用 `fallbackToDestructiveMigration` 代替真实迁移；不得清空数据库。**
- 合并后更新 `app/schemas/` 导出文件（ksp room.schemaLocation 已配置）。

### 10.6 合并后测试要求

- 用 `app/schemas/` 历史文件创建真实旧库，验证受影响的受支持版本能通过生产迁移链升级。
- 记录数量和关键字段完整性；多账号数据库隔离。
- FTS 搜索与触发器；外键约束。
- `PRAGMA integrity_check` 与 `PRAGMA foreign_key_check`。

### 10.7 公开版本登记与 PR 检查

- 历史 Beta v3 和首个公开 Foxfire v7 由 `app/src/test/resources/account/published-room-baselines.json` 固定到历史源码。每次分发的 `release-manifest.json` 带上 Room 版本、源码 SHA 和导出 schema 的 SHA-256。
- 首次登记新公开版本会创建 `room-schema-vN` Git 标签。它独立于滚动的 `foxfire` 标签，应长期保留原引用。已有版本再次出包时核对 schema 校验值。草稿和私下 APK 不进入登记。
- 如果 Release 已公开但登记失败，可以重跑原 Actions 任务补记。覆盖仍公开的旧 Foxfire 前，先校验并补记旧版本；登记失败时上一个公开条目继续可用。
- 数据库相关 PR 由独立的 **Room migration compatibility** 工作流合并已登记标签与仍公开的 Release 来源证据，输出迁移入口和收敛候选，并用真实历史库跑升级、备份和相关回归。PR 和发版都检查编译生成的 schema 与所选 Git 提交一致。使用 `python tools/release_channels.py check-room --output <临时报告路径>` 可在本地查看同一报告。

### 10.8 权限边界

Agent 可自动分析、提出收敛方案并生成修改建议。凡涉及**删除已公开或明确受支持版本的迁移路径、重置数据库版本、清理可能含真实数据的结构**，必须先向用户说明影响并获明确批准后才能动手。默认优先保护用户数据，而不是减少 Migration 文件数量。
