# Badger 更新日志

本文件记录合入相关变更时维护的中文更新说明；未分发内容单独标注。Foxfire / Trail / Hearth 发布时附上所选源码提交中的本文件，不生成机器人版本提交。规则见 [docs/VERSIONING.md](docs/VERSIONING.md)。

## Badger 1.0.0 新渠道（未分发）

本节记录新渠道中尚未分发的改动；Foxfire 滚动 Release 改造尚未分发、未在远端流水线验证，也不代表授权 `1.0.0` Hearth 稳定发布。基础版本依据下方用户指定的历史 Beta 校正为 `1.0.0`，历史下限仍为 3；不推断下一次 PATCH/MINOR。

### 新增

- 定义 Den、Foxfire、Trail、Hearth 四个真实 Gradle buildType：`den`、`foxfire`、`trail`、`hearth`，`BuildConfig.BUILD_TYPE` 与渠道名一致。Den 用于开发验证；Foxfire 为每日 Edge；Trail 为每周精选；Hearth 为手动授权的稳定版。
- 增加 Foxfire 每日 UTC+8 01:17 选取前一完整日 master first-parent 最后提交的流程，无提交则跳过，构建失败不回退更早源码。
- 增加 Foxfire 滚动发布：固定 Tag `foxfire` 上全程只有一个 Release 条目，每日按「转回草稿 → 移动 Tag 到当日源码 → `--clobber` 整体替换三个 APK、`mapping.txt`、`release-manifest.json`、`SHA256SUMS` → 校验 → 保持 prerelease、非 Latest 重新公开」更新。APK 内 `versionName` 仍为 `<基础版本>-foxfire.YYYYMMDD`、`versionCode` 仍为 `YYYYMMDD×10+1`，`.foxfire` 安装升级不受影响。Releases 页面预期形态为 Foxfire 仅 1 个滚动条目、Trail 每周 1 条、Hearth 每版本 1 条。
- 增加 Trail 周一等待同次 Foxfire 结束后，读取滚动 Foxfire Release 当前来源清单（即目标周内最后一次成功日更）并以同一 SHA 重新构建 `.trail` 包的流程，记录来源 Foxfire Tag（固定 Tag `foxfire`）。清单日期不在目标周内（整周没有 Foxfire 更新）或取消运行则跳过 Trail。
- 增加构建前保存的 `release-plan-<channel>` artifact，保留 30 天；Actions 原运行重跑恢复原 SHA、日期、来源 Tag 和版本号。尚无保存计划时，首次选期与周一判断使用原始运行 `created_at` 的 UTC+8 日期，默认选期通过 `--as-of` 固定。
- 增加三个 ABI APK 的固定签名证书、文件名、包名、版本、非调试属性和原生 ABI 检查；公开发布 CLI 同样要求并校验预期证书指纹。
- 增加永久 Release 附件 `mapping.txt`，在 `release-manifest.json` 中记录映射信息，`SHA256SUMS` 同时覆盖三个 APK 与混淆映射，便于按具体版本还原崩溃。
- 新增 [发布操作手册](docs/RELEASING.md)，说明密钥核对、GitHub 配置、首次发布、下载验收、重跑与排障。

### 优化

- 重做标签管理页：搜索、来源筛选与标签列表统一呈现，全部／手动／AI 支持点选和左右横滑；名称、颜色和色点开关集中编辑，行尾更多使用锚定 ListPopup 承载编辑、合并与删除；多选提供明确入口与删除确认，保留自定义颜色并增加具名预设色。
- 标签编辑失败保留输入并就地提示；搜索后的全选仅作用于当前结果，批量操作分别反馈成功与失败，加载失败支持真实重试。标签合并、删除和整组编辑使用事务，避免部分写入与关联信息丢失。
- 标签管理继续完善搜索与纠错：清除来源筛选保留关键词，后台改名／来源变动清理隐藏选择，合并确认可返回原查询重新选择；单项编辑与批量调色支持旋转恢复草稿，颜色输入严格校验并提供读屏错误提示。最新操作反馈替换旧提示，底部反馈栏为列表预留空间，避免挡住后续操作。

- QQ 好友导入改为独立任务页：统一文件选择、头像列表预览、重复项处理、分阶段进度和常驻结果；重复项使用紧凑下拉选择，说明按需展开，批量入口与确认按钮固定，返回复核保留勾选和列表位置。
- 导入结果区分主动跳过与处理失败，提示部分写入的可能性；提交前重新核对重复联系人，映射变化时返回确认，本人名片不允许通过好友导入替换；读取可取消，写入防止重复确认。

