# Badger 发布操作手册

本手册供维护者配置签名、下载构建、发布和处理失败。正常发布统一使用 GitHub Actions；技术契约见 [VERSIONING.md](VERSIONING.md)。编写时未检查实际远端 secrets、审批与保留期配置，需维护者逐项确认。步骤说明不代表远端流水线已经验收，必须以具体运行、来源 SHA 和 Release 附件为准。

## 1. 首次接入：先配置，再合入 master

1. 确认你有仓库设置、Actions 和发布权限。仓库 **Settings → General → Default branch** 应为 `master`；不要为发布临时改变默认分支。
2. 按第 2–4 节配置仓库 Secret、Environment、证书指纹及发布令牌。密钥文件放在 Git 仓库之外，不上传到聊天或提交到 Git。
3. 将渠道改造通过 PR 合入 `master`，等待 **Actions → Build Den APK** 对应合并提交运行成功。PR 只构建验证，不提供下载 artifact。
4. 在该提交中确认 `version.properties` 只有 `VERSION_NAME`、`VERSION_CODE_FLOOR` 两项，并包含新渠道构建配置、发布工作流和脚本。按历史 Beta 校正后的当前预期值为 `1.0.0`、`3`；后续以已审核的文件实际值为准，不因渠道改造重置为更低版本。
5. 合入后再从 **Actions → Release channels → Run workflow** 操作；分支选 `master`，不要创建或推送 Tag 来触发发布。

首次接入时检查 **Settings → Actions → General → Artifact and log retention**，确认仓库和组织允许的实际保留期。工作流请求的 3/30 天是上限，仓库或组织策略可能缩短，不能承诺 artifact 一定保留满该天数。

合入发生在 UTC+8 日期 D，则首次 Foxfire 应在 D 完整结束后选择 D。示例：12 月 2 日合入，可在 12 月 3 日选择 `2026-12-02`；示例不是发布记录。D 的最后一个 master first-parent 提交必须已包含新版本字段和渠道配置。

## 2. 配置 Den 的固定开发签名

Den 使用 `.den` 包名和固定 code 3。为使 master/手动构建的 Den APK 可相互覆盖升级，CI 必须复用同一份开发密钥，不能每轮生成新密钥。

1. 在仓库根目录运行 `./gradlew :app:generateDenKeystore`；Windows PowerShell 使用 `.\gradlew.bat :app:generateDenKeystore`。
2. 密钥首次生成在用户目录 `~/.android/badger-den.keystore`，别名固定为 `den`，使用构建脚本约定的开发凭据，无需你设置密码；已有文件会被复用。
3. 在 PowerShell 将文件转为 Base64 并直接放入剪贴板，不把内容输出到终端：

```powershell
$denKeystorePath = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.android\badger-den.keystore'
[Convert]::ToBase64String([IO.File]::ReadAllBytes($denKeystorePath)) | Set-Clipboard
```

4. 打开仓库 **Settings → Secrets and variables → Actions → Secrets → New repository secret**，名称填 `DEN_KEYSTORE_BASE64`，值粘贴剪贴板内容，保存。
5. 在 PowerShell 执行 `Set-Clipboard -Value ''` 清空剪贴板，并妥善备份同一份密钥。

预期：非 PR 的 Den CI 从该仓库 Secret 恢复密钥后构建；缺失配置应报错。PR 不读取该 Secret，在临时环境生成开发密钥，且不上传 APK artifact。只有本地与 CI 使用同一份生成的密钥时，二者签名才相同；另一台电脑独立生成的密钥不同，不能覆盖升级原安装。需要一致时，将备份的同一份 Den 密钥放入该电脑的约定路径。不要随意替换既有密钥，也无需为此卸载旧应用或清除数据。

## 3. 核对分发密钥和证书指纹

使用维护者实际提供并确认的正式 keystore，不按文件名、证书显示名或示例名称猜测密钥。以下路径需替换为实际 JDK 21 安装目录和仓库外密钥路径，`key0` 需与实际别名一致。

