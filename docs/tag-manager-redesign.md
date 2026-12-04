# 标签管理页改版与验证记录

实现与验证日期：2026-12-04。标签管理改版及后续反馈已落实；各轮外部资料、实现与定向验证结果见文末。2026-12-05 用户明确授权 commit、push、合并主分支并删除功能分支，提交与合并结果以 Git 历史为准。此次按阶段性交付收尾，不代表正式发布或补做了视觉验收；视觉目视、TalkBack 和完整设备写入旅程仍未验收。

## 目标与范围

从“我的 → 标签管理”浏览和搜索标签，完成新建、编辑、来源筛选、排序、多选、改色、合并和删除。账号异常页到标签管理的既有路由保持不变。本次不迁移入口，不修改数据库版本、同步协议、图标依赖或基础组件库。

页面拆分为 `TagManagerSettingsPage`（宿主与事件）、`TagManagerComponents`（列表与工具栏）、`TagManagerDialogs`（短编辑与确认）。保留项目 Miuix 宿主、文本编辑弹窗与按钮封装。重写 Pager 筛选同步，移除重复筛选来源、行内常驻开关/调色/删除、嵌套删除弹窗及首次空态的方位说明。

## 页面与操作覆盖

| 区域／操作 | 最终行为 | 验证证据 |
| --- | --- | --- |
| 入口、返回 | 真实“我的”入口；多选先退出模式，普通返回直接回来源 | 路由静态核对；Android 16 模拟器控件树验证入口 |
| 加载／失败 | 骨架、失败重试；重试取消旧订阅并重新读取 | VM 加载失败及恢复测试 |
| 空列表 | 居中提示与唯一“新建标签”，不滚动 | Compose 无滚动节点断言；模拟器空态 |
| 搜索／来源 | 同一 `visibleTags` 同时驱动显示、计数和全选；搜索键仅收键盘 | Compose 搜索提交、来源往返测试；VM 搜索全选及清选测试 |
| 排序／多选入口 | 顶栏更多菜单提供两种排序和多选；保留长按多选 | 静态接线；VM 排序、多选测试 |
| 标签行 | 名称、来源、色点状态；点行编辑，更多菜单管理 | Compose 长名称／200% 字号边界检查；多选单复选节点断言 |
| 新建／编辑 | 名称、颜色、色点统一保存；空名禁用；失败保留输入及就地错误 | Compose 输入、具名颜色和开关联动；VM 保存失败／重试／防重复；Room 字段与回滚测试；模拟器弹窗控件树 |
| 自定义颜色 | 保留色板，另提供 8 位 ARGB 输入；无效值禁用保存 | 第二轮 Compose 严格校验、错误语义与恢复测试；真实辅助技术未实测 |
| 单项／批量删除 | 确认列出对象与影响；只删标签与关联；真实成功／失败计数 | Compose 取消／确认及大字体可达性；VM 部分失败／人数去重；Room 删除回滚 |
| 批量改色 | 确认应用所选颜色，保留失败项供重试 | VM 全成功／部分失败；列级更新的 Room 测试 |
| 合并 | 可搜索、可滚动选择目标，再单独确认；事务迁移关联并删除源标签 | Compose 滚动到第 40 项、空候选／大字号；Room 元数据保留、目标重叠、目标缺失、失败回滚 |
| 联系人关联 | 更新不丢已有联系人、标签、平台、名片夹关系；搜索索引继续更新 | 2 项已有直接使用方回归 |

## 独立审查与修复循环

先并行组织用户旅程、组件／无障碍、数据／测试三个只读审查角色。数据实现使用独立 worktree，主工作区单独实施 UI，之后复制一致的变更集成，未自动提交。

初审确认并处理：搜索后全选选中隐藏标签、批量删除失败仍宣称成功、无效重试、立即关闭失败编辑器、合并过程部分写入及关联元数据覆盖、旧实体整行更新覆盖其他字段。

第一轮 UI 复审确认并修复：合并／删除弹窗在矮窗口下未预留底部操作区，长对象名占用固定标题，自定义搜索折叠可能清空查询，橙色选中勾号对比度不足。再审补齐合并空结果分支的高度分配。

