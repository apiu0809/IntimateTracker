package com.mysecret.intimatetracker.domain

import com.mysecret.intimatetracker.domain.model.Initiator
import com.mysecret.intimatetracker.domain.model.Protection

/**
 * 记录表单的字段目录：顺序即表单与详情页的字段顺序。
 *
 * - 字段标识（[key]）与简化输入的设置键（[settingKey]）只在目录里定义；
 * - 中文标签与卡片图标属于展示层，见 `ui/record/RecordFieldUi.kt`（按目录穷举）；
 * - 设置键保持 `form.field.<key>.visible` 前缀，备份白名单按前缀识别用户偏好。
 */
enum class FormField(val key: String) {
    ICON("icon"),
    PHOTO("photo"),
    PARTNER("partner"),
    INITIATOR("initiator"),
    DURATION("duration"),
    SATISFACTION("satisfaction"),
    SEX_TYPE("sexType"),
    TOY("toy"),
    LOCATION("location"),
    POSITION("position"),
    PROTECTION("protection"),
    MY_ORGASM("myOrgasm"),
    PARTNER_ORGASM("partnerOrgasm"),
    NOTES("notes"),
    ;

    val settingKey: String get() = "$SETTING_PREFIX$key.visible"

    companion object {
        /** 简化输入设置键前缀；`SettingsBackup` 按它把可见性归为用户偏好。 */
        const val SETTING_PREFIX = "form.field."
    }
}

/**
 * 记录表单的内存态（新建 / 编辑共用）。
 *
 * 时间由调用方通过时钟 seam 传入；[iconManual] 只表示「用户在这次编辑里手动点过图标」，
 * 不落库、不参与 [RecordDraft] 转换。
 */
data class RecordForm(
    val timestamp: Long,
    val icon: String? = RecordEditor.DEFAULT_ICON,
    val iconManual: Boolean = false,
    val durationMinutes: Int? = null,
    val satisfaction: Int = 0,
    val initiator: Initiator? = null,
    val protection: Protection? = null,
    val myOrgasm: Int = 0,
    val partnerOrgasm: Int = 0,
    val notes: String = "",
    val partnerIds: Set<String> = emptySet(),
    val sexTypeIds: Set<String> = emptySet(),
    val positionIds: Set<String> = emptySet(),
    val toyIds: Set<String> = emptySet(),
    val locationIds: Set<String> = emptySet(),
)

/** 写入形状：`RecordRepository.save` / `loadDraft` 使用；空值统一为 null / 空列表。 */
data class RecordDraft(
    val id: String? = null,
    val timestamp: Long,
    val icon: String? = null,
    val durationMinutes: Int? = null,
    val satisfaction: Int? = null,
    val initiator: Initiator? = null,
    val protection: Protection? = null,
    val myOrgasmCount: Int = 0,
    val partnerOrgasmCount: Int = 0,
    val notes: String? = null,
    val partnerIds: List<String> = emptyList(),
    val sexTypeIds: List<String> = emptyList(),
    val positionIds: List<String> = emptyList(),
    val toyIds: List<String> = emptyList(),
    val locationIds: List<String> = emptyList(),
)

/** 编辑表单的候选伴侣；[ghost] = 父行已彻底删除，只靠关联 label 补出来的历史选项。 */
data class PartnerOption(
    val id: String,
    val name: String,
    val deleted: Boolean = false,
    val archived: Boolean = false,
    val avatarPath: String? = null,
    val ghost: Boolean = false,
)

/** 编辑表单的候选字典项；[ghost] = 父行已彻底删除，只靠关联 label 补出来的历史选项。 */
data class DictionaryOption(
    val id: String,
    val name: String,
    val deleted: Boolean = false,
    val ghost: Boolean = false,
)

/** 记录的一条关联（编辑表单补幽灵项用）：kind 取 `partner` 或字典 `kind.key`。 */
data class EditorLink(
    val kind: String,
    val id: String,
    val label: String?,
)

/**
 * 记录编辑器 module。
 *
 * 拥有：字段目录（[FormField]）、表单草稿状态（[RecordForm]）、写入形状（[RecordDraft]）、
 * 简化输入可见性（至少保留 [MIN_VISIBLE_FIELDS] 个字段）、编辑选项与幽灵项合并、
 * 图标推导，以及 [RecordForm] ↔ [RecordDraft] 的双向转换。
 *
 * 页面与 ViewModel 只做 adapter：按目录渲染字段、把用户操作委托给这里、把结果落库。
 */