- 首次引导缩减为欢迎、添加社交账号、确认名片三步；第一个平台可用的昵称和头像作为默认资料，手动编辑优先保留，确认保存后直接进入首页。导航栏和名片背景设置留在日常入口，移除重复说明和独立完成页。
- 引导草稿支持返回和状态恢复；保存失败可重试，保存期间禁止重复提交或返回，不再通过滑动绕过资料保存。
- 确认名片页保留原有头像、昵称布局，移除无操作的平台名称摘要；自动用第一个平台的资料填入昵称占位及头像，支持纯账号输入。复用通用平台解析器，获取失败仍可手填并继续，迟到结果不覆盖手动资料或已修改的账号。

- 构建任务统一为 `assembleDen`、`assembleFoxfire`、`assembleTrail`、`assembleHearth`，APK 输出目录对应 `apk/den/`、`apk/foxfire/`、`apk/trail/`、`apk/hearth/`。通过 `beforeVariants` 禁用内置 `debug` / `release` 变体，旧任务不再可用，不提供兼容别名。
- Den 专属资源迁至 `app/src/den/`；分发签名配置名称改为 `hearth`，Hearth 原正式包名和签名密钥不变。
- 按用户指定的历史 Beta 将基础版本校正为 `VERSION_NAME=1.0.0`，历史下限字段保持 `VERSION_CODE_FLOOR=3`；旧 `VERSION_CODE` 无兼容别名，Alpha/Beta 序号字段也已移除。分发版本号按选期日期与渠道序位生成，须严格高于历史下限并在各渠道包名内分别严格递增；同渠道基础语义化版本也不得回退。不再自动递增或提交版本文件。
- 发布先建立草稿，全部 APK、来源清单和校验和上传完成后才公开；精确重试校验不可变来源，只修复匹配的草稿。Trail / Hearth 不覆盖已公开 Release；Foxfire 滚动 Release 由日更按固定顺序整体替换，同日重跑幂等，更早日期补发与基础语义化版本回退被拒绝。
- 移除 GitHub 原生不可变发布（Enable release immutability）的启用建议：滚动 Foxfire 需要每日改写 Tag 与附件，与该保护互斥；文档改为明确不要启用，Trail / Hearth 的不可变由发布校验保证。
- Hearth 仅从 Actions 手动授权入口准备发布，冻结当时 origin/master 的 SHA；master 前进后构建及重跑仍使用原 SHA，并要求其仍在 master 祖先链中。版本输入须匹配冻结来源的基础版本。只有 Hearth 可成为 Latest，不再通过推送 Tag 触发发布。
- 发布工作流默认 token 仅具备 `contents: read` 与 `actions: read`；仅最终公开发布步骤使用本仓库专用 `RELEASE_TOKEN`，支持历史选源涉及工作流差异的发布。
- 复用公开版本时核对三个 APK 与映射的记录、附件名称与大小、`uploaded` 状态、SHA-256 格式及校验和附件存在；缺失或不完整的公开清单会阻止相关操作，不猜测或覆盖修复。该检查不等于下载远端产物重新计算哈希。
- 统一 JDK 21 工具链（不限定厂商）、Android SDK Platform 37 与 Build Tools 36.0.0；Actions 复用预装 SDK，组件安装失败立即中止。
- Foxfire、Trail、Hearth 在 `Action Key` 配置五项 Secret 和必填证书变量 `SIGNING_CERT_SHA256`。Environment 审批发生在选源与构建前，日更和周更也会等待。
- master/手动 Den CI 从仓库 Secret `DEN_KEYSTORE_BASE64` 恢复固定开发签名；PR 不读取密钥 Secret、不上传产物。Den artifact 按 ABI 分开请求最多保留 3 天，分发 artifact 请求最多保留 30 天，实际受仓库和组织策略限制；主 CI 不运行测试。

### 修复

