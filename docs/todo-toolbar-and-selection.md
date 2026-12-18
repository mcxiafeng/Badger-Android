# 待办工具栏、三级排序与多选

> **2026-11-28 合并说明**：you-r-nasty 分支合并进 master 时，master 已将液态玻璃按钮/菜单体系拆分至 `liquid-glass-interface` 分支。按合并决策，本功能保留，但组件全部换为 master 等价物：`DeleteIconButton` 重写为 master 实心圆钮（48dp、灰→红 239ms、0.97/150ms 按压缩放，无玻璃填充/光晕）；`SaveIconButton`/glass `IconButton`/`TextButton`/`OverlayListPopup`/`ListPopupColumn` 换为 Miuix 原生同名组件；`Scaffold` 不再有 `progressiveTopBlur`；行按压 `itemPressFeedback`、`springOverscroll` 移除。联系人多选（PersonPage/CollectionDetailPage）保留 master 沉浸模式+底部功能栏方案，本文中涉及联系人 Tab 三按钮顶栏、多选悬浮删除钮、收藏夹批量移除的段落为历史记录、不反映 master 现状。测试侧：菜单弹层改挂 Scaffold（miuix 弹层经 MiuixPopupHost 渲染，非 compose Popup 窗口，用窗口 testTag 定位），`AnimatedListPopupTransitionTest` 已随玻璃弹层移除。

2026-11-27。待办顶栏使用同一胶囊中的搜索、新建、横向三个点，沿用 `GlassActionGroup` 的材质、主题色、48dp 触控目标、24dp 图标与整组按压反馈。

## 菜单与排序

一级菜单为“待办类型管理”“排序方式”“多选”。“排序方式”右侧使用锁定版 Miuix `DropdownImpl` 的 `hasSubmenu` 向右箭头。类型管理沿用原路由。排序方式从一级菜单对应行上沿叠放展开；二级标题只保留文字和右侧收起箭头，不再显示前置排序图标。

| 二级分类 | 三级方向 |
| --- | --- |
| 按创建日期 | 新到旧、旧到新 |
| 按修改日期 | 晚到早、早到晚 |
| 按待办日期 | 晚到早、早到晚 |
| 手动拖动 | 直接进入原手动排序草稿 |

前三个分类右侧同样有向右箭头。每级弹层保留原生 Popup 语义，沿用 Miuix 的测量与列表滚动，位置约束在安全区域；收起只关闭当前子级，选择最终方向后关闭全部菜单。

每层只对自身表面绘制直接子级所需的 **25% 黑色遮罩**。二级展开时，一级淡入至 25%；三级展开时，只给二级淡入至 25%，一级保持原有的 25%，不重复加深。所有遮罩使用独立的 **239ms** 单调非线性过渡，并在绘制阶段读取动画值。子菜单开始收起时，其直接父菜单的遮罩同步开始淡出，不等待 `onDismissFinished`。二级与三级分别管理自己的展开状态，关闭父级时后代并行退出。

排序以七个实际模式保存：原 `CREATED`、`UPDATED`、`SCHEDULED`、`MANUAL` 含义不变，新增创建升序、修改升序、待办日期降序。继续使用原 JSON 的 `mode` 和 `manualOrder`，不增加 Room 版本。旧字符串与 JSON 配置可继续读取；修改日期缺失时回退创建日期；未完成与已完成各组独立排序；无待办日期条目在两个方向均置底，同日继续比较钟点，手动顺序不因方向切换而丢失。

## 多选与删除

多选模式下，整行点击只切换选择，不进入编辑页或修改完成状态。顶部显示数量，通过取消或系统返回退出。选择至少一项后，底部出现“删除（数量）”，按钮沿用现有样式，使用 `LocalFloatingBarBottomPadding` 避让底栏，列表同步预留底部空间。