第一轮 8 项 Compose 测试中 1 项失败：Miuix `Checkbox(onClick = null)` 仍暴露独立语义，与父行形成两个复选节点。保留原断言，修复为父行负责操作／状态、子复选框清除语义；同样处理色点开关。最终复审未发现新的已证实阻断问题。

外部参考：[W3C Checkbox Pattern](https://www.w3.org/WAI/ARIA/apg/patterns/checkbox/)。用于核对名称、角色、选中状态和整组选择语义；实现仍采用 Compose semantics，不能据此宣称 Android 辅助技术合规。

## 实际执行

JDK 21；Miuix API 以项目 `libdocs/框架/miuix-0.9.5-rc01` 核对。数据库测试使用真实内存 Room，UI 使用 Robolectric SDK 28 与 Compose 测试，无设备截图。

```bash
./gradlew :app:testDenUnitTest \
  --tests '*TagManagerScreenTest' \
  --tests '*TagManagerSettingsViewModelTest' \
  --tests '*TagRepositoryImplTest' \
  --tests 'top.mcxiafeng.badger.data.PersonContactPagingTest.sourceInvalidatesForPlatformAndTagWritesAndTriggersDeleteStaleTerms' \
  --tests 'top.mcxiafeng.badger.pages.person.contact.CreateContactPersistenceTest.editModeSaveLeavesPlatformsFieldsTagsAndCollectionsUntouched' \
  :app:assembleDen --console=plain
```

结果：**BUILD SUCCESSFUL，46 项测试，0 失败、0 错误**：界面 10、ViewModel 26、Room 仓库 8、联系人直接回归 2。生产编译亦通过。最终测试报告位于 `app/build/reports/tests/testDenUnitTest/index.html`。

`python ../scripts/ui_static_audit.py` 对三个页面文件扫描为 0 预警；`git diff --check` 通过。静态扫描不代表视觉验收。

最终 Den x86_64 APK 已安装到现有 Android 16（API 36）模拟器，实际点击“我的 → 标签管理 → 新建标签”，控件树确认页面和编辑字段。模拟器随后出现本轮未创建的标签，本轮没有创建成功的测试标签，也未删除任何标签。为避免干扰共享环境，停止设备写入；没有把该环境中的记录当作本轮保存成功证据。实体手机未操作。

## 限制与范围外事项

- 未截图、未人工目视；深浅色观感、真实软键盘多窗口适配、TalkBack 与完整设备增删改闭环仍未验收。Compose 几何／语义检查不替代这些验收。
- 原有导入／AI 链路的 `upsertTag` 并发复用问题不在此页新编辑保存路径中，本次未扩展重构。
- 联系人详情的旧快捷管理弹窗仍使用原有组件；本次重做范围为独立标签管理页。
- 只交付待验收开发候选，不据构建／测试通过自动合并 master 或发布。

集成后逐字节核对了隔离工作区的 8 个文件与主工作区一致，再清理本轮自建的数据 worktree、临时分支和控件树检查脚本／XML／日志。保留 `feat/tag-manager-redesign` 分支上的全部未提交成果、Den APK 和 Gradle 测试报告。

## 第二轮：补充调研与落地决定

本轮针对首轮外部搜索过窄的反馈，执行了两批共 8 个 Anysearch 查询，并打开关键来源原文。沿用已读取的项目规范与锁版源码，不把第一轮实现当作设计正确性的证据。3 个独立只读 Agent 分别复核用户旅程、输入恢复／无障碍、批量选择／测试质量；代码由主 Agent 串行修改。

### 来源、适用边界与实际决定

| 实际打开的来源 | 查到的依据 | 对本页的决定与边界 |
| --- | --- | --- |
| [Google Contacts：Android 标签分组](https://support.google.com/contacts/answer/30970?hl=en&co=GENIE.Platform%3DAndroid) | 以名称创建标签；标签组织联系人；批量选择有独立操作步骤 | 保留简短新建与单项管理，不为了“重做”新增标签层级或成员管理页。该资料是产品流程先例，不证明 Badger 有 Google 同步、回收站或共享组能力。 |
| [Carbon Data table](https://carbondesignsystem.com/components/data-table/usage/) | 搜索可常开；行操作归所属对象；多选出现批量动作，禁用单项操作；触摸设备保留更多入口 | 保留搜索＋列表＋单项更多的结构；批量态继续隐藏单项菜单。桌面表格列、尺寸、hover、分页和顶部批量栏位置不照搬到手机。 |
| [Carbon Modal](https://carbondesignsystem.com/components/modal/usage/) | 弹窗服务简短编辑；明确动作与影响；先校验再关闭；长内容滚动、头尾固定 | 继续使用项目短编辑弹窗和固定确认按钮；保留失败输入；合并确认可“重新选择”返回原查询，不迫使用户从头开始。Carbon 的三按钮／全宽样式不覆盖 Badger 两按钮约束。 |
| [NN/g：Error-Message Guidelines](https://www.nngroup.com/articles/error-message-guidelines/) | 错误应靠近来源、明确可恢复；保留用户原输入，降低纠错成本；不能只用颜色提示 | 空结果“清除筛选”只放宽来源、保留关键词；没有来源限制时明确叫“清除搜索”。ARGB 无效原文不截断或转换成另一个成功值，提供字段错误语义和可播报提示。 |
| [Android：Save UI state in Compose](https://developer.android.com/develop/ui/compose/state-saving) | 配置变化会重建 Activity；至少保留用户输入和导航状态；Bundle 仅存恢复所需小量状态；使用 StateRestorationTester 验证 | 保存编辑器／批量调色的挂载状态，编辑目标与最小字段、批量目标 ID；颜色草稿原文和展开状态可恢复，有效性从原文推导。使用真实整页而非永远挂载的子弹窗测试恢复。 |

搜索并不总能直接提供可用结果：Material 3 Search 限站查询无结果，直接提取页面也失败，因此未作为依据；Carbon 搜索部分结果偏向 Checkbox，随后直接打开目标 data-table/modal 官方原文核实。首批返回被工具截断，不将未读内容当作已核实证据。

### 据证据修正的具体行为

- 搜索和来源筛选分别清除。普通返回离开页面；只有多选先退出模式，查询不再改变返回箭头的含义。
- 每次数据 Flow 更新后，选择集合收敛到最新可见 ID；后台改名／来源变化不会留下隐藏选中项。全选依据 ID 集合关系，不只比较数量。
- 合并选择与确认属于同一个页内弹窗任务。确认可退回“重新选择”，查询保留；选择器“取消”才退出整个合并任务。
- 单项编辑和批量调色的父级入口可以恢复；不只恢复内部输入框。原始 ARGB 输入、已选颜色和展开状态统一存储；旋转后无效输入仍禁止保存／应用。
- 颜色值严格接受 8 位十六进制，可带一个前导 `#`；拒绝正负号及超长字符串，不截断。收起自定义不会把错误悄悄清除。错误有文字、输入框 error semantics 与 Polite live region。
- 整页旅程发现旧错误 Snackbar 会滞留并挡住窄窗口行尾菜单。反馈改为 `collectLatest` 替换旧消息，Host 移入会占布局高度的底部区域，列表能将目标滚入可操作视口；没有靠等待提示消失或直接调用 VM 跳过真实点击。
- 未新增使用人数：它可能有整理价值，但当前不是已证实的功能故障，且需要扩大统计与展示契约；本轮不据 Google 产品先例凭空增加能力。

### 第二轮验证与边界

新增整页 `TagManagerJourneyTest` 使用真实 `TagManagerSettingsPage`、ViewModel 和内存 Room，点击入口触发保存、重复名失败、改名重试、取消删除和确认删除，并检查数据库实际值与保护对象；另覆盖搜索范围恢复、普通返回、单项／批量颜色草稿恢复、严格 ARGB 校验与错误语义。VM 补充后台改名、来源变化的选择收敛；组件测试补充合并确认返回原查询。

这条旅程从标签管理页面内部入口开始，不等于重新执行“我的 → 标签管理”整条应用路由，也不等于实体设备测试。本轮不再操作上一轮发现被共享使用的模拟器。

第二轮共验证 **44 项相关用例**：28 项 ViewModel 全部通过；最终重跑的 11 项组件测试与 5 项真实页面／VM／Room 旅程全部通过（0 失败、0 错误、0 跳过），`:app:assembleDen` 成功。最终 UI 修复未改动 ViewModel，复用本轮已通过的 28 项结果。此次未修改仓库／DAO，相关 8 项 Room 仓库测试及 2 项联系人回归沿用首轮通过结果，不混称为本轮重新执行。

实际命令：先运行 `:app:testDenUnitTest --tests '*TagManagerScreenTest' --tests '*TagManagerJourneyTest' --tests '*TagManagerSettingsViewModelTest'`；修正测试辅助 API 调用、Robolectric 主线程事件驱动和错误节点定位后，仅复跑失败旅程；真实点击发现并修正提示栏遮挡后，最终运行 `:app:testDenUnitTest --tests '*TagManagerScreenTest' --tests '*TagManagerJourneyTest' :app:assembleDen --console=plain`，结果 BUILD SUCCESSFUL。测试保留真实点击与数据库断言，没有跳过或降低断言。静态 UI 扫描 0 预警，`git diff --check` 通过。

3 个只读审查角色再次复核后无新的已证实阻断项，批量恢复与提示栏改动各自追加了有限复查。本轮未新增 worktree，不自动安装覆盖共享模拟器；临时诊断输出已删除，测试和构建产物保留。

阶段记录：项目规范／组件版本核对 REUSED；外部调研、3 角色复核、实施、局部清理与定向验证 COMPLETED；人工视觉／TalkBack／独占设备完整旅程 BLOCKED；提交合并与发布 NOT_REQUIRED（未授权）。

## 第三轮：恢复分类横滑与 ListPopup 更多菜单

按用户明确反馈，全部／手动／AI 恢复左右横滑，同时保留分类点选。核对 [Android Pager 官方文档](https://developer.android.com/develop/ui/compose/layouts/pager) 中 `currentPage` 与 `settledPage` 的区别，并读取项目锁版 Miuix `OverlayListPopup`／`ListPopupLayout` 源码。

- 三个 Pager 页各自按来源投影相同的搜索和排序规则，避免三页复用当前筛选列表。
- VM 到 Pager 的程序滚动与停稳监听在同一 Effect 中串行衔接；只在停稳后回写来源，不在经过中间页时反复清选。
- 多选及写入期间禁用手势横滑，避免无意切换操作范围；分类仍可显式点选。动画中的标签行暂停操作。PagerState 由页面宿主持有，翻页中或筛选尚未对齐时同步禁用新增、更多、全选与批量按钮，避免画面和操作范围暂时不一致。
- 顶栏与标签行更多均使用 `OverlayListPopup`。行尾按钮和 Popup 位于同一个紧包裹 Box，弹出位置跟随该按钮；选项使用 `ListPopupColumn + DropdownImpl`，先关闭菜单再打开编辑／合并／删除确认。原 `TagManagerActionsDialog` 和对应弹窗路由已删除。
- 新增整页测试验证左右往返、点击直达 AI、搜索词保留、停稳后的全选范围，以及更多菜单的返回关闭和编辑选项接线；既有真实保存／删除旅程继续覆盖菜单危险操作。

第三轮验证结果：运行 `:app:testDenUnitTest --tests '*TagManagerScreenTest' --tests '*TagManagerJourneyTest' :app:assembleDen --console=plain`，**19 项通过（11 项组件＋8 项整页旅程），0 失败、0 错误；Den 构建成功**。其中新增暂停动画的测试，验证目标分类尚未显示时全选禁用、停稳后全选只包含目标页数据。独立复审无新的已证实问题，UI 静态扫描 0 预警，`git diff --check` 通过。此次未改 ViewModel、仓库或数据库，沿用已通过的数据层验证；不操作共享模拟器、不截图。