- 扫码页取景框中央显示为黑色：镂空依赖的 `BlendMode.Clear` 在预览改为 TextureView 合成后会穿透擦除相机像素，现在遮罩绘制在离屏合成层内，Clear 只作用于遮罩自身。
- 扫码页切换模式或开关闪光灯不再整组重绑相机：绑定只执行一次，模式与闪光灯改由分析器内读取；原重绑会产生约 330ms 黑窗并拖卡进入动画。
- 添加平台返回联系人详情时保留已有正文和滚动位置，资料在后台刷新，避免转场中切换到全页加载态；同一联系人的标签订阅不再重复创建。
- 空白添加平台页恢复系统预测返回，有草稿、页内子步骤和保存中的返回保护继续保留；保留导航原有进出节奏，表单错误提示随所属步骤一起退出。自动输入页不再提前构建未显示的手动平台拼音索引和列表，减少进场期间的主线程工作。
- Den 签名不再复制默认 `debug` 配置。本地首次执行 `validateSigningDen` 时，由依赖任务 `generateDenKeystore` 自动生成仓库外的 `~/.android/badger-den.keystore`（别名 `den`），后续复用；非 PR CI 使用配置好的固定密钥，无需逐次提供开发密码，分发签名密钥不受影响。
- `BUILD_DATE` 使用实际 UTC+8 构建日期，与来源日、周选期及重跑计划日期分开。
- 修正 README 中过时的 Build Tools 版本、构建变体和机器专属 JDK 路径说明，补充 Actions 手动选期与补跑入口。
- 修正本文件指向版本规则的相对链接。
- 移除 QQ 自动推送工作流及发布链路中的 QQ 自动化依赖。

### 注意事项

- Den 包名改为 `.den`，固定版本号仍为 3，使用首次自动生成的独立开发密钥。Den 独立安装，不覆盖旧 Debug，也不自动迁移旧包数据；此次变更不授权卸载旧应用或删除其数据。Hearth 保留原正式安装身份。Foxfire / Trail 不覆盖历史 `.alpha` / `.beta`，不执行静默跨包数据迁移，历史数据库兼容规则继续有效。
- 同渠道旧日期补发若版本号低于已公开版本则拒绝；跨渠道互不阻断。同一天不能发布第二个不同版本的 Hearth；Trail / Hearth 公开产物不可覆盖，Foxfire 滚动 Release 由日更整体替换。
- Re-run jobs 恢复原计划；计划过期、有歧义或缺失时拒绝重新选源，包括计划被手动删除或首次运行在保存前失败。新的 Run workflow 是一次新选择，补发须显式填写原目标日期，不能视为原计划恢复。
- GitHub 定时任务可能延迟、漏跑或因公共仓库长期无活动而停用，需从 Actions 检查并手动补跑；本地验证不能替代远端发布验收。
- 历史基准校正不代表新版本分发；`1.0.0` Hearth 正式发布仍需用户明确批准。旧 `.beta` 只有在包名与签名一致且通过版本检查时才能覆盖升级，不能只靠更大版本号；本次不改变 Trail 包名，也不迁移或删除旧数据。
- 滚动覆盖会丢失更早日期日更的 `mapping.txt` 与 `SHA256SUMS`：被覆盖后无法还原旧日更的混淆堆栈。预览渠道接受该取舍，用户应更新到最新日更；需要保留最近 N 天映射时另行扩展。
- Foxfire 日更中断会把滚动 Release 留在草稿（部分上传）状态：用原运行同日 Re-run 修复；更早日期补发不可能（versionCode 更低被拒绝）。
- 旧的按日期 Foxfire 条目 `v1.0.0-foxfire.20261203` 已获用户批准手动删除（先删 Release 再删 Tag，步骤见发布操作手册）；无论是否删除，新检查只读取固定 Tag `foxfire`。上述滚动改造尚未在远端验证，不代表已创建或授权任何新 Release。

## 历史 1.0.0-beta（用户指定基准）

- 用户指定上一发布 APK 为 `Badger-1.0.0-beta-3-arm64-v8a-20260612-1203.apk`。按已分发版本保护历史数据和数据库迁移；不能因没有 GitHub Tag/Release 就认定未分发。
- 历史源码 `d83b7f6a:app/build.gradle.kts` 支持 `versionName=1.0.0-beta`、`versionCode=3`、包名 `top.mcxiafeng.badger.beta` 及对应命名规则；该 Git 引用不是已确认的此 APK 构建 SHA。
- 实际旧 APK 尚未找到，未核验其安装 Manifest、签名证书、证书指纹或文件 SHA-256。取得文件后再验证历史签名身份和安装兼容性。
- 文件名中的时间标识不作为真实发布时间；本节不补造旧版功能或发布日志。证据边界见 [历史基准说明](docs/VERSIONING.md#31-历史发布基准与证据边界)。
