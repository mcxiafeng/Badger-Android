<div align="center">

<img src="./docs/assets/badger-logo.svg" width="112" height="112" alt="Badger 小猫名片图标">

# Badger

Android 电子名片夹。把一个人的多个社交账号收在同一张名片里，见面时扫码保存，之后用标签和名片夹找回来。

[下载 APK](https://github.com/mcxiafeng/Badger-Android/releases) · [本地构建](#本地构建) · [问题反馈](https://github.com/mcxiafeng/Badger-Android/issues)

</div>

## 能做什么

- **收录联系人**。用相机扫码、从相册识别二维码，或手动录入。拍摄纸质名片后可提取文字，配置 AI 服务后可辅助识别字段。也支持从 QAuxv 导出的好友文件批量导入。
- **整理名片夹**。给联系人加备注和标签，按活动或用途分夹，随时搜索。名片夹支持 JSON 文件导入和导出。
- **出示我的名片**。管理自己的多个社交账号，选择要出示的平台和对应二维码。支持写入 NFC 标签，配置 short.io 后还可以更新标签中短链的跳转目标。

支持记录 QQ、QQ 群、微信、哔哩哔哩、抖音、微博、小红书、GitHub、Telegram、Telegram 群、Facebook、X 和个人网站。链接识别和资料补全能力因平台而异。

## 本地使用与多设备同步

打开 App 就可以在本地用户空间添加和整理名片。需要跨设备使用时，可在「用户与同步」中连接兼容的 Badger Go 服务并登录，在同一账号下同步联系人、我的名片、名片夹、标签、待办及相关图片。待办按协议能力握手同步（schema 3 起）：仅连接支持 schema 3 的服务端时上传，否则留在本机。

本地用户和各登录账号使用独立的资料空间。登录后可在「本地资料导入」中预览并选择要复制的内容。两端对同一字段的修改发生冲突时，可以查看差异并选择保留的内容。详见 [账号与同步说明](./docs/account-sync.md)。

## 安装

支持 Android 8.0（API 26）及以上版本。按设备架构选择一个 APK，常见的 64 位手机使用 `arm64-v8a`，32 位 ARM 设备使用 `armeabi-v7a`，x86_64 模拟器使用 `x86_64`。下载地址见 [GitHub Releases](https://github.com/mcxiafeng/Badger-Android/releases)。

相机用于扫码和拍摄名片。写入实体标签需要支持 NFC 的设备。账号同步、在线补全、联网 AI 和动态短链需要网络。

## 构建与发布渠道

Den → Foxfire → Trail → Hearth 分别用于开发验证、每日 Edge、每周精选和正式稳定发布。可下载版本以 GitHub Releases 和 Actions 的实际成功产物为准。

维护者从 [发布操作手册](./docs/RELEASING.md) 开始：按步骤配置密钥、证书指纹和令牌，完成首次合入、发布验收、下载与失败恢复。版本与选源的技术契约见 [VERSIONING.md](./docs/VERSIONING.md)。

当前基础版本为 `1.0.0`，历史下限仍为 3，依据用户指定的上一发布版本 `1.0.0-beta` 校正；新渠道示例为 `1.0.0-foxfire.YYYYMMDD`、`1.0.0-trail.YYYYMMDD`。历史源码支持版本与包名配置，但指定旧 APK 尚未找到，未验证其实际内容或签名，详见 [历史基准](./docs/VERSIONING.md#31-历史发布基准与证据边界)。本次校正不代表已发布或授权发布 `1.0.0` Hearth。

| 渠道 | 来源与用途 | 获取方式 |
| --- | --- | --- |
| Den | PR 构建验证；master 推送或手动构建提供开发 APK | Actions artifact，按 ABI 分开，保留 3 天；PR 不上传产物 |
| Foxfire | 每日 UTC+8 01:17 选前一完整日的最后一个 master first-parent 提交，无提交则跳过；发布到固定 Tag `foxfire` 的单一滚动 Release，每日整体替换附件 | GitHub 滚动 prerelease，全程仅一个条目；分发 artifact 保留 30 天 |
| Trail | 周一等待同次 Foxfire 结束，读取滚动 Foxfire Release 当前清单（即目标周内最后一次成功日更）的同一 SHA 重建；整周没有 Foxfire 更新或取消运行则跳过 | GitHub prerelease，逐周不可变；分发 artifact 保留 30 天 |
| Hearth | 手动授权，在准备时冻结当前 origin/master SHA；构建与重跑使用该 SHA，输入版本必须匹配其 VERSION_NAME | 正式 GitHub Release，唯一可标为 Latest 的渠道；artifact 保留 30 天 |

上述 artifact 天数是工作流请求的保留上限，实际可能因仓库或组织策略缩短；原运行 Re-run 另受原始运行起 30 天的窗口限制。具体恢复方式见 [发布操作手册](./docs/RELEASING.md#9-失败重跑草稿修复与补发)。

Releases 页面预期形态：Foxfire 全程只有一个固定 Tag `foxfire` 上的滚动条目（每日更新；APK 内版本名仍为 `1.0.0-foxfire.YYYYMMDD`，升级不受影响）；Trail 每周一条、Hearth 每版本一条，均不可变。滚动覆盖会丢失更早日期日更的 `mapping.txt` 与 `SHA256SUMS`，仅保留当日构建的映射。

四包可共存。Den 使用新的 `.den` 包名、固定版本号 3 和首次自动生成的独立开发密钥，作为独立应用安装，不覆盖旧 Debug，也不自动迁移其数据。Hearth 沿用原正式包名和签名身份，签名配置名称为 `hearth`。Foxfire / Trail 使用 `.foxfire` / `.trail`，不会覆盖旧 `.alpha` / `.beta`，也不会静默迁移旧包数据。覆盖升级须满足相同包名、相同签名及版本检查，单凭更大版本号不能覆盖旧 `.beta`；Trail 不改回旧包名。渠道变更不要求卸载旧应用或删除其数据，历史已分发 Beta 的数据库兼容责任继续保留。

从 **Actions → Release channels → Run workflow** 选择 `master` 和目标渠道。首次选源以原始运行的 `created_at` 转为 UTC+8 后的日期为基准：`date` 留空时，Foxfire 选基准日的前一天、Trail 选此前最近已结束的周日、Hearth 选基准日；周一判定也使用该基准。Hearth 必填 `version`，点击运行即授权本次正式发布，`1.0.0` 另须用户明确批准。

工作流在构建前保存 `release-plan-<channel>` artifact，保留 30 天。**Re-run jobs 恢复原计划**的 SHA、日期、来源 Foxfire Tag 和版本号；master 前进不改变已冻结的 Hearth 来源，但仍须通过祖先关系校验。计划过期、有歧义或重跑时缺失均拒绝继续，包括初次运行在保存计划前失败的情况。**新的 Run workflow 会重新选源**，补发必须显式填写 `date`，不能替代原计划恢复。

Tag 推送不触发发布，QQ 自动推送已移除。定时任务可能延迟、漏跑或因公共仓库长期无活动而停用，可检查 Actions 并新建运行补发。完整操作见 [版本与发布指南](./docs/VERSIONING.md#8-actions-使用与故障补跑)。分发版本号须严格高于历史下限，并在各渠道包名内分别递增；同渠道基础语义化版本也不得回退。`version.properties` 仅含 `VERSION_NAME` 与 `VERSION_CODE_FLOOR`（历史下限，目前为 3），不按日更递增；工作流不自动提交或修改基础版本。APK 的 `BUILD_DATE` 是实际构建日，可能不同于版本选期。

## 本地构建

Android 客户端使用 Kotlin、Jetpack Compose、Miuix、Hilt 和 Room。构建需要 JDK **21**、Android SDK Platform **37** 和 Build Tools **36.0.0**，仓库包含 Gradle Wrapper。Gradle daemon toolchain 接受任意厂商的 JDK 21，不需要配置机器专属的 `org.gradle.java.home`。

```bash
./gradlew :app:assembleDen
```

从仓库根目录执行。Windows 命令提示符使用 `gradlew.bat :app:assembleDen`。设置本机 SDK 位置（`ANDROID_HOME` 或 `local.properties` 的 `sdk.dir`），确保所需组件已安装。Actions 使用 runner 预装 SDK，通过 SDK channel 3 安装 `platforms;android-37` 和 `build-tools;36.0.0`；安装失败会中止构建。

| 渠道 / Gradle buildType | Gradle 任务 | APK 目录 |
| --- | --- | --- |
| Den / den | `:app:assembleDen` | `app/build/outputs/apk/den/` |
| Foxfire / foxfire | `:app:assembleFoxfire` | `app/build/outputs/apk/foxfire/` |
| Trail / trail | `:app:assembleTrail` | `app/build/outputs/apk/trail/` |
| Hearth / hearth | `:app:assembleHearth` | `app/build/outputs/apk/hearth/` |

四个 buildType 均为真实渠道，`BuildConfig.BUILD_TYPE` 分别为 `den`、`foxfire`、`trail`、`hearth`。内置 `debug` / `release` 变体通过 `beforeVariants` 禁用，旧任务不可用，也没有兼容别名。Den 专属资源位于 `app/src/den/`。

Den 本地首次签名验证自动生成仓库外的 `~/.android/badger-den.keystore`，后续复用，无需你提供密码。master/手动 CI 必须从仓库 Secret `DEN_KEYSTORE_BASE64` 恢复同一开发密钥，使下载的 Den APK 签名稳定；PR 不读取该 Secret，使用临时密钥且不上传 APK。分发签名密钥不受影响，配置步骤见 [手册第 2 节](./docs/RELEASING.md#2-配置-den-的固定开发签名)。

每个变体按三个 ABI 生成独立 APK。Foxfire、Trail、Hearth 本地签名需要 `KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`；`BADGER_RELEASE_DATE=YYYY-MM-DD` 固定分发版本的选期日期，未设置时本地 Gradle 使用 UTC+8 当前日，**不会自动执行 Actions 的日/周选源**。本地构建不创建 Release，未配置分发签名时可能生成未签名 APK，不能仅因 `assemble` 成功就分发。

Foxfire、Trail、Hearth 在 **`Action Key`** Environment 配置五个 Secret（四项签名配置及 `RELEASE_TOKEN`）和必填证书变量 `SIGNING_CERT_SHA256`。默认 token 只读，最后的发布步骤使用仅限本仓库、具有 Contents/Workflows 写权限的令牌。Environment 审批若启用，会在选源和构建前阻塞日更、周更与手动发布；Hearth 在审批后的准备步骤冻结来源。完整字段与 UI 路径见 [手册第 3–4 节](./docs/RELEASING.md#3-核对分发密钥和证书指纹)。

发布前校验全部三个 APK 的固定签名证书、安装身份和 ABI；三个 APK、永久保存的 `mapping.txt`、来源清单及 `SHA256SUMS` 上传到草稿齐全后才公开。下载验签、文件校验与崩溃映射使用见 [手册第 8 节](./docs/RELEASING.md#8-验收下载与保留混淆映射)。公开产物的元数据校验不等于下载 APK 重新计算哈希。主 CI 只构建 APK；本地 unittest 与 actionlint 要求见 [验证要求](./docs/VERSIONING.md#83-agent-执行与验证记录)。

## 反馈与贡献

报告问题时请附上 App 版本、Android 版本、复现步骤和脱敏日志。新增平台适配时，欢迎附上可公开分享的样本链接。提交代码前请阅读 [开发指南](./AGENTS.md)。

- QQ 群 `1106424576`
- [Telegram 群](https://t.me/+TCvPsqPXQltjOWM1)
- [Matrix 房间](https://matrix.to/#/#Open-Badger-APP:matrix.org)

## 许可证

本项目采用 GNU GPL v3，完整条款见 [LICENSE](./LICENSE)。
