<div align="center">

<img src="./docs/assets/badger-logo.svg" width="112" height="112" alt="Badger 小猫名片图标">

# Badger

<p>
  <a href="./LICENSE"><img alt="GPL-3.0" src="https://img.shields.io/github/license/mcxiafeng/Badger-Android"></a>
  <a href="https://github.com/mcxiafeng/Badger-Android/releases"><img alt="最新版本" src="https://img.shields.io/github/v/release/mcxiafeng/Badger-Android?include_prereleases"></a>
  <a href="https://github.com/mcxiafeng/Badger-Android/actions/workflows/ci.yml"><img alt="CI 状态" src="https://github.com/mcxiafeng/Badger-Android/actions/workflows/ci.yml/badge.svg"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
</p>

交换名片，记下约定。

见面时，扫码存下新朋友的联系方式；约好周六返图，就给这件事设个提醒。

免费开源 · 无广告和内购 · 资料存在手机里

[官网](https://badger.mcxiafeng.top) · [下载 APK](https://github.com/mcxiafeng/Badger-Android/releases) · [本地构建](#本地构建) · [问题反馈](https://github.com/mcxiafeng/Badger-Android/issues)

</div>

## 能做什么

### 首页 · 想分享哪个平台，就亮哪个码

把常用账号加进首页，见面时选一个平台出码，点一下头像把二维码转向对方。支持 NFC 碰一碰交换名片，也可以长按名片把当前平台的链接写入实体标签；配置 short.io 后，还可以更新标签中短链的跳转目标。

<p>
  <a href="./docs/assets/screens/home.webp"><img src="./docs/assets/screens/home.webp" width="220" alt="首页：平台名片"></a>
  <a href="./docs/assets/screens/share.webp"><img src="./docs/assets/screens/share.webp" width="220" alt="出示二维码"></a>
</p>

### 联系人 · 一个人，一张名片

微信、B站、邮箱，都收在同一个人名下。扫码收录，或拍摄纸质名片提取文字（配置 AI 服务后可辅助识别字段），加上活动标签；回家搜名字、账号或标签，就能找回对方。也支持从 QAuxiliary 导出的好友文件批量导入。

<p>
  <a href="./docs/assets/screens/contacts.webp"><img src="./docs/assets/screens/contacts.webp" width="200" alt="联系人列表"></a>
  <a href="./docs/assets/screens/scan.webp"><img src="./docs/assets/screens/scan.webp" width="200" alt="扫码收录"></a>
  <a href="./docs/assets/screens/contact-detail.webp"><img src="./docs/assets/screens/contact-detail.webp" width="200" alt="联系人详情"></a>
</p>

### 待办 · 约好的事，记成待办

给青禾寄一张手绘明信片：把青禾加进待办，选好日期，设个提醒。打开这件事，就能翻回她的名片。支持自定义类型、按标题或地点搜索、按时间排序，也可切到手动模式在组内拖动。

<p>
  <a href="./docs/assets/screens/todos.webp"><img src="./docs/assets/screens/todos.webp" width="200" alt="待办列表"></a>
  <a href="./docs/assets/screens/todo-editor.webp"><img src="./docs/assets/screens/todo-editor.webp" width="200" alt="编辑待办"></a>
  <a href="./docs/assets/screens/contact-picker.webp"><img src="./docs/assets/screens/contact-picker.webp" width="200" alt="选择关联联系人"></a>
</p>

### 我的 · 把同场认识的人，放进一个夹子

在「我的」打开名片夹管理，选封面、添成员，导出 JSON 在新设备导入。标签、账号同步和外观设置也都从这里进。

<p>
  <a href="./docs/assets/screens/me.webp"><img src="./docs/assets/screens/me.webp" width="200" alt="我的"></a>
  <a href="./docs/assets/screens/tag-manager.webp"><img src="./docs/assets/screens/tag-manager.webp" width="200" alt="标签管理"></a>
  <a href="./docs/assets/screens/collections.webp"><img src="./docs/assets/screens/collections.webp" width="200" alt="名片夹管理"></a>
</p>

**支持的平台**：手动添加提供微信、QQ、B站、小红书、抖音、微博、GitHub、Telegram、Facebook、X 和网站，也可以自定义平台；链接识别还支持 QQ 群和 Telegram 群。部分平台可联网补全昵称、头像等资料。

## 资料存在手机里

无需注册，打开就能用：名片、联系人、名片夹、待办和标签都保存在本地。换设备时，可在「用户与同步」连接兼容的 Badger Go 服务，在同一账号下同步联系人、我的名片、名片夹、标签、待办及相关图片（待办同步需要支持 schema 3 的服务端）；两端对同一字段的修改发生冲突时，可以查看差异并选择保留的内容。详见[账号与同步说明](./docs/account-sync.md)。

分享前请看清内容：每张二维码只展示当前平台；分享联系人文本或导出名片夹 JSON 时，还可能包含姓名、备注等资料。

## 下载

支持 Android 8.0（API 26）及以上版本。按设备架构选择 APK：常见 64 位手机选 `arm64-v8a`，32 位 ARM 设备选 `armeabi-v7a`，x86_64 模拟器选 `x86_64`。下载地址见 [GitHub Releases](https://github.com/mcxiafeng/Badger-Android/releases)，国内网络也可以在[官网](https://badger.mcxiafeng.top)选择版本下载（提供镜像加速）；各 Release 附带 `SHA256SUMS`，可用来校验下载文件。

| 渠道    | 节奏                                              | 适合                                   |
| ------- | ------------------------------------------------- | -------------------------------------- |
| Foxfire | 每日滚动更新，版本名形如 `1.0.0-foxfire.20261203` | 第一时间尝鲜最新功能，偶尔会有不稳定   |
| Trail   | 每周六发布一期                                    | 比每日预览稳妥，适合日常试用新功能     |
| Hearth  | 手动发布                                          | 经过完整验收的正式版，适合长期日常使用 |

三个渠道的包名相互独立（`.foxfire`、`.trail`、原正式包名），可以同时安装；覆盖升级需要相同包名、相同签名和更高的版本号。相机用于扫码和拍摄名片，NFC 功能需要设备支持，在线补全、联网 AI 和账号同步需要网络。

## 本地构建

客户端使用 Kotlin、Jetpack Compose、Miuix、Hilt 和 Room。构建需要 JDK **21**、Android SDK Platform **37** 和 Build Tools **36.0.0**，仓库自带 Gradle Wrapper，从仓库根目录执行（Windows 命令提示符使用 `gradlew.bat`）：

```bash
./gradlew :app:assembleDen
```

设置本机 SDK 位置（`ANDROID_HOME` 或 `local.properties` 的 `sdk.dir`），确保所需组件已安装。

| 渠道 / buildType  | Gradle 任务            | APK 目录                         |
| ----------------- | ---------------------- | -------------------------------- |
| Den / den         | `:app:assembleDen`     | `app/build/outputs/apk/den/`     |
| Foxfire / foxfire | `:app:assembleFoxfire` | `app/build/outputs/apk/foxfire/` |
| Trail / trail     | `:app:assembleTrail`   | `app/build/outputs/apk/trail/`   |
| Hearth / hearth   | `:app:assembleHearth`  | `app/build/outputs/apk/hearth/`  |

四个 buildType 均为真实渠道，内置 `debug` / `release` 变体已禁用，没有旧任务别名。每个变体按 `arm64-v8a`、`armeabi-v7a`、`x86_64` 三个 ABI 生成独立 APK。

Den 本地首次签名会自动生成仓库外的 `~/.android/badger-den.keystore` 并在后续复用。Foxfire / Trail / Hearth 的本地签名需要 `KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 环境变量；`BADGER_RELEASE_DATE=YYYY-MM-DD` 可固定分发版本的选期日期；未设置时本地 Gradle 使用 UTC+8 当前日，不会自动执行 Actions 的日/周选源。本地构建不创建 Release，未配置分发签名时可能生成未签名 APK。

### 模拟器验收

先启动 Android 模拟器，安装要验收的 Den APK，并将 `agent-device` 加入 PATH。在 ZCode 的项目工作流中运行 `badger-emulator-acceptance`，或从仓库根运行：

```bash
python -I -B tools/emulator_acceptance.py
```

同时运行多台模拟器时，用 `--serial emulator-5554` 指定目标。固定场景覆盖「我的 → 设置 → UI 设置 → 系统返回」，运行无需子 Agent。每次在 `.zcode/emulator-acceptance/` 保存一份验收报告、截图和语义断言证据；手动运行时可用 `--output <目录>` 改到别处，工作流则要求输出留在默认目录。

## 发布渠道（维护者）

主分支是唯一发布来源。Foxfire 每晚 UTC+8 23:10/23:35/23:55 三次触发（防 GitHub 丢调度，首个执行的 run 发布），选取前一完整自然日最后一个 master first-parent 提交，无提交则跳过；Trail 每周六 UTC+8 09:30 从滚动 Foxfire 清单按窗口内最新成功日更的同一 SHA 重建；Hearth 手动授权，准备时冻结来源 SHA，输入版本必须与 master 的 `VERSION_NAME` 一致。Tag 推送不触发发布。

渠道选源规则、分发 versionCode 契约、Re-run 与补发、产物校验和保留策略见[版本与发布规则](./docs/VERSIONING.md)；CI 密钥配置、验收与失败恢复步骤见[发布操作手册](./docs/RELEASING.md)。主 CI 只构建 APK，本地单测与验证要求见 [VERSIONING §8.3](./docs/VERSIONING.md#83-agent-执行与验证记录)。

## 反馈与贡献

报告问题时请附上 App 版本、Android 版本、复现步骤和脱敏日志。新增平台适配时，欢迎附上可公开分享的样本链接。提交代码前请阅读[开发指南](./AGENTS.md)。

- QQ 群 `1106424576`
- [Telegram 群](https://t.me/+TCvPsqPXQltjOWM1)
- [Matrix 房间](https://matrix.to/#/#Open-Badger-APP:matrix.org)

## 许可证

本项目采用 GNU GPL v3，完整条款见 [LICENSE](./LICENSE)。
