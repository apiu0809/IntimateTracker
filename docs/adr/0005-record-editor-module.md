# ADR-0005：记录编辑器 module（字段目录 / 草稿 / 可见性 / 幽灵项 / 图标推导）

- 状态：已采纳
- 日期：2026-12-15
- 相关：[ADR-0002](0002-history-truth-label-authority.md)、[ADR-0003](0003-unified-who-selection.md)、[ADR-0004](0004-local-time-module.md)、[ARCHITECTURE](../ARCHITECTURE.md)、[GLOSSARY](../../GLOSSARY.md)

## 背景

记录表单的 14 个字段曾分散在五处代码、六次声明：

- `data/repo/SettingsRepository.kt` 的 `FormField`：14 个 key + 未使用的 `labelRes`；
- `ui/record/AddRecordViewModel.kt` 的 `RecordForm`（表单内存态）与读写映射、至少 2 项规则、自动图标、幽灵项合并；
- `data/repo/RecordRepository.kt` 的 `RecordDraft` 与 `loadDraft`；
- `ui/record/AddRecordScreen.kt` 的卡片顺序、字段规则与简化输入的手写标签清单（`SimplifiedInputSheet`）；
- `ui/record/RecordDetailScreen.kt` 的详情顺序、标签与卡片图标；

由此出现：

- 标签漂移：`FormField.labelRes` 与 `res/values/strings.xml` 的 `record_icon` 都是「记录图标」，简化输入弹层却手写成「记录图示」；
- 字段顺序、标签、图标在表单 / 简化输入 / 详情各自维护，加一个字段要改多处；
- 表单规则（至少保留 2 个字段、自动图标与手动覆盖、幽灵项合并、`RecordForm` ↔ `RecordDraft` 转换）只活在 Compose ViewModel 中，JVM 测试不可达；
- `RecordDraft` 属于编辑器的写入形状，却定义在 `data/repo`。

## 决定

### 1. 新增记录编辑器 module：`domain/RecordEditor.kt`

module 拥有：

- **字段目录** `FormField`：14 个字段，枚举顺序即表单与详情顺序；`key` 与设置键 `form.field.<key>.visible`（前缀 `FormField.SETTING_PREFIX`，`SettingsBackup` 按它把可见性归为用户偏好）。
- **表单草稿** `RecordForm`：新建 / 编辑的内存态；时间由调用方通过时钟 seam 传入；`iconManual` 标记只表示「本次编辑用户手动点过图标」，不落库。
- **写入形状** `RecordDraft`：从 `data/repo` 移入 domain；`RecordRepository.save` / `loadDraft` 使用它。
- **编辑选项与幽灵项**：`PartnerOption` / `DictionaryOption` / `EditorLink`；`mergePartnerOptions` / `mergeDictionaryOptions` 把父行已彻底删除、但本记录仍关联的项按关联 `label` 补成幽灵选项；`visiblePartnerOptions` / `visibleDictionaryOptions` 决定新建只列在用、编辑保留已选中的已删 / 已归档 / 幽灵项。
- **图标推导**：`previewIcon`（记录图标优先，一个人兜底 🖐️）、`deriveAutoIcon`（按选择顺序取第一个有映射的类型图标，否则 5 / 4 星，否则无）、`autoIcon`、`withIcon` / `withSatisfaction` / `withSexType`；手动选过图标后不再被自动覆盖。
- **可见性规则**：`defaultVisibility`、`visibilityFromSettings`（只有显式 `"false"` 才隐藏）、`visibleCount`、`isVisible`、`visibleFields`、`setVisible`（显示永远允许；隐藏后不足 2 个可见则拒绝）。
- **双向转换**：`newForm(now)`、`toForm(draft)`、`toDraft(form, id)`；0 星与空备注归一化为 null，`toForm` 把 null 还原成 0 / ""；已存记录加载后不视为手动选过图标。
- **照片上限**：`MAX_PHOTOS` 与 `photoRoom(existingCount, pendingCount)`（每条记录最多 3 张，超出部分丢弃并提示）。

### 2. 标签与图标的唯一来源：`ui/record/RecordFieldUi.kt`