object RecordEditor {

    /** 新建记录默认图标（用户未手动选择时）。 */
    const val DEFAULT_ICON = "🔥"

    /** 每条记录最多可包含的照片数。 */
    const val MAX_PHOTOS = 3

    /** 简化输入至少保留的可见字段数。 */
    const val MIN_VISIBLE_FIELDS = 2

    /** 伴侣关联行的 kind。 */
    const val KIND_PARTNER = "partner"

    // ---- 表单草稿 ↔ 写入形状 ----

    /** 新建记录表单：时间来自调用方的时钟 seam，其余用默认值。 */
    fun newForm(now: Long): RecordForm = RecordForm(timestamp = now)

    /** 写入形状 → 表单草稿：0 / 空值还原成表单默认；已存记录不视为手动选过图标。 */
    fun toForm(draft: RecordDraft): RecordForm = RecordForm(
        timestamp = draft.timestamp,
        icon = draft.icon,
        iconManual = false,
        durationMinutes = draft.durationMinutes,
        satisfaction = draft.satisfaction ?: 0,
        initiator = draft.initiator,
        protection = draft.protection,
        myOrgasm = draft.myOrgasmCount,
        partnerOrgasm = draft.partnerOrgasmCount,
        notes = draft.notes.orEmpty(),
        partnerIds = draft.partnerIds.toSet(),
        sexTypeIds = draft.sexTypeIds.toSet(),
        positionIds = draft.positionIds.toSet(),
        toyIds = draft.toyIds.toSet(),
        locationIds = draft.locationIds.toSet(),
    )

    /** 表单草稿 → 写入形状：0 星与空备注归一化为 null；列表保持勾选顺序。 */
    fun toDraft(form: RecordForm, id: String?): RecordDraft = RecordDraft(
        id = id,
        timestamp = form.timestamp,
        icon = form.icon,
        durationMinutes = form.durationMinutes,
        satisfaction = form.satisfaction.takeIf { it > 0 },
        initiator = form.initiator,
        protection = form.protection,
        myOrgasmCount = form.myOrgasm,
        partnerOrgasmCount = form.partnerOrgasm,
        notes = form.notes.takeIf { it.isNotEmpty() },
        partnerIds = form.partnerIds.toList(),
        sexTypeIds = form.sexTypeIds.toList(),
        positionIds = form.positionIds.toList(),
        toyIds = form.toyIds.toList(),
        locationIds = form.locationIds.toList(),
    )

    // ---- 图标推导 ----

    /**
     * 表单顶部的图标预览：与列表同一口径——记录没有图标时，一个人兜底 🖐️；
     * 只用于预览，不写回 [RecordForm.icon]（否则以后加伴侣会留着这枚兜底图标）。
     */
    fun previewIcon(form: RecordForm): String? =
        form.icon ?: if (form.partnerIds.isEmpty()) RecordIcons.SOLO_ICON else null

    /** 自动图标规则：按选择顺序取第一个有映射的类型图标，否则 5 / 4 星，否则无。 */
    fun deriveAutoIcon(typeNames: List<String>, satisfaction: Int): String? =
        typeNames.firstNotNullOfOrNull { RecordIcons.TYPE_ICONS[it] }
            ?: when (satisfaction) {
                5 -> RecordIcons.SATISFACTION_FIVE
                4 -> RecordIcons.SATISFACTION_FOUR
                else -> null
            }

    /** 未手动选过图标时按当前类型 / 星级覆盖图标；推导不出时保持原样。 */
    fun autoIcon(form: RecordForm, nameOfType: (String) -> String?): RecordForm {
        if (form.iconManual) return form
        val derived = deriveAutoIcon(form.sexTypeIds.mapNotNull(nameOfType), form.satisfaction)
            ?: return form
        return form.copy(icon = derived)
    }

    /** 用户手动选图标：从此不再被自动推导覆盖。 */
    fun withIcon(form: RecordForm, icon: String): RecordForm =
        form.copy(icon = icon, iconManual = true)

    fun withSatisfaction(
        form: RecordForm,
        stars: Int,
        nameOfType: (String) -> String?,
    ): RecordForm = autoIcon(form.copy(satisfaction = stars), nameOfType)