删除先确认不可恢复且关联名片不受影响。数据经 ViewModel 调用 Repository，在共享 Mutex 内重新读取并单次原子写入，同时同步提醒；提交期间阻止重复操作，失败保留选择以便重试。

排序分类文案统一为“按创建时间 / 按修改时间 / 按待办时间”。多选删除按钮为圆形垃圾桶图标，入场出场用 239ms 淡入淡出加缩放；右上角取消按钮为圆形 X 图标。编辑器的日期与钟点选择均为 `NumberPicker` 滚轮弹窗（日期三列年/月/日，钟点两列时/分，均带预览与取消/确定），样式对齐联系人详情生日选择；系统 `DatePickerDialog`、`TimePickerDialog` 不再使用。

多选模式下，取消按钮位于顶栏左侧（`navigationIcon` 槽），删除按钮位于顶栏右侧（`actions` 槽），与新建待办页保存按钮使用相同的几何与按压反馈参数：**始终可见**，未选中待办时为中性灰，选中后为错误红（`DeleteIconButton`，`ready` 即代表有选中项），灰红填充与图标色均以 **239ms** 平滑过渡；点击有选中项时弹出确认。进入/退出多选时整个顶栏行以 **239ms** 淡入淡出切换（`AnimatedContent`）。顶栏为二级页面同款居中标题栏（`TopAppBar`，title3 字号），显示“已选择 n 项”。

## 待办类型管理页（2026-11-27 续）

右上角改为与待办页同款的 `GlassActionGroup` 胶囊，共两项：左为原“新建类型”（行为不变），右为新“选择类型”。当没有自定义类型时选择按钮禁用，避免进入空选择态。进入选择后整行顶栏以 239ms 淡入淡出切换（与待办页 `AnimatedContent` 一致）：左上角圆形 X 取消，右上角 `DeleteIconButton`（48dp，灰→红 239ms，`ready` 即已选中），标题“已选择 n 项”。列表中的自定义类型改为 `CheckboxPreference` 勾选，预设颜色行保持只读；系统返回键与取消按钮都先退出选择而非离开页面。删除前弹确认（“删除 n 项类型？”，说明受影响待办变为无类型），确认后在仓库共享 Mutex 内一次性校验全部快照并单次写入（`deleteTypes`），失败保留选择并显示冲突文案，成功后自动退出选择。**原有每行右侧删除按钮已移除**，行点击仍打开原编辑弹窗。验证含 `TodoTypeManagerPageTest` 与 `LocalTodoRepositoryTest` 的批量删除用例。

## 关联联系人改为整页选择（2026-11-27 续）

编辑/新建待办页的「添加联系人」不再展开内联搜索，改为 push 一个独立选择页 `TodoContactPickerPage`（路由 `Route.TodoContactPicker(token, selected)`）。页面沿用联系人 Tab 的列表能力：`PersonViewModel` 的分页 session（`personPagingSource`，FTS/标签分组搜索）、分页骨架、字母索引栏、`PersonContactItem` 行（选中圆圈 + 标签点），只是顶部换成待办编辑器同款按钮——左上角圆形取消（`TodoCancelButton`）、右上角确定按钮（勾选图标、`contentDescription = "确定"`），标题「选择联系人」，下方一个搜索框。

选择状态保存在页面本地 `rememberSaveable` 列表里，不写进 `PersonViewModel.selection`：切换搜索词会重建分页 session，若复用 VM 选择态会被清空。整行点击只切换勾选，长按分享菜单在该模式下不出现（`PersonSelectionState(enabled = true)`）。

结果回传没有用 VM 共享状态，而是 `TodoContactPickResults`（进程内、按 token 的 `ConcurrentHashMap`）：确定 → `publish(token, picks)` → `pop()`；编辑器 `LifecycleEventEffect(ON_RESUME)` 调 `consume(token)` 写回草稿（单次消费，二次返回不会重复应用）。编辑器 `DisposableEffect` 在离开时 `discard(token)`，避免未确认的结果串到下一个编辑器。`PersonViewModel.enterSelection(initial)` 现支持预选集合。