- `FormField.labelRes`（字符串资源）、`FormField.icon`（Material 图标）、`FormField.title()` 只在这一个文件里按枚举穷举；新增字段时编译器会强制补齐。
- 表单卡片、简化输入弹层、详情页都消费同一映射；表单按 `RecordEditor.visibleFields(visibility)` 的目录顺序渲染字段，详情按 `FormField.entries` 顺序渲染（跳过 `ICON`，它不是详情内容），两者按 `when` 穷举。
- **行为变化**：简化输入弹层里「记录图示」统一为「记录图标」，与表单卡片、图标选择弹窗、`strings.xml` 及 `ARCHITECTURE §4.1` 一致；其余字段标签、字段顺序、简化输入说明文案、14 个开关与 `form.field.<key>.visible` 设置键不变。

### 3. 各调用方退为 adapter

- `AddRecordViewModel`：只持有 Compose 状态、合并仓库 / 设置数据流、转发用户操作（`RecordEditor.withSatisfaction` / `withSexType` / `withIcon` / `setVisible` / `toDraft`）与保存 / 照片副作用；选项类型改为 `PartnerOption` / `DictionaryOption`。
- `AddRecordScreen`：不再手写字段顺序、卡片标签 / 图标或简化输入标签清单；按目录渲染字段，选项过滤走 `RecordEditor.visiblePartnerOptions` / `visibleDictionaryOptions`。
- `RecordDetailScreen`：详情字段顺序、卡片标签与图标来自字段目录（与表单同源）。
- `SettingsRepository`：`observeFormVisibility` / `visibleCount` 委托 `RecordEditor`；`setFieldVisible` 在互斥区内读取当前可见性并套用 `RecordEditor.setVisible`，即使调用方基于过期快照连续隐藏也不会把库写成少于 2 个字段可见，返回是否真正写入。
- `RecordRepository`：`RecordDraft` 改为 domain 类型；`loadDraft.notes` 保留原始可空值（此前用 `orEmpty()` 归一成 `""`），表单仍由 `toForm` 还原为 `""`，保存语义不变（仓库 trim 后空备注落 null）。
- `SettingsBackup`：`form.field.` 前缀改用 `FormField.SETTING_PREFIX`。

### 4. 行为口径

- 字段顺序、14 个字段、简化输入开关数、至少保留 2 个字段、图标规则（类型图标优先于星级、手动图标优先、一个人兜底）、幽灵项与已删 / 已归档选项展示规则、保存 / 加载语义全部保持；照片上限（3 张）改由 `photoRoom` 计算，行为不变。
- `RecordDraft` 与 `FormField` 的包从 `data.repo` 移到 `domain`；`RecordForm` 从 `AddRecordViewModel` 移到 `domain`。
- `RecordDraft.notes` 由 `toDraft` 归一化为 null 或非空字符串；`loadDraft` 不再把 null 备注变成 `""`。
- 无数据库 schema 变化，DB 仍为 v8；无备份格式变化（设置键保持原样）。
- 手动图标标记属于本次编辑会话：保存后重新打开编辑页不再视为手动（与旧实现一致）。

## 后果

- **一个主人**：字段目录、标签 / 图标、草稿状态、可见性、幽灵项、图标推导与表单 ↔ 草稿转换只在记录编辑器 module 定义；页面与 ViewModel 是 adapter。
- **可测试**：新增 JVM `RecordEditorTest`（24 项），覆盖字段目录顺序与设置键、可见性默认 / 至少 2 项 / 存量异常恢复、`RecordForm` ↔ `RecordDraft` 往返与归一化、图标推导与手动覆盖、幽灵项合并与选项可见性、照片上限；仪器 `SettingsRepositoryTest` 补「隐藏到 2 项后被拒」与「并发隐藏不会低于 2 项」。
- **标签不再漂移**：简化输入与表单 / 详情使用同一组字符串资源；新增字段由编译期穷举检查提醒补齐。
- **接口变化**：`FormField`、`RecordDraft` 移至 `domain`；`FormField.labelRes` 移出枚举（标签改为 `RecordFieldUi.kt` 的扩展属性）；`SettingsRepository.setFieldVisible` 返回是否真正写入；`AddRecordViewModel` 暴露 `List<PartnerOption>` / `List<DictionaryOption>`；`RecordDetailScreen` 的卡片 helper 接收 `FormField`。
- **文档**：`ARCHITECTURE.md`、`GLOSSARY.md`、`README.md`、`TASK_STATE.md`、`HISTORY.md` 同步更新。
