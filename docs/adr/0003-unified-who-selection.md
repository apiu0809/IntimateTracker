# ADR-0003：统一「和谁」选择，删除 `is_solo`，统计改为内存报告

- 状态：已采纳
- 日期：2026-12-15
- 相关：[ADR-0001](0001-fresh-install-baseline.md)、[ADR-0002](0002-history-truth-label-authority.md)、[和谁选择 module](../../GLOSSARY.md)、[ARCHITECTURE](../ARCHITECTURE.md)

## 背景

同一句「和谁」在不同展示面有四套形状：

- 日历：`CalendarFilter` 自己管槽位、5 项上限与匹配；
- 历史：`HistoryFilter` 自己保存伴侣集合与「一个人」布尔；
- 统计：`StatsTarget` 三选一，再降成 `partnerId` + `soloOnly`；
- 统计 SQL：`StatsDao` 的 15 条聚合查询每条都重复 `is_solo` 与伴侣 `EXISTS` 条件。

与此同时，「一个人」在日历 / 历史 / 图标 / 节奏里从伴侣关联推导，在统计里却读取 `record.is_solo`，只靠保存时对齐。结果是同一个「和谁」问题有两种真相来源；统计按伴侣筛选从未被黄金用例覆盖；已删 / 已归档伴侣在统计里又因 SQL 的 `partner` join 被静默排除，与筛选面板的口径分叉。

## 决定

### 1. 把「和谁选择」收敛为一个 module

新增 `domain/WhoSelection.kt`：

```kotlin
data class WhoSelection(
    val partnerSlots: Map<String, Int> = emptyMap(),
    val soloSlot: Int? = null,
)
```

- 选项 = 「一个人」+ 所有可筛选伴侣（`PartnerRepository.observeFilterable()`：含已删 / 已归档，彻底删除自然不在列表里）。
- 无选择 = 全部；多选 = OR；一个人可与伴侣同选；一个人 = 记录没有任何伴侣关联，与类型名无关。
- `WHO_SELECTION_LIMIT = 5`：与 5 色色板等宽，一个人也占一个槽位；槽位按勾选顺序分配，取消只释放自己那格，重新勾选取当前最小空闲槽；选满后未选项置灰。
- 匹配仍走 `domain/WhoFilter.kt` 的 `matchesWho`，由 `WhoSelection.matches(recordPartnerIds)` 统一调用。
- `retainAvailable(availablePartnerIds)` 负责剔除被彻底删除的伴侣；三处 ViewModel 在可筛选列表变化时调用它，软删 / 归档仍保留在原槽位。
- 5 色槽位与 5 项上限由 `WhoSelection` 拥有；日历的环色规则（`RingColor.kt`）、历史的日期范围输入仍留在各自 adapter；统计期间与对比区间在候选 03 起改由 `LocalTime.statsWindow` 计算（见 [ADR-0004](0004-local-time-module.md)），不进入选择 module。
- 共享 UI `ui/component/WhoFilterSection.kt` 提供 5 色参考块、`未筛选 / 已选 X/5`、彩色 chip 与选满置灰，日历 / 历史 / 统计三处复用；筛选标签继续由 `PartnerEntity.filterLabel()` 渲染。

`CalendarFilter` 与 `StatsTarget` 被删除；`HistoryFilter` 变为 `(who, start, end)`，`StatsQuery` 变为 `(period, who, customStart, customEnd)`（候选 03 起自订起止为 `LocalDate?`，见 [ADR-0004](0004-local-time-module.md)）。

### 2. 删除 `record.is_solo`

- `RecordEntity` / `RecordDraft` / `AddRecordViewModel` / `RecordRepository` / 全部 SQL 与测试 fixture 移除 `is_solo`。
- 一个人 = 记录没有任何 `record_partner_cross_ref`；`RecordListRow.solo` / `CalendarEntry.solo` 继续从 `partnerIdList` 推导，统计从 `partnerRefs` 推导。
- DB 仍是 **v8 全新安装基线**：本次改动时 v8 尚未发版（v8 后随 v2.0.0 首次发布），直接在基线内删列并重新生成 `app/schemas/.../8.json`，不新增 v9、不保留旧兼容。

### 3. 统计改为「一次范围加载 + 纯 Kotlin 报告」

