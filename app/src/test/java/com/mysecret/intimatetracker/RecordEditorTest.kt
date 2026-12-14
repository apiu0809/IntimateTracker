package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.FormField
import com.mysecret.intimatetracker.domain.RecordEditor
import com.mysecret.intimatetracker.domain.RecordDraft
import com.mysecret.intimatetracker.domain.RecordForm
import com.mysecret.intimatetracker.domain.DictionaryOption
import com.mysecret.intimatetracker.domain.EditorLink
import com.mysecret.intimatetracker.domain.PartnerOption
import com.mysecret.intimatetracker.domain.model.Initiator
import com.mysecret.intimatetracker.domain.model.Protection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordEditorTest {

    @Test
    fun formFieldCatalog_isTheFourteenFieldsInFormOrder() {
        assertEquals(
            listOf(
                "icon",
                "photo",
                "partner",
                "initiator",
                "duration",
                "satisfaction",
                "sexType",
                "toy",
                "location",
                "position",
                "protection",
                "myOrgasm",
                "partnerOrgasm",
                "notes",
            ),
            FormField.entries.map { it.key },
        )
    }

    @Test
    fun formFieldSettingKeys_keepTheBackupWhitelistPrefix() {
        assertEquals("form.field.icon.visible", FormField.ICON.settingKey)
        assertEquals("form.field.sexType.visible", FormField.SEX_TYPE.settingKey)
        assertEquals("form.field.partnerOrgasm.visible", FormField.PARTNER_ORGASM.settingKey)
        assertTrue(
            FormField.entries.all {
                it.settingKey.startsWith("form.field.") && it.settingKey.endsWith(".visible")
            },
        )
        assertEquals(FormField.entries.size, FormField.entries.map { it.settingKey }.toSet().size)
    }

    @Test
    fun visibility_defaultsToAllFieldsVisible() {
        val visibility = RecordEditor.visibilityFromSettings(emptyMap())

        assertEquals(FormField.entries.toSet(), visibility.keys)
        assertTrue(visibility.values.all { it })
        assertEquals(FormField.entries.size, RecordEditor.visibleCount(visibility))
        assertEquals(FormField.entries, RecordEditor.visibleFields(visibility))
    }

    @Test
    fun visibility_onlyExplicitFalseHidesAField() {
        val visibility = RecordEditor.visibilityFromSettings(
            mapOf(
                "form.field.toy.visible" to "false",
                "form.field.notes.visible" to "true",
                "form.field.icon.visible" to "garbage",
            ),
        )

        assertFalse(visibility.getValue(FormField.TOY))
        assertTrue(visibility.getValue(FormField.NOTES))
        assertTrue("只有显式 false 才隐藏", visibility.getValue(FormField.ICON))
        assertEquals(FormField.entries.size - 1, RecordEditor.visibleCount(visibility))
    }

    @Test
    fun hiding_isBlockedWhenOnlyTwoFieldsWouldRemain() {
        var visibility = RecordEditor.defaultVisibility()
        FormField.entries
            .filter { it != FormField.ICON && it != FormField.NOTES }
            .forEach { field -> visibility = RecordEditor.setVisible(visibility, field, false) }

        assertEquals(2, RecordEditor.visibleCount(visibility))
        assertEquals(listOf(FormField.ICON, FormField.NOTES), RecordEditor.visibleFields(visibility))

        // 再隐藏任意一个可见字段 → 拒绝，保持 2 个可见
        visibility = RecordEditor.setVisible(visibility, FormField.ICON, false)
        assertTrue(visibility.getValue(FormField.ICON))
        assertEquals(2, RecordEditor.visibleCount(visibility))

        // 隐藏本来就隐藏的字段不改变结果；显示第三个字段后才可以继续隐藏
        visibility = RecordEditor.setVisible(visibility, FormField.TOY, false)
        assertEquals(2, RecordEditor.visibleCount(visibility))
        visibility = RecordEditor.setVisible(visibility, FormField.TOY, true)
        assertEquals(3, RecordEditor.visibleCount(visibility))
        visibility = RecordEditor.setVisible(visibility, FormField.ICON, false)
        assertFalse(visibility.getValue(FormField.ICON))
        assertEquals(2, RecordEditor.visibleCount(visibility))
    }

    @Test
    fun showing_isNeverBlockedEvenWhenStoredVisibilityIsBelowMinimum() {
        val broken = FormField.entries.associateWith { false }

        val next = RecordEditor.setVisible(broken, FormField.NOTES, true)

        assertTrue(next.getValue(FormField.NOTES))
        assertEquals(1, RecordEditor.visibleCount(next))
    }

    @Test
    fun hiding_isRejectedWhenStoredVisibilityIsAlreadyBelowMinimum() {
        val oneVisible = FormField.entries.associateWith { it == FormField.NOTES }

        val afterHide = RecordEditor.setVisible(oneVisible, FormField.NOTES, false)

        assertTrue("存量只有 1 个可见时，隐藏它也必须拒绝", afterHide.getValue(FormField.NOTES))
        assertEquals(1, RecordEditor.visibleCount(afterHide))
        assertEquals(2, RecordEditor.visibleCount(RecordEditor.setVisible(oneVisible, FormField.ICON, true)))
    }

    @Test
    fun newForm_startsWithDefaultIconAndEmptySelections() {
        val form = RecordEditor.newForm(now = 1_700_000_000_000L)

        assertEquals(1_700_000_000_000L, form.timestamp)
        assertEquals("🔥", form.icon)
        assertFalse(form.iconManual)
        assertNull(form.durationMinutes)
        assertEquals(0, form.satisfaction)
        assertNull(form.initiator)
        assertNull(form.protection)
        assertEquals(0, form.myOrgasm)
        assertEquals(0, form.partnerOrgasm)
        assertEquals("", form.notes)
        assertTrue(form.partnerIds.isEmpty())
        assertTrue(form.sexTypeIds.isEmpty())
        assertTrue(form.positionIds.isEmpty())
        assertTrue(form.toyIds.isEmpty())
        assertTrue(form.locationIds.isEmpty())
    }

    @Test
    fun toDraft_mapsFormStateToStorageShape() {
        val form = RecordForm(
            timestamp = 1234L,
            icon = "🎉",
            durationMinutes = 45,
            satisfaction = 4,
            initiator = Initiator.BOTH,
            protection = Protection.YES,
            myOrgasm = 2,
            partnerOrgasm = 3,
            notes = "备注",
            partnerIds = linkedSetOf("p1", "p2"),
            sexTypeIds = linkedSetOf("st1"),
            positionIds = linkedSetOf("pos1"),
            toyIds = linkedSetOf("toy1"),
            locationIds = linkedSetOf("loc1"),
        )

        val draft = RecordEditor.toDraft(form, id = "rec-1")

        assertEquals("rec-1", draft.id)
        assertEquals(1234L, draft.timestamp)
        assertEquals("🎉", draft.icon)
        assertEquals(45, draft.durationMinutes)
        assertEquals(4, draft.satisfaction)
        assertEquals(Initiator.BOTH, draft.initiator)
        assertEquals(Protection.YES, draft.protection)
        assertEquals(2, draft.myOrgasmCount)
        assertEquals(3, draft.partnerOrgasmCount)
        assertEquals("备注", draft.notes)
        assertEquals(listOf("p1", "p2"), draft.partnerIds)
        assertEquals(listOf("st1"), draft.sexTypeIds)
        assertEquals(listOf("pos1"), draft.positionIds)
        assertEquals(listOf("toy1"), draft.toyIds)
        assertEquals(listOf("loc1"), draft.locationIds)
    }

    @Test
    fun toDraft_normalizesUnsetValuesForStorage() {
        val form = RecordEditor.newForm(100L).copy(
            icon = null,
            satisfaction = 0,
            notes = "",
        )

        val draft = RecordEditor.toDraft(form, id = null)

        assertNull(draft.id)
        assertNull(draft.icon)
        assertNull("0 星表示未评分，不写入", draft.satisfaction)
        assertNull("空备注不写入", draft.notes)
    }

    @Test
    fun toForm_readsDraftIntoFormDefaults() {
        val draft = RecordDraft(
            id = "rec",
            timestamp = 55L,
            icon = null,
            durationMinutes = 30,
            satisfaction = null,
            initiator = Initiator.PARTNER,
            protection = Protection.NO,
            myOrgasmCount = 1,
            partnerOrgasmCount = 2,
            notes = null,
            partnerIds = listOf("p1", "p2"),
            sexTypeIds = listOf("st1"),
            positionIds = listOf("pos1"),
            toyIds = listOf("toy1"),
            locationIds = listOf("loc1"),
        )

        val form = RecordEditor.toForm(draft)

        assertEquals(55L, form.timestamp)
        assertNull(form.icon)
        assertFalse("已存记录不算手动选图标", form.iconManual)
        assertEquals(30, form.durationMinutes)
        assertEquals(0, form.satisfaction)
        assertEquals(Initiator.PARTNER, form.initiator)
        assertEquals(Protection.NO, form.protection)
        assertEquals(1, form.myOrgasm)
        assertEquals(2, form.partnerOrgasm)
        assertEquals("", form.notes)
        assertEquals(linkedSetOf("p1", "p2"), form.partnerIds)
        assertEquals(linkedSetOf("st1"), form.sexTypeIds)
        assertEquals(linkedSetOf("pos1"), form.positionIds)
        assertEquals(linkedSetOf("toy1"), form.toyIds)
        assertEquals(linkedSetOf("loc1"), form.locationIds)
    }

    @Test
    fun formAndDraftRoundTripThroughTheEditor() {
        val draft = RecordDraft(
            id = "rec-1",
            timestamp = 1234L,
            icon = "🔥",
            durationMinutes = 30,
            satisfaction = 4,
            initiator = Initiator.ME,
            protection = Protection.YES,
            myOrgasmCount = 1,
            partnerOrgasmCount = 2,
            notes = "备注",
            partnerIds = listOf("p1", "p2"),
            sexTypeIds = listOf("st1"),
            positionIds = listOf("pos1"),
            toyIds = listOf("toy1"),
            locationIds = listOf("loc1"),
        )

        val saved = RecordEditor.toDraft(RecordEditor.toForm(draft), id = draft.id)
        assertEquals("draft → form → draft 不变", draft, saved)

        val edited = RecordEditor.newForm(999L).copy(
            icon = "🎉",
            iconManual = true,
            notes = "x",
            partnerIds = linkedSetOf("p1"),
        )
        val loaded = RecordEditor.toForm(RecordEditor.toDraft(edited, id = "rec-2"))
        assertEquals("form → draft → form 不保留手动图标标记", edited.copy(iconManual = false), loaded)
    }

    @Test
    fun previewIcon_usesRecordIconFirstThenSoloFallback() {
        val withIcon = RecordEditor.newForm(1L).copy(icon = "🎉", partnerIds = setOf("p1"))
        assertEquals("🎉", RecordEditor.previewIcon(withIcon))

        assertNull(
            "有伴侣且没图标时预览为空",
            RecordEditor.previewIcon(withIcon.copy(icon = null)),
        )
        assertEquals(
            "一个人且没图标时预览兜底 🖐️",
            "🖐️",
            RecordEditor.previewIcon(withIcon.copy(icon = null, partnerIds = emptySet())),
        )
    }

    @Test
    fun satisfactionRating_derivesStarIconOnlyWhenNoTypeIconMatches() {
        val form = RecordEditor.newForm(1L).copy(icon = null)

        assertEquals("🌟", RecordEditor.withSatisfaction(form, 5) { null }.icon)
        assertEquals("⭐", RecordEditor.withSatisfaction(form, 4) { null }.icon)
        assertEquals(
            "3 星不产生图标，保留原图标",
            "🔥",
            RecordEditor.withSatisfaction(form.copy(icon = "🔥"), 3) { null }.icon,
        )
    }

    @Test
    fun choosingMappedSexType_derivesTypeIconAndBeatsSatisfactionStar() {
        val names = mapOf("st_oral" to "口交", "st_other" to "其它")
        val form = RecordEditor.newForm(1L).copy(satisfaction = 5)

        val next = RecordEditor.withSexType(form, "st_oral") { names[it] }

        assertEquals("类型图标优先于星级", "👅", next.icon)
        assertTrue("st_oral" in next.sexTypeIds)

        val unmapped = RecordEditor.withSexType(form, "st_other") { names[it] }
        assertEquals("没有映射的类型退回星级", "🌟", unmapped.icon)
    }

    @Test
    fun typeIconPriority_followsSelectionOrder() {
        val names = mapOf("st_bdsm" to "BDSM", "st_oral" to "口交")
        val form = RecordEditor.newForm(1L).copy(
            icon = null,
            sexTypeIds = linkedSetOf("st_bdsm", "st_oral"),
        )

        assertEquals("⛓️", RecordEditor.withSatisfaction(form, 5) { names[it] }.icon)
        assertEquals("🖐️", RecordEditor.deriveAutoIcon(listOf("自慰"), 5))
        assertEquals("🖐️", RecordEditor.deriveAutoIcon(listOf("自慰"), 4))
        assertNull(RecordEditor.deriveAutoIcon(listOf("其它"), 3))
    }

    @Test
    fun unselectingMappedSexType_keepsCurrentIconWhenNothingElseDerives() {
        val names = mapOf("st_oral" to "口交")
        val selected = RecordEditor.withSexType(
            RecordEditor.newForm(1L).copy(icon = null),
            "st_oral",
        ) { names[it] }
        assertEquals("👅", selected.icon)

        val unselected = RecordEditor.withSexType(selected, "st_oral") { names[it] }

        assertTrue(unselected.sexTypeIds.isEmpty())
        assertEquals("没有其它可推导图标时保持原图标", "👅", unselected.icon)
    }

    @Test
    fun manualIcon_winsOverLaterSatisfactionOrTypeChanges() {
        val names = mapOf("st_oral" to "口交")
        val manual = RecordEditor.withIcon(RecordEditor.newForm(1L), "🎉")

        assertTrue(manual.iconManual)
        assertEquals("🎉", manual.icon)
        assertEquals("🎉", RecordEditor.withSatisfaction(manual, 5) { names[it] }.icon)
        val toggled = RecordEditor.withSexType(manual, "st_oral") { names[it] }
        assertEquals("🎉", toggled.icon)
        assertTrue("st_oral" in toggled.sexTypeIds)
    }

    @Test
    fun mergePartnerOptions_appendsGhostsFromLinksOnlyWhenParentIsGone() {
        val partners = listOf(
            PartnerOption("p1", "小明"),
            PartnerOption("p2", "小华", deleted = true),
            PartnerOption("p3", "小刚", archived = true),
        )
        val links = listOf(
            EditorLink(kind = "partner", id = "p1", label = "小明"),
            EditorLink(kind = "partner", id = "p_gone", label = "旧伴侣"),
            EditorLink(kind = "partner", id = "p_blank", label = "  "),
            EditorLink(kind = "sex_type", id = "st_gone", label = "旧类型"),
            EditorLink(kind = "partner", id = "p_gone2", label = "又一个旧伴侣"),
        )

        val merged = RecordEditor.mergePartnerOptions(partners, links)

        assertEquals(listOf("p1", "p2", "p3", "p_gone", "p_gone2"), merged.map { it.id })
        val ghost = merged.first { it.id == "p_gone" }
        assertEquals("旧伴侣", ghost.name)
        assertTrue(ghost.deleted)
        assertTrue(ghost.ghost)
        assertFalse(ghost.archived)
    }

    @Test
    fun mergePartnerOptions_keepsParentRowDataInsteadOfGhostingExistingRows() {
        val partners = listOf(
            PartnerOption("p2", "小华", deleted = true),
            PartnerOption("p3", "小刚", archived = true),
        )
        val links = listOf(
            EditorLink(kind = "partner", id = "p2", label = "旧名字"),
            EditorLink(kind = "partner", id = "p3", label = "旧名字"),
        )

        assertEquals(partners, RecordEditor.mergePartnerOptions(partners, links))
    }

    @Test
    fun mergeDictionaryOptions_appendsGhostsOnlyForTheRequestedKind() {
        val items = listOf(
            DictionaryOption("st1", "阴道性交"),
            DictionaryOption("st2", "旧类型", deleted = true),
        )
        val links = listOf(
            EditorLink(kind = "sex_type", id = "st1", label = "阴道性交"),
            EditorLink(kind = "sex_type", id = "st_gone", label = "幽灵类型"),
            EditorLink(kind = "sex_type", id = "st_blank", label = null),
            EditorLink(kind = "toy", id = "toy_gone", label = "幽灵玩具"),
        )

        val merged = RecordEditor.mergeDictionaryOptions(items, links, kind = "sex_type")

        assertEquals(listOf("st1", "st2", "st_gone"), merged.map { it.id })
        val ghost = merged.last()
        assertEquals("幽灵类型", ghost.name)
        assertTrue(ghost.deleted)
        assertTrue(ghost.ghost)
    }

    @Test
    fun visiblePartnerOptions_onlyShowsActiveOrSelectedHistory() {
        val options = listOf(
            PartnerOption("p1", "在用"),
            PartnerOption("p2", "已删", deleted = true),
            PartnerOption("p3", "已归档", archived = true),
            PartnerOption("p4", "幽灵", deleted = true, ghost = true),
        )

        assertEquals(listOf("p1"), RecordEditor.visiblePartnerOptions(options, selected = emptySet()).map { it.id })
        assertEquals(
            "编辑时已选中的已删 / 已归档 / 幽灵选项保留",
            listOf("p1", "p2", "p3", "p4"),
            RecordEditor.visiblePartnerOptions(options, selected = setOf("p2", "p3", "p4")).map { it.id },
        )
        assertEquals(
            listOf("p1", "p4"),
            RecordEditor.visiblePartnerOptions(options, selected = setOf("p4")).map { it.id },
        )
    }

    @Test
    fun visibleDictionaryOptions_onlyShowsActiveOrSelectedHistory() {
        val options = listOf(
            DictionaryOption("a", "在用"),
            DictionaryOption("b", "已删", deleted = true),
            DictionaryOption("c", "幽灵", deleted = true, ghost = true),
        )

        assertEquals(listOf("a"), RecordEditor.visibleDictionaryOptions(options, emptySet()).map { it.id })
        assertEquals(
            listOf("a", "b", "c"),
            RecordEditor.visibleDictionaryOptions(options, setOf("b", "c")).map { it.id },
        )
        assertEquals(
            listOf("a", "c"),
            RecordEditor.visibleDictionaryOptions(options, setOf("c")).map { it.id },
        )
    }

    @Test
    fun photoRoom_countsExistingAndPendingAgainstMaxPhotos() {
        assertEquals(3, RecordEditor.MAX_PHOTOS)
        assertEquals(3, RecordEditor.photoRoom(0, 0))
        assertEquals(1, RecordEditor.photoRoom(1, 1))
        assertEquals(0, RecordEditor.photoRoom(3, 0))
        assertEquals(0, RecordEditor.photoRoom(2, 3))
    }
}
