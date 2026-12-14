# GLOSSARY — 领域词汇与 module 边界

> 本文件给历史真相、筛选、时间、记录表单、备份媒体等概念一个稳定的名字。
> 架构评审与后续重构以这里的词为准；新增 module 或改变语义时同步更新。

## 记录与关联

- **记录（record）**：一次发生的事实。可软删；彻底删除记录会级联清掉它的照片与关联。
- **关联行（link row）**：`record_partner_cross_ref` / `record_dictionary_ref` 中的一行，把记录连到伴侣或字典项。只对 `record` 挂外键。
- **规范 label（canonical label）**：关联行上的 `label`，是这条历史关联的展示名。写入 / 改名时由历史真相 module 维护，读取时直接使用。
- **幽灵项（ghost option）**：父行已被彻底删除、但当前记录仍关联着的选项；编辑表单保留它，展示名取关联 label。
- **历史真相（history truth）**：删除父行不删除历史关联；字典项只显示名字，伴侣保留「（已删除）」标记；统计按归一化名称合并同名项。
- **一个人（solo）**：记录没有任何伴侣关联；与类型名无关。由关联推导，不再存 `record.is_solo`。
- **和谁（who）**：日历 / 历史 / 统计里按「一个人 + 伴侣」筛选的口径；无选择 = 全部，多选 = OR，一个人可与伴侣同选。
- **可筛选伴侣（filterable partner）**：筛选面板的选项来源（`PartnerRepository.observeFilterable()`），含已删 / 已归档；彻底删除的伴侣不在选项里。

## 模块（module）与接缝（seam）

- **历史真相 module**：`domain/HistoryTruth.kt`（纯规则与类型）+ `data/history/HistoryTruth.kt`（写入、改名同步、读取解析）。写侧维护规范 label，读侧只负责伴侣标记与归一化 key；调用方不传名字、不拼后缀。
- **和谁选择 module**：`domain/WhoSelection.kt`（已选槽位、一个人标记、5 项上限、匹配、失效裁剪）+ 共享 `ui/component/WhoFilterSection.kt`。日历 / 历史 / 统计是它的 adapter：日期范围、统计期间、环色仍留在各自展示面；选项来源统一为 `PartnerRepository.observeFilterable()`。
- **统计报告 module**：`data/repo/StatsReport.kt`（纯函数：who 过滤 + 全部指标）+ `data/db/StatsDao.kt`（3 条范围加载查询）+ `data/repo/StatsRepository.kt`（加载与组装）。统计不再用 SQL 聚合，也不再有 `StatsTarget` / `is_solo`。
- **数据接缝（data seam）**：Room / DAO 是历史真相 module 的实现；列表、日历、详情、统计、编辑表单、筛选标签是它的 adapter。

## 不变量

1. 关联行的 `label` 是历史展示名的唯一真相；读取不再回查父行当前名。
2. 写入记录、保存字典 / 伴侣改名时，必须经过历史真相 module 同步 label；绕过它改名不会自动改写历史展示名。
3. 字典项在记录 / 日历 / 详情 / 统计里只显示名字，不加「（已删除）」；伴侣仍保留「（已删除）」标记；筛选面板另加「（已归档）」。
4. 统计按 `dictionaryNameKey` 归一化名称合并，同一记录只计一次；分母口径不变；伴侣人数 / 排行计入作用域内仍有 `partner` 行的伴侣（含已删 / 已归档），彻底删除的不计入（已删排行名带「（已删除）」，已归档不带）。
5. 数据库从 v8 起为全新安装基线；旧库不迁移，旧备份不恢复。
6. 一个人 = 没有任何伴侣关联；日历 / 历史 / 统计的「和谁」共用 `WhoSelection` 与 `matchesWho`，选项统一为「一个人 + 可筛选伴侣」。