    fun withSexType(
        form: RecordForm,
        id: String,
        nameOfType: (String) -> String?,
    ): RecordForm {
        val sexTypeIds = if (id in form.sexTypeIds) form.sexTypeIds - id else form.sexTypeIds + id
        return autoIcon(form.copy(sexTypeIds = sexTypeIds), nameOfType)
    }

    // ---- 照片上限 ----

    /** 本次还能接收的照片数：每条记录最多 [MAX_PHOTOS] 张，超出部分由调用方丢弃并提示。 */
    fun photoRoom(existingCount: Int, pendingCount: Int): Int =
        (MAX_PHOTOS - existingCount - pendingCount).coerceAtLeast(0)

    // ---- 编辑选项与幽灵项 ----

    /**
     * 把本记录关联、但父行已被彻底删除的伴侣补成幽灵选项（展示名取关联 label）。
     * 父行仍在（含已删 / 已归档）的用父行数据；没有 label 的悬空关联补不出来，忽略。
     */
    fun mergePartnerOptions(
        partners: List<PartnerOption>,
        links: List<EditorLink>,
    ): List<PartnerOption> {
        val known = partners.mapTo(HashSet()) { it.id }
        val ghosts = links.asSequence()
            .filter { it.kind == KIND_PARTNER && it.id !in known && !it.label.isNullOrBlank() }
            .map { PartnerOption(id = it.id, name = it.label.orEmpty(), deleted = true, ghost = true) }
            .toList()
        return if (ghosts.isEmpty()) partners else partners + ghosts
    }

    /** 字典项的幽灵项合并：只取对应 [kind] 的关联；名字只显示 label，不加删除后缀。 */
    fun mergeDictionaryOptions(
        items: List<DictionaryOption>,
        links: List<EditorLink>,
        kind: String,
    ): List<DictionaryOption> {
        val known = items.mapTo(HashSet()) { it.id }
        val ghosts = links.asSequence()
            .filter { it.kind == kind && it.id !in known && !it.label.isNullOrBlank() }
            .map { DictionaryOption(id = it.id, name = it.label.orEmpty(), deleted = true, ghost = true) }
            .toList()
        return if (ghosts.isEmpty()) items else items + ghosts
    }

    /** 表单里展示的伴侣：新建只列在用；编辑额外保留本记录已选中的已删 / 已归档 / 幽灵项。 */
    fun visiblePartnerOptions(
        options: List<PartnerOption>,
        selected: Set<String>,
    ): List<PartnerOption> = options.filter { it.id in selected || (!it.deleted && !it.archived) }

    /** 表单里展示的字典项：新建只列在用；编辑额外保留本记录已选中的已删 / 幽灵项。 */
    fun visibleDictionaryOptions(
        options: List<DictionaryOption>,
        selected: Set<String>,
    ): List<DictionaryOption> = options.filter { it.id in selected || !it.deleted }

    // ---- 简化输入可见性 ----

    /** 默认全部字段可见（新装 / 未设置过）。 */
    fun defaultVisibility(): Map<FormField, Boolean> =
        FormField.entries.associateWith { true }

    /** 从 settings 表的键值还原可见性：只有显式 "false" 才隐藏。 */
    fun visibilityFromSettings(settings: Map<String, String>): Map<FormField, Boolean> =
        FormField.entries.associateWith { settings[it.settingKey] != "false" }

    fun isVisible(visibility: Map<FormField, Boolean>, field: FormField): Boolean =
        visibility[field] ?: true

    fun visibleCount(visibility: Map<FormField, Boolean>): Int =
        FormField.entries.count { isVisible(visibility, it) }

    /** 按目录顺序返回当前可见字段。 */
    fun visibleFields(visibility: Map<FormField, Boolean>): List<FormField> =
        FormField.entries.filter { isVisible(visibility, it) }

    /**
     * 简化输入开关的唯一规则：
     * - 显示一个字段永远允许（即使存量设置已经少于 2 个可见）；
     * - 隐藏后若可见字段不足 [MIN_VISIBLE_FIELDS] 个，则拒绝并返回原可见性。
     */
    fun setVisible(
        visibility: Map<FormField, Boolean>,
        field: FormField,
        visible: Boolean,
    ): Map<FormField, Boolean> {
        val next = visibility + (field to visible)
        if (visible || visibleCount(next) >= MIN_VISIBLE_FIELDS) return next
        return visibility
    }
}
