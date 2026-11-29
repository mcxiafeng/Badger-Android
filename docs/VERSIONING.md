# Badger 版本号管理规则

## 1. 版本渠道

项目只保留四种渠道：

| 渠道 | 示例版本 | Application ID | 用途 |
|------|---------|----------------|------|
| Debug | `0.1.0-dev.20261129.211530.a1b2c3d` | `top.mcxiafeng.badger.debug` | 开发者日常调试、PR 验证 |
| Alpha | `0.1.0-alpha.1` | `top.mcxiafeng.badger.alpha` | 少量朋友封闭测试 |
| Beta | `0.1.0-beta.1` | `top.mcxiafeng.badger.beta` | 公开群公测 |
| Release | `1.0.0` | `top.mcxiafeng.badger` | 正式发布 |

四包可同时安装，互不覆盖。不额外建立 CI、Preview、RC 等独立发布渠道。

## 2. 版本格式

语义化版本 `MAJOR.MINOR.PATCH`，测试版本加渠道后缀。当前尚未正式发布，基础版本从 `0.1.0` 开始管理；正式版本 `1.0.0` 必须经过用户明确批准。

### Debug 动态标识

格式：`MAJOR.MINOR.PATCH-dev.YYYYMMDD.HHmmss.GIT_SHA[.dirty]`

示例：

```
0.1.0-dev.20261129.211530.a1b2c3d
0.1.0-dev.20261129.214205.a1b2c3d.dirty
0.1.0-dev.20261129.214205.nogit
```

规则（在 `app/build.gradle.kts` 实现）：

1. 构建时本地日期时间，格式 `yyyyMMdd.HHmmss`。
2. 当前 Git HEAD 短提交 SHA，7 位。
3. 工作区存在未提交修改时追加 `.dirty`。
4. 每次构建自动生成，不修改 `version.properties`。
5. 无法获取 Git 信息时使用 `nogit`，不得导致本地构建失败。
6. 构建时间仅用于区分构建，不作为版本递增依据。
7. APK 文件名和 App 内版本信息使用相同标识（文件名不重复拼时间戳，见下方 APK 命名）。

## 3. 版本信息管理

项目根目录 `version.properties` 为唯一版本信息来源：

```properties
VERSION_NAME=0.1.0
VERSION_CODE=3
ALPHA_SEQUENCE=0
BETA_SEQUENCE=0
```

Gradle 从该文件读取，不得在多个文件重复硬编码。`VERSION_CODE` 是 Android 安装升级序号，`VERSION_NAME` 是给人看的版本。

## 4. 版本递增规则

| 情况 | 版本号处理 |
|------|-----------|
| 普通代码提交、UI 调整、Bug 修复、重构、CI 构建 | 不变 |
| Debug 构建 | 不变（动态标识自动区分，固定 DEBUG_VERSION_CODE，不消耗分发 VERSION_CODE） |
| 新一轮 Alpha 分发 | `ALPHA_SEQUENCE` +1，`VERSION_CODE` +1 |
| 新一轮 Beta 分发 | `BETA_SEQUENCE` +1，`VERSION_CODE` +1 |
| 正式发布 | 按语义化版本升级，`VERSION_CODE` +1，须用户明确批准 |

同一轮分发的所有 ABI APK 必须使用相同 `VERSION_NAME` 和 `VERSION_CODE`。

`VERSION_CODE` 永远递增，不得回退或重置。

## 5. 版本升级原则

正式发布前（0.x.y）：

- PATCH：Bug 修复、性能优化。
- MINOR：新增重要功能或较大的业务能力调整；MINOR 增加时 PATCH 归零。

正式发布后（1.0.0 及以后）：

- PATCH：兼容性 Bug 修复。
- MINOR：向后兼容的新功能。
- MAJOR：重大不兼容变化。

产品版本号与 Room 数据库版本号完全独立；不得因版本管理而删除历史数据库迁移。

## 6. 更新日志

每次 Alpha、Beta、Release 分发时更新 `CHANGELOG.md`，按「新增 / 优化 / 修复 / 注意事项」分类，中文撰写。只记录实际完成的功能和修复，不得编造内容；对影响历史数据的变更明确说明。Debug 构建不写更新日志。

## 7. 发布保护

- 不得擅自发布正式版本，`1.0.0` 必须用户明确批准。
- Alpha 和 Beta 不得标记为正式 Release（release.yml 按 Tag 后缀 `-alpha.` / `-beta.` 自动设 prerelease）。
- 正式发布使用 Git Tag（如 `v1.0.0`），测试版本使用预发布标记。
- 若 Git 历史 / 发布记录与 `version.properties` 不一致，先报告冲突，不得擅自选择较小版本号。

## 8. Agent 执行要求

用户提出准备 Alpha、Beta 或 Release 分发包时：

1. 读取 `version.properties`。
2. 检查现有发布记录和 Git Tag（`git tag -l`），防止版本回退。
3. 更新对应渠道序号。
4. `VERSION_CODE` 增加 1。
5. 更新 `CHANGELOG.md`。
6. 检查 Gradle 构建配置和 APK 命名。
7. 构建后报告新旧版本及产物位置。

没有用户明确要求分发时，不得自动递增版本号。不得声称已经构建或发布尚未实际执行的 APK。

### APK 命名

`Badger-<版本名>-<code>-<渠道>-<abi>[-<日期时间>].apk`，由 `app/build.gradle.kts` 的 `androidComponents.onVariants` 实现：

```
Badger-0.1.0-dev.20261129.223611.efa0f63.dirty-3-debug-arm64-v8a.apk
Badger-0.1.0-alpha.1-4-alpha-arm64-v8a-20261129-2237.apk
Badger-0.1.0-beta.1-5-beta-arm64-v8a-20261129-2237.apk
Badger-1.0.0-100-release-arm64-v8a-20261129-2237.apk
```

Debug 动态版本名已内嵌构建时间与 Git SHA，文件名不再重复拼时间戳；Alpha/Beta/Release 版本名不含时间，文件名保留 `-<yyyyMMdd-HHmm>` 时间戳区分每轮构建。

禁止 `app-release.apk`、`latest.apk` 等含糊文件名。上传 artifact 按 ABI 分割（arm64-v8a、armeabi-v7a、x86_64）。

## 9. 构建渠道与工作流一致性

修改版本管理时检查：`app/build.gradle.kts`、`version.properties`、`.github/workflows/ci.yml`、`.github/workflows/qq-push.yml`、`.github/workflows/release.yml`。CI 不擅自增加版本号；公开 Beta 不误触发正式 Release。