- `StatsDao` 只保留 3 条按 `deleted_at IS NULL AND timestamp BETWEEN :from AND :to` 加载的查询：
  - `recordsBetween`
  - `dictionaryRefsBetween`
  - `partnerRefsBetween`
- `StatsReport.build(records, dictionaryRefs, partnerRefs, partners, who, time)` 是纯函数，不访问数据库；在内存中完成 who 过滤与全部指标（总览、字典排行、主动方、星期、月度序列、伴侣排行）。`StatsRepository.load(from, to, who, time)` 只负责加载 3 份范围数据 + `partnerDao().allForSync()`，然后调用它。（候选 03 起 `zone: ZoneId` 参数改为本地时间 module 的 `time: LocalTime`，见 [ADR-0004](0004-local-time-module.md)。）
- 统计口径：
  - **作用域** = 时间范围内、且命中 `who` 的记录；多选 OR；无选择包含一个人。
  - **一个人 / 有伴侣**：一个人 = 作用域内没有任何 partner 关联；有伴侣记录数 = `total - solo`，用于平均伴侣高潮的分母。
  - **伴侣人数 / 排行**：作用域内被记录关联、且 `partner` 表仍有该行的伴侣都计入（含已删 / 已归档，无筛选时同样计入）；彻底删除（物理删行）的伴侣不计入。排行名 = 关联 `label` + `partnerDisplayName(label, deleted)`：已删带「（已删除）」，已归档不带标记。百分比分母沿用 `total`，按次数降序、名字升序。
  - **字典排行**：直接使用关联 `label`；按 `dictionaryNameKey` 归一化合并，同一条记录同名只计一次，空白 label 不计排行；类型分母 = `total`，地点 / 姿势 / 情趣用品分母 = 有该 kind 关联的记录数。
  - **防护**：分母 = 有伴侣关联且填写了「有 / 没有」的记录（`UNKNOWN` 不进分母），分子 = 「有」。
  - **主动方**：只统计填写了主动方的记录，分母 = 这些记录数；标签与顺序沿用 `INITIATOR_LABELS`（`InitiatorLabelsTest` 继续兜底）。
  - **星期 / 月度**：按传入 `LocalTime` 的本地日期计算（候选 03 前为 `zone: ZoneId`）；星期顺序周一..周日；月度按 `yyyy-MM` 升序，有记录的月份都会出现（时长 / 高潮为 0 也给出点）。
- 统计页「和谁」从单选下拉改为多选 bottom sheet：无选择显示「全部」，有选择显示「已选 X/5」；已删 / 已归档伴侣与日历 / 历史使用同一选项来源和标签（配对 `filterLabel()`）。

## 后果

- **行为变化（已接受）**：
  - 统计的「和谁」从三选一变为多选；无选择 = 全部；一个人可与伴侣同选。
  - 已删 / 已归档伴侣重新计入伴侣人数与排行（无筛选时也计入）；已删伴侣排行名带「（已删除）」，已归档不带；彻底删除仍不计入。
  - 一个人由关联推导，不再有可漂移的 `record.is_solo` 副本。
  - 历史 / 统计共享 5 色槽位与 5 项上限；历史底部面板也显示色板与已选计数。
- **代码简化**：15 条重复聚合 SQL 降为 3 条范围加载；`CalendarFilter`、`StatsTarget` 与 `soloOnly` 参数被移除；who 的选项来源、匹配、裁剪、标签只保留一处定义。
- **数据兼容**：本次改动时 v8 仍未发版（v8 后随 v2.0.0 首次发布）；任何在本改动之前生成的 v8 数据库（含 `is_solo` 列）不兼容，设备需清除应用数据或重装。备份恢复仍只接受 `user_version == 8` 的备份；旧 v8 结构（含 `is_solo`）若尝试恢复，会在整表替换阶段因列不匹配失败并回滚，本机数据不变。
- **测试**：新增 `WhoSelectionTest`（槽位、上限、裁剪、OR 匹配）与 `StatsReportTest`（多选、并集、已删 / 已归档、purged、分母、去重、月度、主动方）；`CalendarRingColorTest` / `RhythmCalculatorTest` / `HistoryFilterTest` / `FilterPruneTest` 适配新模型；`StatsGoldenTest` 等集成测试更新并按新口径补统计多选与删除 / 归档用例。
