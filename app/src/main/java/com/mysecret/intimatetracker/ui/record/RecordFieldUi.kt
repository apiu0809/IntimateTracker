package com.mysecret.intimatetracker.ui.record

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.PeopleAlt
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.mysecret.intimatetracker.R
import com.mysecret.intimatetracker.domain.FormField

/**
 * 字段的中文标签与卡片图标：表单卡片、简化输入、详情页共用这一份映射。
 *
 * 字段顺序与标识由 `domain/RecordEditor.kt` 的 `FormField` 定义；这里按枚举穷举，新增字段时编译器会强制补齐。
 */
@get:StringRes
val FormField.labelRes: Int
    get() = when (this) {
        FormField.ICON -> R.string.record_icon
        FormField.PHOTO -> R.string.record_photo
        FormField.PARTNER -> R.string.partner_title
        FormField.INITIATOR -> R.string.record_initiator
        FormField.DURATION -> R.string.record_duration
        FormField.SATISFACTION -> R.string.record_satisfaction
        FormField.SEX_TYPE -> R.string.record_type
        FormField.TOY -> R.string.dict_toy
        FormField.LOCATION -> R.string.dict_location
        FormField.POSITION -> R.string.dict_position
        FormField.PROTECTION -> R.string.record_protection
        FormField.MY_ORGASM -> R.string.record_my_orgasm
        FormField.PARTNER_ORGASM -> R.string.record_partner_orgasm
        FormField.NOTES -> R.string.record_notes
    }

val FormField.icon: ImageVector
    get() = when (this) {
        FormField.ICON -> Icons.Outlined.Mood
        FormField.PHOTO -> Icons.Outlined.Image
        FormField.PARTNER -> Icons.Outlined.PeopleAlt
        FormField.INITIATOR -> Icons.Outlined.MeetingRoom
        FormField.DURATION -> Icons.Outlined.Schedule
        FormField.SATISFACTION -> Icons.Outlined.StarBorder
        FormField.SEX_TYPE -> Icons.Outlined.SwapHoriz
        FormField.TOY -> Icons.Outlined.Category
        FormField.LOCATION -> Icons.Outlined.LocationOn
        FormField.POSITION -> Icons.Outlined.Accessibility
        FormField.PROTECTION -> Icons.Outlined.Shield
        FormField.MY_ORGASM -> Icons.Outlined.FavoriteBorder
        FormField.PARTNER_ORGASM -> Icons.Outlined.FavoriteBorder
        FormField.NOTES -> Icons.Outlined.Menu
    }

/** 字段标签（取字符串资源）。 */
@Composable
fun FormField.title(): String = stringResource(labelRes)