同时移除了编辑器内联搜索的 `TodoContactPicker` 旧实现、`TodoViewModel.searchContacts/retryContactSearch/contactChoices` 与 `TodoContactChoices`（联系人选择改由 `PersonViewModel` 提供）。

验证含 `TodoContactPickerPageTest` 与 `TodoEditorPickerFlowTest`（预选保留、写回单次消费、离开编辑器丢弃未确认结果）。

## 待办页副标题下缘对齐（2026-11-27 续）

`PageActionBar` 新增可选参数 `subtitleBottomAligned`：为 true 时标题行由居中改为底部对齐，副标题（“7条未完成”）的下缘与 title1 标题的下缘齐平；默认 false，保持联系人页等既有页面原有的居中配对不变。共享组件只加开关，不改变未传参页面的行为。副标题经两轮微调后最终上提 `SubtitleBottomLift = 4.dp`（2026-11-28，负向 `offset`，不改布局高度），`ScrollingPageChromeTest` 断言对齐模式底边差在 3–5dp 之间，仍校验默认模式中线对齐；Robolectric 会把两种字号压成同一高度，像素级差异以设备实测为准。

## 待办标题截断规则按关联联系人分档（2026-11-27 续）

`todoUiState` 生成行标题时按是否有可解析的关联联系人选预算：没有关联联系人（行尾无头像/“…N 位”占位，文字可用整行宽度）→ `TODO_CARD_TITLE_LENGTH_BARE = 25`；有关联联系人 → 沿用原 `TODO_CARD_TITLE_LENGTH = 15`。截断仍走 `BreakIterator` 按字素切分，边界内不截断、不加省略号。判定依据是 `contactIds` 能匹配到的联系人（联系人被删后等同于无关联，与头像实际显示一致）。验证含 `TodoViewModelTest` 的 25/15 分档与边界整串不截断用例。

## 联系人页右上胶囊曾改为三项（2026-11-27，历史记录）

> master 现状为两项（搜索、更多），「新建联系人」回到溢出菜单；以下为分支当时的设计，另见文首合并说明。

联系人 Tab 右上角的 `GlassActionGroup` 由两项改为三项：搜索、**加号（新建联系人）**、更多。加号承接原溢出菜单里的“新建联系人”，一步直达 `CreateContact`；`PersonMoreMenu` 相应去掉 `onCreateContact` 参数，菜单现在只剩“多选”和可选的“从 QAuxiliary 导入 QQ 好友”。三项共享同一胶囊材质、48dp 触控目标与整组按压反馈，`contentDescription` 分别为“搜索联系人”“新建联系人”“更多”。搜索页复用的 `PersonMoreMenu(onSelect = onSelect)` 因 `onImport` 默认 `null` 不受影响。验证含 `PersonSearchInputTest` 的同屏三动作用例。

## 选择联系人页搜索框随列表滚动（2026-11-27 续）

`TodoContactPickerPage` 的搜索框从列表外的固定行移入 `LazyColumn`，成为列表第 0 项（`key = "picker_search"`，`SEARCH_HEADER_ITEMS = 1`），与联系人行同一内容层级、一起滚动。字母索引的 `fixedItemCount` 同步由 0 改为 1，跳转偏移保持正确。

空态保持原规则（居中、不可滚动）：列表无行时该项用 `fillParentMaxHeight()` 占满视口，搜索框在上、加载骨架 / 错误重试 / “还没联系人”或“未找到联系人”在剩余空间居中；此时底部 `contentPadding` 置 0，保证内容高度不超出视口、不能滚动。该项 `key` 在空/非空两态始终一致，输入导致结果从有到无时搜索框不会重建，焦点和键盘不丢。验证含 `TodoContactPickerPageTest` 与 `TodoEditorPickerFlowTest`，空态用例断言搜索框在有/无联系人时都保持显示。
