# ADR-0002：历史真相改为「label 即真相」

- 状态：已采纳
- 日期：2026-12-15
- 相关：[ADR-0001](0001-fresh-install-baseline.md)、[历史真相 module](../../GLOSSARY.md)

## 背景

旧规则在读取时决定历史展示名：

- 父行还在（含软删）→ 取父行当前名；
- 父行被彻底删除 → 回退到关联行的 `label` 快照；
- 伴侣再按父行状态补「（已删除）」；字典项不加后缀。

这条“当前名优先”规则被复制到列表 / 日历 SQL、详情查询、统计映射、编辑表单幽灵项、筛选标签与保存回写六处；`DeletedLabels` 还要求 Kotlin 后缀常量与 SQL 字面量手工同步。

## 决定

将历史展示名收敛为 **写入侧不变量**：

1. 关联行的 `label` 是历史展示名的唯一真相；写入记录、字典 / 伴侣改名、恢复改名时，由 `HistoryTruth` module 解析并同步 label。
2. 读取直接使用 label，不再回查父行当前名；只有伴侣的「已删除」标记看父行状态，筛选面板的「（已归档）」看 `is_archived`。
3. `label` 两列收紧为 `NOT NULL`；旧数据不迁移（见 ADR-0001）。
4. 写入 label 的规则：
   - 父行当前存在（含软删）→ 当前名；
   - 父行已彻底删除 → 沿用这条记录原来的 label（幽灵项）；
   - 两者都没有 → 丢弃悬空 id。
5. 统计直接按 `record_dictionary_ref.label` 分组、按 `dictionaryNameKey` 合并去重；不再读取 `dictionary_item` 全表或 `dictionaryHistoryLabels`。

## 后果

- 正常路径（记录保存、改名、软删、归档、恢复、彻底删除）用户可见行为与旧规则一致。
- 行为变化：如果 label 与父行当前名不一致（例如绕过 module / repository 直接改父行），读取显示 label，不再自动纠正。所有写入 / 改名必须经过 module。
- 代码简化：列表 / 日历 SQL 不再 join 字典表取名字；统计不再依赖父行名与历史名称查询；详情 / 编辑 / 筛选共用同一标记规则；`DeletedLabels.kt` 与 `dictionaryHistoryLabels` 被移除。
- 测试：`HistoryTruthRulesTest` 覆盖纯规则；`HistoryTruthModuleTest` 覆盖写入、改名同步、标记、幽灵项与“label 即真相”；原有历史真相 / 统计 / 字典 / 筛选用例继续作为回归。