PATH 中能运行 `java` 不代表能找到 `keytool`，Java 启动入口也可能只是转发程序。可运行 `java -XshowSettings:properties -version` 查看 `java.home`，确认它指向 JDK 21 且目录内存在 `bin\keytool.exe`，再用 PowerShell 的 `&` 调用完整路径；若当前 Java 不是 21，改用已安装的 JDK 21 目录。

```powershell
& '<JDK21路径>\bin\keytool.exe' -list -v -keystore '<实际密钥路径>' -alias key0
```

命令会交互询问 keystore 密码。只在本机提示处输入，不把密码写入命令行、聊天或文档。确认条目是所需私钥条目，记录证书的 **SHA256** 指纹和实际别名。

历史基准为用户指定的 `Badger-1.0.0-beta-3-arm64-v8a-20260612-1203.apk`，该实际文件尚未找到，签名、指纹、文件哈希和安装 Manifest 均未核验。历史源码 `d83b7f6a` 只能支持版本与包名配置，不是已确认的 APK 构建 SHA。取得这份实际 APK 后，先核对 Manifest 的 `versionName=1.0.0-beta`、`versionCode=3`、包名 `top.mcxiafeng.badger.beta`，再用 SDK Build Tools 核对证书：

```powershell
& '<SDK路径>\build-tools\36.0.0\aapt2.exe' dump badging '<可信历史APK路径>'
& '<SDK路径>\build-tools\36.0.0\apksigner.bat' verify --verbose --print-certs '<可信历史APK路径>'
```

第一条输出的 `package:` 行包含实际包名、`versionCode` 和 `versionName`。若与历史源码配置不符，以取得的可信 APK 为核验依据并报告差异，不修改 APK 来迎合预期。

比较输出 `Signer #1 certificate SHA-256 digest` 与 keystore 证书指纹。若两者不符，先确认真正的历史签名身份；不要为了让新包通过而改成待验证 APK 的指纹。旧 APK 尚未取得时，即使已读取某个 keystore 的指纹，也不能据此宣称它就是历史发布签名；历史身份对应的可信证书固定值与安装兼容性验证仍待实际 APK 核对。

| 值 | 用途 | 从哪里取得 |
| --- | --- | --- |
| 证书 SHA-256 | 固定发布者身份，同一密钥签出的各版本应一致 | `keytool` 或可信历史 APK 的 `apksigner --print-certs` |
| APK 文件 SHA-256 | 校验某个下载文件是否完整，每个产物不同 | `Get-FileHash` 与该 Release 的 `SHA256SUMS` |

两者不能互换。证书指纹是公开信息，私钥、密码和令牌不是。

## 4. 配置 Action Key 与发布令牌

### 4.1 创建受限发布令牌

1. GitHub 个人 **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token**。
2. 选择本仓库所属的 Resource owner；Repository access 选 **Only select repositories**，只勾选这个仓库。
3. Repository permissions 设置 **Contents: Read and write**、**Workflows: Read and write**，其余保持最小默认权限。按组织要求完成令牌审批。
4. 设置合适的有效期并记录到期日，生成后复制令牌，按下一节保存为 `RELEASE_TOKEN`。不要写入仓库或聊天。

