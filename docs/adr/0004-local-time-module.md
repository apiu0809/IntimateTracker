# ADR-0004：本地时间 module 与时钟 seam

- 状态：已采纳
- 日期：2026-12-15
- 相关：[ADR-0003](0003-unified-who-selection.md)、[ARCHITECTURE](../ARCHITECTURE.md)、[GLOSSARY](../../GLOSSARY.md)

## 背景

「本地日期」的规则散落在多个展示面：

- `RecordClock.localDate` 存在，但只有选择器调用；日历、历史、统计、节奏、详情、相册各自重复 `Instant.ofEpochMilli(...).atZone(zone).toLocalDate()`；
- 日历用固定 `86_400_000 ms` 算日终，在夏令时 23 / 25 小时的日子会切错；
- 统计的期间 / 上一区间计算（`range` / `previousRange`）私有地活在 `StatisticsViewModel`，没有测试，且调用时直接读 `LocalDate.now()`；
- 历史与统计各自写了一遍 Material3 `DatePicker` 的 UTC 零点 ↔ `LocalDate` 桥接；
- 节奏、统计报告、详情、相册各自持有 `ZoneId` 或直接读系统时区，时钟没有可注入的 seam。

## 决定

### 1. 新增本地时间 module

新增 `domain/LocalTime.kt`：

```kotlin
class LocalTime(
    val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: Clock = Clock.system(zone),
) {
    companion object { fun system(zone: ZoneId = ZoneId.systemDefault()): LocalTime }
}
```

module 拥有：

- **epoch ↔ 本地日期 / 月份 / 时分**：`localDate`、`localMonth`、`localDateTime`、`timeParts`、`atLocal`；
- **日 / 月 / 自订范围**：`dayWindow`、`monthWindow`、`customWindow`；日终统一为「次日 00:00 - 1ms」，不假设每天 24 小时；
- **统计 6 种期间与上一区间**：`StatsPeriod`（最近 7 天 / 最近 30 天 / 逐月比较 / 逐年比较 / 自订比较 / 全部时间）与 `statsWindow(period, customStart, customEnd): StatsWindow`；
- **DatePicker UTC 桥接**：`dateToPickerMillis(date)` / `pickerMillisToDate(millis)`，固定 UTC 零点，不随设备时区漂移；
- **时钟 seam**：`now()` / `today()` 全部来自构造时注入的 `java.time.Clock`；生产 `LocalTime.system()` 使用系统时钟，测试用 `Clock.fixed(...)` 注入固定时钟。

Hilt 新增 `di/TimeModule.kt` 提供生产 `LocalTime`（不缓存为单例，每次注入取当前系统时区）；Calendar / History / Statistics / AddRecord ViewModel 注入 `LocalTime`（默认 `LocalTime.system()`），直接构造测试可传入固定时钟的 `LocalTime`。Compose UI 在组合时用 `LocalTime.system()`（生产与注入的 ViewModel 同一系统时区；假设进程内时区稳定，运行中改时区后重新进入页面）。测试可直接构造 `LocalTime(zone, Clock.fixed(...))`。

### 2. 各展示面只做 adapter

- `CalendarViewModel`：`today`、`monthWindow`、`dayWindow`、`localDate`、节奏计算全部走 `LocalTime`；删除固定 `DAY_MILLIS`。
- `HistoryViewModel` / `HistoryScreen`：按 `localDate` 分组、按 `localMonth` 分相册、DatePicker 走 module 桥接。
- `StatisticsViewModel` / `StatisticsScreen`：期间与上一区间由 `LocalTime.statsWindow` 计算；自订范围只保存 `LocalDate`；DatePicker 走 module 桥接；`StatsPeriod` 移至 domain（UI 标签留在 `StatisticsScreen`，文案与 6 项顺序不变）。
- `StatsReport` / `StatsRepository`：星期、月度与本地日期换算消费 `LocalTime`（不再直接接 `ZoneId`）。
- `AddRecordViewModel`：新建记录的默认时间改为 `time.now()`（仍可通过表单选择器改写），让默认时间也走时钟 seam。
- `RhythmCalculator` / `RecordRepository.rhythm`：日分组与「今天」消费 `LocalTime`；`RecordRepository.rhythm` 接受 `time: LocalTime = LocalTime.system()`。
- 选择器 / 详情 / 新增编辑 / 相册 / 记录行：`DateTimePickerDialog`、`AddRecordScreen`、`RecordDetailScreen`、`PhotoViewer`、`RecordRowItem` 统一消费 `LocalTime` 与 UI 格式化 helper。

**格式化留在 UI**：`HH:mm` 由 `ui/component/RecordTimeFormat.kt` 的 `formatRecordClock` 负责，中文日期格式仍在各 UI 文件；`RecordClock.kt` 与其测试被删除。

### 3. 行为口径

- 6 种期间、`ALL` / 最近 7 / 30 天、逐月比较、逐年比较与默认自订范围（最近 30 个本地日）保持原口径；UI 文案与顺序不变。
- 日 / 月 / 自订范围改为按本地日界闭区间（含首尾）；跨 DST 时一天是 23 / 25 小时，不再用固定 24 小时。
- 自订比较的上一区间改为「紧邻其前、相同**本地日数**」的区间（按本地日界对齐）。非 DST 时区与旧实现一致；跨 DST 时旧实现按等长毫秒切分，会把上一区间起点切到前一天 23:00，现在修正为完整本地日。
- 逐月 / 逐年比较仍以「本月 / 本年 1 日至今」对比「上一个完整自然月 / 自然年」。
- DatePicker UTC 桥接语义不变（Material3 约定选中日为 UTC 零点），只是收进 module 由一处维护。
- 无数据库 schema 变化；候选 02 的 `StatsRepository.load(from, to, who, time)` 只是把 `ZoneId` 换成 `LocalTime`。

## 后果

- **一个主人**：本地日期、日/月边界、期间窗口、DatePicker 桥接与时钟只在 `LocalTime` 定义；各展示面是 adapter，格式化在 UI。
- **可测试**：`LocalTimeTest` 覆盖 epoch ↔ 本地日期、DST 日/月边界、6 种期间与上一区间（含固定时钟与跨 DST 自订比较）、DatePicker 桥接；不需要 Android 设备或真实时间。
- **一处修 DST**：日历按天查询、统计窗口、节奏日分组从此共享同一套本地日界。
- **接口变化**：`RecordClock` 删除；`StatsReport.build` / `StatsRepository.load` / `RhythmCalculator.compute` / `RecordRepository.rhythm` 改为消费 `LocalTime`；`StatsPeriod` 移至 `domain`；`StatisticsViewModel` 不再包含 `range` / `previousRange`。
- **文档**：`ARCHITECTURE.md`、`GLOSSARY.md`、`README.md`、`TASK_STATE.md`、`HISTORY.md` 同步更新。
