# ADR-0001：全新安装基线与旧兼容清理

- 状态：已采纳
- 日期：2026-12-15
- 相关：[历史真相 module](0002-history-truth-label-authority.md)、[ARCHITECTURE](../ARCHITECTURE.md)

## 背景

v1.16.0 之前，仓库维护了 v1→v7 的完整 Room 迁移链，并支持恢复 DB v4–v6 的旧备份。继续保留这些路径会：

- 让每次 schema 变化都必须同时维护迁移、旧表搬运与旧备份测试；
- 让“旧兼容”代码与新规则并存，增加阅读与验证成本；
- 限制历史真相 module 对 `label` 等列的直接收紧。

## 决定

1. 数据库以 **v8 为全新基线**：`AppDatabase.version = 8`，只导出 `app/schemas/.../8.json`。
2. 删除 v1→v7 迁移链、`MigrationTest` 与旧 schema 文件；旧安装（DB v7 及更早）不迁移，需要清除应用数据或重装。
3. 旧备份（DB v7 及更早）不再迁移恢复；恢复只接受当前基线。版本更旧返回 `TooOld`，更新返回 `TooNew`。
4. v8 之后再改 schema 时，从 v8 重新开始维护迁移链与迁移测试；不再追溯 v7 及更早版本。

## 后果

- 用户侧：升级到本版本前必须清除应用数据；本机旧数据与旧备份不会自动带入。这是明确接受的产品取舍。
- 代码侧：`Migrations.kt`、`MigrationTest.kt` 与旧 schema JSON 被移除；`BackupManager` 只校验恢复库的 `user_version == APP_DB_VERSION`，不再打开临时 Room 库跑迁移。
- 文档侧：`docs/DB_MIGRATION.md` 改为“v8 基线与后续迁移规则”；`README.md` / `TASK_STATE.md` 标注全新安装要求。
- 测试侧：旧迁移、旧 v6 备份恢复用例删除；当前 schema、备份/恢复与清空用例保留。