历史选源提交可能包含与当前默认分支不同的工作流文件，创建或更新其 Release/Tag 需要 Workflows 写权限。GitHub 官方 [Create a release](https://docs.github.com/en/rest/releases/releases#create-a-release) / [Update a release](https://docs.github.com/en/rest/releases/releases#update-a-release) 说明，此类 `target_commitish` 必须有修改 workflows 的授权，并明确：“The GITHUB_TOKEN available to GitHub Actions cannot be authorized for this.”

该令牌仅用于最后的 **Publish verified APKs and mapping** 步骤；读取运行、计划和来源时使用默认 token 的 `contents: read`、`actions: read`。不能通过工作流 `permissions:` 给默认 token 补出这项授权。

### 4.2 创建 Environment 并填写配置

仓库 **Settings → Environments → New environment**，名称精确填 **`Action Key`**；已有则直接打开。配置 **Deployment branches and tags → Selected branches and tags**，只允许分支 `master`。

在该 Environment 的 **Environment secrets → Add environment secret** 添加五项：

| Secret 名称 | 值 |
| --- | --- |
| `KEYSTORE_BASE64` | 第 3 节核对过的实际分发 keystore 的 Base64 |
| `KEYSTORE_PASSWORD` | 该 keystore 的真实密码 |
| `KEY_ALIAS` | 实际私钥别名，例如核对后为 `key0` |
| `KEY_PASSWORD` | 对应私钥密码；只有实际相同时才填成 keystore 密码 |
| `RELEASE_TOKEN` | 上一步创建的受限发布令牌 |

正式 keystore 的 Base64 同样直接写剪贴板：

```powershell
$releaseKeystorePath = Read-Host '输入实际分发 keystore 的完整路径'
[Convert]::ToBase64String([IO.File]::ReadAllBytes($releaseKeystorePath)) | Set-Clipboard
```

粘贴到 `KEYSTORE_BASE64` 并保存后执行 `Set-Clipboard -Value ''`。不要输出、提交或发送该值。

在 **Environment variables → Add environment variable** 添加必填变量 **`SIGNING_CERT_SHA256`**，值为第 3 节独立确认的证书 SHA-256；冒号分隔和大小写均可。它是公开证书指纹，不是 APK 文件哈希。

### 4.3 明确审批时机与令牌维护

**Required reviewers** 可选。启用后，每次日更、周更和手动发布都会等待审批；审批人在运行页 **Review deployments → Action Key → Approve and deploy** 放行。

Environment 审批发生在发布作业启动前，先于选源计划与构建，并非构建后的二次确认。手动点击 Hearth 的 **Run workflow** 是正式公开发布授权，不是试运行；首次准备时的 master SHA 要到审批通过、`prepare` 实际执行时才冻结。

令牌到期、撤销或权限变化时，重新创建只限本仓库且权限相同的令牌，更新 `Action Key` 中 `RELEASE_TOKEN`；确认替换有效后撤销旧令牌。令牌泄露时先撤销再替换。修复凭据后能否原运行重跑，取决于第 9 节的计划是否仍可恢复。

## 5. 日常 Den 构建与下载

1. master 推送自动触发；手动触发路径为 **Actions → Build Den APK → Run workflow → Branch: master → Run workflow**。
2. 若设置了 Den Secret，等待构建与三个上传步骤成功；这一步不创建 Release。
3. 打开运行的 **Summary → Artifacts**，选择一个 ABI artifact 下载 ZIP，解压后安装其中的 `.apk`。

| 设备 | 下载项 |
| --- | --- |
| 常见 64 位 ARM 手机 | `den-arm64-v8a` |
| 老款 32 位 ARM 设备 | `den-armeabi-v7a` |
| x86_64 模拟器 | `den-x86_64` |

Den artifact 请求最多保留 3 天。PR 页面没有 artifact 是正常行为；需要下载时使用 master 或手动构建。Den 不覆盖历史 Debug，跨包数据不会自动迁移。

## 6. 首次 Foxfire、Trail 与日常自动运行

### 6.1 首次 Foxfire

1. 确认第 1 节的合入日期已完整结束，且该日期最后一个合格 master 提交包含新版本字段和渠道配置。
2. 打开 **Actions → Release channels → Run workflow**：分支 `master`，`channel=foxfire`，`date` 填目标日（例如 `2026-12-02`），`version` 留空。
3. 点击运行；若等待 Environment 审批，按第 4 节处理。查看 **发布选择** 摘要和 `release-plan-foxfire`：确认目标日、完整 SHA 和版本。
4. 预期得到三个已签名 APK，发布到固定 Tag `foxfire` 上的单一滚动预发布；按第 8 节验收附件，Releases 页面应只有这一个 Foxfire 条目。没有当日来源会正常跳过，不回退前一天；构建失败也不换源码。

### 6.2 首次 Trail

> 历史备注：首个 Trail（2026-12-05）是例外，手动从已批准的 master 提交 `fcdf1a3d` 构建，入口选择 `channel=first-trail`，清单以 `source_kind=first-trail-master` 记录来源。以下为后续周版的常规流程。

1. 确认目标周五已结束。检查固定 Tag `foxfire` 的公开清单，源码日期应落在上周五至本周四（含首尾），对应上周六至本周五的七次晚间日更。
2. 同一入口选择 `channel=trail`，`date` 填目标周五，`version` 留空。例如 2026-12-05（周六）运行时填 `2026-12-04`，对应的源码日期为 `2026-11-27` 至 `2026-12-03`。
3. 核对计划的 `source_tag` 为 `foxfire`，SHA 与窗口内最后一次成功日更的清单一致。Trail 用该 SHA 重建 `.trail` 包。
4. 示例的预发布 Tag 为 `v1.0.0-trail.20261204`。清单早于源码窗口时跳过，晚于窗口说明来源已被覆盖，须用已保存的原计划重跑。

### 6.3 自动运行

按 UTC+8，Foxfire 由外部定时或手动 workflow_dispatch 触发（channel=foxfire），触发即以当时 master HEAD 为源、当天提交当天可发；不再使用 GitHub schedule，其高负载延迟/丢调度的问题随之消除。同一天再次触发且 HEAD 已变化时，版本名带当日发布序号（`.2`、`.3`……）并同步递增 versionCode 个位；同 HEAD 重复触发幂等跳过。Trail 同样由外部定时或手动触发（channel=trail），发出 Trail 前先完成当周五的 Foxfire 日更，再读取滚动清单。若日更中断使 Release 停在草稿态，先按第 9 节同日重跑修复。

默认选源取触发时的 master HEAD，源码日由该提交的 committer time（UTC+8）决定。外部定时器失联或漏跑时检查 Actions 状态，直接重新 dispatch 即可；补发用新的 **Run workflow** 显式填写目标日期（按该日最后提交重建）。

不要连续提交多个发布请求。并发组只有一个运行中和一个 pending 槽，`cancel-in-progress: false` 不阻止后来的请求替换 pending 运行。先检查 Actions 中等待、成功或取消状态；确实遗漏的期次再用明确日期补发。

### 6.4 一次性迁移：删除旧的按日期 Foxfire Release 与 Tag

滚动改造前曾按日期发布 `v1.0.0-foxfire.20261203`。新流程只读取固定 Tag `foxfire`，旧的按日期 Foxfire 条目不参与任何检查，保留或删除均不影响发布；但它会留在 Releases 页面，与「Foxfire 仅一个条目」的预期不符。用户已批准删除，需要仓库写入权限：

1. 打开仓库主页，文件列表右侧点击 **Releases**。
2. 找到 `v1.0.0-foxfire.20261203`，点击条目右侧的垃圾桶图标，再点 **Delete this release** 确认。删除 Release 不会删除 Git Tag 本身。
3. 删除残留 Tag：GitHub 网页端没有公开的 Tag 删除入口，在任一已克隆本仓库的位置执行 `git push origin :refs/tags/v1.0.0-foxfire.20261203`，再执行 `git fetch --prune --prune-tags` 清理本地引用。也可以改用一条命令同时删除 Release 与 Tag：`gh release delete v1.0.0-foxfire.20261203 --cleanup-tag -y`。
4. 回到 **Releases** 页面顶部切换到 **Tags** 标签，确认 `v1.0.0-foxfire.20261203` 已消失。

删除后无需任何数据修复：滚动 Release 由固定 Tag `foxfire` 的首次日更自行创建，Trail / Hearth 发布不受影响。

## 7. 发布 Hearth 稳定版

1. 核对现有 Hearth Tag、基础版本和日期编号。准备新产品版本时，在功能分支修改 `VERSION_NAME` 与中文 `CHANGELOG.md`，通过 PR 合入 master；已有正确且未发布的基础版本无需为了点击工作流再加一。
2. 等待对应 master 的 Den 构建成功，并完成必要的功能和数据兼容验收。构建成功不是功能验收；当前 `1.0.0` 只完成历史基准校正，Hearth 稳定发布仍须用户明确批准，本次校正不包含该授权。
3. 打开 **Actions → Release channels → Run workflow**：分支 `master`，`channel=hearth`，`version` 精确填来源 `VERSION_NAME`（例如当前为 `1.0.0`），正常新发布 `date` 留空。
4. 点击运行即授权正式发布；如果有 Environment 审批，先完成审批，再核对准备时实际冻结的 master SHA。之后即使 master 前进，原运行也使用冻结的 SHA。
5. 等待发布步骤成功，进入 **Code → Releases** 检查 `v<基础版本>`、Latest 标记、来源和第 8 节全部附件。不要手工创建 Tag，也不要手工将草稿提前公开。

版本文件只含 `VERSION_NAME` 和 `VERSION_CODE_FLOOR`。下限目前为 3，不是计数器，日更、周更、重试均不递增；旧 `VERSION_CODE` 字段没有兼容别名，不能继续使用。

历史 `1.0.0-beta` 按已分发版本保护数据，不因缺少 GitHub Tag/Release 而视为未分发。新 `.den`、`.foxfire`、`.trail` 包名保持不变，不覆盖旧 `.beta`，不将 Trail 改回 `.beta`，不自动搬迁或删除旧数据。版本号更大仍不足以覆盖安装，必须同时满足相同包名、相同签名及 Android 版本检查。

分发编号按选期日期生成，并在同渠道严格递增；基础语义化版本也不能回退。本次基准校正不推断下一次 PATCH/MINOR。**同一天不能发布第二个不同 Hearth 版本**。如需纠正已公开版本，准备新版本并等待符合规则的日期；不得填写虚假未来日期绕过限制。

## 8. 验收、下载与保留混淆映射

每次公开发布后同时检查运行结果和 Release 页面；绿色跳过不代表创建了版本。Release 必须有以下六个自定义附件（GitHub 自动提供的 Source code 压缩包不计入）：

- 三个 APK，ABI 分别为 `arm64-v8a`、`armeabi-v7a`、`x86_64`。
- `mapping.txt`：该次混淆构建的映射。
- `release-manifest.json`：来源 SHA、渠道、选期、版本及产物记录，Trail 另含 `source_tag`。
- `SHA256SUMS`：三个 APK 与 `mapping.txt` 的文件 SHA-256。

核对 Tag/SHA 与原计划一致（Foxfire 的 Tag 固定为 `foxfire`，指向源码 SHA），APK 包名属于正确渠道；Foxfire/Trail 为 prerelease，只有 Hearth 为 Latest。APK 的 `BUILD_DATE` 记录实际构建日，可能不同于 Foxfire 源码日或 Trail 选期。

下载适合设备的 APK，并下载同一 Release 的 `SHA256SUMS`。在 PowerShell 检查文件哈希：

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath '<下载的APK路径>'
```

将 `Hash` 与 `SHA256SUMS` 中该文件名一行比较，大小写可忽略；这是文件完整性检查，不是证书指纹校验。

Foxfire、Trail、Hearth 均混淆。处理混淆崩溃时，先确认用户的完整版本和渠道，再下载**该 Release** 的 `mapping.txt`，核对其清单记录及校验和后用于还原堆栈；不能借用相同源码或相邻版本的映射。滚动 Foxfire 只保留当日构建的映射，更早日期日更的映射已随每日覆盖丢失；先让用户更新到最新日更再收集崩溃。

Trail / Hearth Release 的 `mapping.txt` 与其他附件须永久保留，不随 Actions artifact 清理；Foxfire 滚动 Release 仅保留当日构建的映射（取舍见 [VERSIONING 第 6 节](VERSIONING.md#6-中文更新日志与来源清单)）。发布计划和分发 APK artifact 请求最多保留 30 天，Den 最多 3 天，实际可能受仓库或组织策略缩短；不要只在会过期的 artifact 中保存崩溃映射。

不要在 **Settings → General → Releases** 启用 **Enable release immutability**（GitHub 原生不可变发布）：滚动 Foxfire 需要每日移动 Tag 并整体替换附件，启用后日更会被 GitHub 拒绝。Trail / Hearth 的不可变由发布脚本的公开产物校验保证，不依赖该开关。

## 9. 失败重跑、草稿修复与补发

| 操作 | 结果与适用场景 |
| --- | --- |
| 原运行 **Re-run failed jobs / Re-run all jobs** | 恢复原 `release-plan-<channel>`，保留 SHA、日期、来源 Tag、版本号；适合凭据或网络修复后继续同一次发布 |
| 新的 **Run workflow** | 新建运行并重新选源；补发必须显式填 `date`，Hearth 会冻结准备时的新 master，不能当成旧计划恢复 |

原运行重跑还受 GitHub 自身限制：只能在原始运行起 30 天内发起 Re-run，重跑不会重置这个窗口。计划 artifact 请求最多保留 30 天且可能更早消失，两项条件都要满足；计划缺失、过期或同名候选有歧义就停止。即使第一次在保存计划之前失败，也要新建运行并明确选期。

旧 Trail 周日计划和清单按原日期重验。新建 Trail 补发运行须显式填写已结束的周五，重新检查滚动清单。原计划已记录无来源跳过时，重跑仍会跳过。

工作流运行期间，人工不得编辑或公开同一个草稿，也不要同时启动针对它的发布。代码检查无法单独阻止人工并发修改造成的竞态；先确认对应运行已结束，再调查或处理草稿。

上传中断留下的草稿可由匹配原 SHA 和元数据的运行补齐。若发现意外附件或来源冲突，先人工核对草稿 Tag、目标 SHA、计划和附件用途；不要为通过检查盲删附件或提前发布。确认仅为错误草稿附件后，再在该草稿编辑页删除经确认的附件并重跑。

Trail / Hearth 公开后不可覆盖或改写附件，精确重试只校验一致后结束。Foxfire 滚动 Release 是唯一例外：仅由日更按 6.3 的固定顺序整体替换；日更中断会把滚动 Release 留在草稿态（当日构建部分上传），用原运行**同日 Re-run** 恢复保存的计划并修复，期间不要手工公开。更早日期补发不可能：其 versionCode 低于滚动 Release 当前编号会被拒绝，需要旧构建就从 Git 历史自行构建，或先更新到最新日更。出现错误产物须按新版本发布纠正，不能删除旧公开记录来绕过单调检查。若旧公开清单缺失、损坏或附件不完整，先由维护者依据可信原计划和原产物调查；提高版本并不保证绕过损坏元数据的校验。较旧日期补发被同渠道新版本阻断时，接受该限制，不伪造日期。

## 10. 排障速查

| 现象 | 人工检查与下一步 |
| --- | --- |
| 缺少 Den Secret | 在仓库 Actions secrets 配置 `DEN_KEYSTORE_BASE64`；确认不是错放在 `Action Key`，PR 本来就不读取它 |
| 缺少分发 secrets / 指纹 | 在 Environment `Action Key` 核对五个 Secret 与变量 `SIGNING_CERT_SHA256`，名称、范围、值均要正确 |
| `403` / 发布令牌失败 | 核对 `RELEASE_TOKEN` 有效期、仓库选择、Contents/Workflows 写权限及组织审批；替换后按计划是否存在选择重跑或新建 |
| 等待 Environment 审批 | 运行页 `Review deployments`；核对分支限制允许 master，审批后才会选源与构建，日更/周更同样会等待 |
| SDK 安装或验证失败 | 检查 JDK 21、Platform 37、Build Tools 36.0.0 及 setup-android action 的安装日志；不要忽略安装错误 |
| keystore 密码/别名错误 | 用第 3 节 `keytool` 在本机验证实际文件与别名；更新对应密码，不在聊天中提供密码 |
| 签名证书不匹配 | 对照实际 keystore 和可信历史 APK；确认上传了正确密钥，禁止直接把预期指纹改为失败 APK 的值 |
| 当日或整周没有来源 | Foxfire 核对前一完整自然日的主线提交；Trail 核对滚动清单的源码日期是否落在目标周五之前的七天内 |
| 滚动 Foxfire 停在草稿 / 附件不全 | 日更中断：原运行同日 Re-run 修复并完成发布，期间不要手工编辑或公开草稿 |
| 更早日期 Foxfire 补发被拒 | 预期行为：旧日期 versionCode 低于滚动 Release 当前编号；改为发布更新的日期，需要旧构建从 Git 历史自行构建 |
| 日更无法移动 Tag / 替换附件 | 检查 Settings → General → Releases 是否误启用 Enable release immutability；与滚动 Foxfire 互斥，关闭后重试 |
| Releases 页面残留按日期 Foxfire 条目 | 按 6.4 一次性删除旧 Release 与 Tag；无论是否删除，新检查只读取固定 Tag `foxfire` |
| 来源仍是旧版本 schema | 选择包含新 `VERSION_CODE_FLOOR` 和四渠道配置、且已结束的日期；首次合入当日尚未结束则等待 |
| 旧日期或语义化版本回退被拒 | 检查同渠道已发布清单；改用符合真实选期与版本规则的新发布，不修改历史编号 |
| 首次失败没有计划 / 计划过期 | 原运行不能重选；新建运行并显式填目标日期，核对其重新选择的 SHA |
| 草稿缺附件 / 存在额外附件 | 检查失败上传步骤；匹配草稿可重跑补齐，额外附件先人工审查，公开版本不修补覆盖 |
| APK 安装签名冲突 | 检查是否更换 Den 密钥或分发密钥；恢复正确身份，不将卸载清数据作为默认修复 |

## 11. 本地诊断的边界

本地 Foxfire/Trail/Hearth 在未提供签名密钥时可能生成未签名 APK；`assemble` 成功不足以分发。正式发布使用 Actions，并对三份 APK 的签名身份与固定证书指纹进行校验；公开发布脚本也执行该校验，不能靠跳过工作流步骤绕过。

必要时从该运行下载 `release-plan-<channel>`，解压出 `release-plan.json`，将三个 APK 放入同一目录。仅做诊断时可在仓库根目录执行：

```powershell
python tools/verify_release_apks.py --plan '<release-plan.json路径>' --apk-dir '<三个APK所在目录>' --expected-cert-sha256 '<已独立核对的证书SHA256>' --sdk '<AndroidSDK根目录>'
```

`--sdk` 可省略，但此时必须设置 `ANDROID_HOME`。该验证器不读取 `local.properties` 的 `sdk.dir`；Gradle 能找到 SDK 不代表验证器也能找到。该命令只验证，不创建 Release。

维护发布工具时，在仓库根目录手动运行 `python -m unittest discover -s tools/tests -p "test_*.py" -v`，已安装 actionlint 时再运行 `actionlint` 检查工作流；主 CI 只构建 APK。记录结果时分别说明本地构建、签名验证、功能验收和远端公开发布，未执行的步骤不能标为通过。
