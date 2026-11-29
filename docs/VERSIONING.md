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

项目根目录 `version.properties` 为唯一版本信息来源（字段含义如下，实际值以文件为准）：

```properties
# VERSION_NAME：产品基础版本，如 0.1.0
# VERSION_CODE：Android 安装升级序号，全局单调递增
# ALPHA_SEQUENCE / BETA_SEQUENCE：各渠道分发序号
VERSION_NAME=<基础版本>
VERSION_CODE=<全局递增整数>
ALPHA_SEQUENCE=<Alpha 已分发轮数>
BETA_SEQUENCE=<Beta 已分发轮数>
```

Gradle 从该文件读取，不得在多个文件重复硬编码。Agent 判断版本状态时必须实际读取该文件，不得凭记忆引用历史值。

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

## 10. 数据库版本合并与迁移收敛规则

数据库版本（Room `@Database` 的 `version`，定义于 `data/AppDatabase.kt`，以文件为准）与产品版本完全独立，本节约束其演进与收敛。

### 10.1 基本原则

Badger 处于测试阶段，允许对**尚未分发给外部**的数据库结构进行重构、合并和迁移收敛，避免为纯内部开发版本长期保留不必要的 Migration。真正目标：**只兼容真实存在的历史用户数据，不为从未分发过的实验性数据库结构背负永久债务。** 不得为减少 Migration 数量而刻意合并。

### 10.2 允许合并（Agent 可自动评估并提出）

- 仅在开发者本地使用的数据库版本。
- 从未分发给朋友或外部测试者的中间版本。
- 已被后续数据模型完全取代的临时表、字段、索引。
- 尚未产生必须保留的真实用户数据的实验性结构。

满足条件时可将中间版本收敛为一个最终 Migration。例：v7 → v8 → v9 → v10（v8/v9 仅本地测试）收敛为 v7 → v8（最终结构）。

### 10.3 禁止合并（必须保留迁移）

- 已分发给封闭测试用户的 Alpha 对应的数据库版本。
- 已分发给公开测试用户的 Beta 对应的数据库版本。
- 已被真实用户使用并产生需保留数据的版本。
- **无法确认是否分发、无法确认数据状态的版本——默认保留迁移路径。**

特别注意：**即使没有创建 GitHub Release，只要 APK 已发给朋友，对应数据库版本即视为已对外发布。** 不得仅凭产品版本未正式发布就判断数据库版本可删。

### 10.4 合并前必须执行的检查

1. 检查 Room Schema 历史文件（`app/schemas/`）。
2. 检查全部 Migration（`AppDatabase.kt` + `AccountDatabaseProvider.kt` 注册链）。
3. 检查 Git 历史和 CHANGELOG 分发记录。
4. 确认相关 APK 是否已分发（问用户或查分发记录，查不到即视为已分发）。
5. 确认是否存在真实用户数据。
6. 检查被合并版本涉及的表、字段、索引、外键、触发器（含 FTS）。
7. 检查 JSON 导出、图片文件等外部数据对旧结构的依赖。

### 10.5 合并实施要求

- 不删除含真实数据的历史迁移；所有受支持旧版本必须有到最新结构的升级路径。
- 字段重命名、表重建、数据转换必须保留原始数据。
- 验证外键、索引、FTS 和 `sqlite_sequence`（参照 MIGRATION_4_5 的重建+恢复模式）。
- **不得用 `fallbackToDestructiveMigration` 代替真实迁移；不得清空数据库。**
- 合并后更新 `app/schemas/` 导出文件（ksp room.schemaLocation 已配置）。

### 10.6 合并后测试要求

- 所有仍受支持的历史版本升级（用 `app/schemas/` 历史文件 + `room-testing` MigrationTestHelper）。
- 记录数量和关键字段完整性；多账号数据库隔离。
- FTS 搜索与触发器；外键约束。
- `PRAGMA integrity_check` 与 `PRAGMA foreign_key_check`。

### 10.7 权限边界

Agent 可自动分析、提出收敛方案并生成修改建议。凡涉及**删除已分发版本的迁移路径、重置数据库版本、清理可能含真实数据的结构**，必须先向用户说明影响并获明确批准后才能动手。默认优先保护用户数据，而不是减少 Migration 文件数量。
