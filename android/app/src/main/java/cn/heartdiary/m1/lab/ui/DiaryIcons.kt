package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.heartdiary.m1.lab.R

private data class IconArt(val mono: Int, val duo: Int)

// Sites-facing icons use the supplied Lucide geometry (res/raw/lucide_license.txt).
// Remaining Scheme A art keeps its original mono/duo resources.
private val icons = mapOf(
    "sites-home" to IconArt(R.drawable.ic_sites_home, R.drawable.ic_sites_home),
    "sites-book" to IconArt(R.drawable.ic_sites_book, R.drawable.ic_sites_book),
    "sites-calendar" to IconArt(R.drawable.ic_sites_calendar, R.drawable.ic_sites_calendar),
    "sites-users" to IconArt(R.drawable.ic_sites_users, R.drawable.ic_sites_users),
    "settings" to IconArt(R.drawable.ic_sites_settings, R.drawable.ic_sites_settings),
    "mail" to IconArt(R.drawable.ic_sites_mail, R.drawable.ic_sites_mail),
    "home" to IconArt(R.drawable.ic_hd_home, R.drawable.ic_hd_home_duo),
    "book" to IconArt(R.drawable.ic_hd_book, R.drawable.ic_hd_book_duo),
    "people" to IconArt(R.drawable.ic_hd_people, R.drawable.ic_hd_people_duo),
    "bell" to IconArt(R.drawable.ic_sites_bell, R.drawable.ic_sites_bell),
    "location" to IconArt(R.drawable.ic_hd_location_nav, R.drawable.ic_hd_location_nav),
    "pen" to IconArt(R.drawable.ic_sites_feather, R.drawable.ic_sites_feather),
    "mood" to IconArt(R.drawable.ic_hd_mood, R.drawable.ic_hd_mood_duo),
    "image" to IconArt(R.drawable.ic_hd_image, R.drawable.ic_hd_image_duo),
    "image-plus" to IconArt(R.drawable.ic_sites_image_plus, R.drawable.ic_sites_image_plus),
    "pencil" to IconArt(R.drawable.ic_sites_pencil, R.drawable.ic_sites_pencil),
    "message" to IconArt(R.drawable.ic_sites_message, R.drawable.ic_sites_message),
    "question" to IconArt(R.drawable.ic_hd_question, R.drawable.ic_hd_question_duo),
    "star" to IconArt(R.drawable.ic_hd_star, R.drawable.ic_hd_star_duo),
    "calendar" to IconArt(R.drawable.ic_sites_calendar_days, R.drawable.ic_sites_calendar_days),
    "history" to IconArt(R.drawable.ic_hd_history, R.drawable.ic_hd_history_duo),
    "draft" to IconArt(R.drawable.ic_hd_draft, R.drawable.ic_hd_draft_duo),
    "trash" to IconArt(R.drawable.ic_sites_trash_2, R.drawable.ic_sites_trash_2),
    "alert" to IconArt(R.drawable.ic_hd_alert, R.drawable.ic_hd_alert_duo),
    "lock" to IconArt(R.drawable.ic_hd_lock, R.drawable.ic_hd_lock_duo),
    "eye" to IconArt(R.drawable.ic_hd_eye, R.drawable.ic_hd_eye_duo),
    "logout" to IconArt(R.drawable.ic_hd_logout, R.drawable.ic_hd_logout_duo),
    "search" to IconArt(R.drawable.ic_hd_search, R.drawable.ic_hd_search_duo),
    "filter" to IconArt(R.drawable.ic_hd_filter, R.drawable.ic_hd_filter_duo),
    "refresh" to IconArt(R.drawable.ic_hd_refresh, R.drawable.ic_hd_refresh_duo),
    "check" to IconArt(R.drawable.ic_sites_check, R.drawable.ic_sites_check),
    "keyboard" to IconArt(R.drawable.ic_hd_keyboard, R.drawable.ic_hd_keyboard_duo),
    "back" to IconArt(R.drawable.ic_sites_arrow_left, R.drawable.ic_sites_arrow_left),
    "next" to IconArt(R.drawable.ic_sites_chevron_right, R.drawable.ic_sites_chevron_right),
    "up" to IconArt(R.drawable.ic_sites_chevron_up, R.drawable.ic_sites_chevron_up),
    "down" to IconArt(R.drawable.ic_sites_chevron_down, R.drawable.ic_sites_chevron_down),
    "close" to IconArt(R.drawable.ic_sites_x, R.drawable.ic_sites_x),
    "plus" to IconArt(R.drawable.ic_sites_plus, R.drawable.ic_sites_plus),
    "more" to IconArt(R.drawable.ic_hd_more, R.drawable.ic_hd_more_duo),
    "calendar-field" to IconArt(R.drawable.ic_sites_calendar_days, R.drawable.ic_sites_calendar_days),
    "clock-field" to IconArt(R.drawable.ic_sites_clock, R.drawable.ic_sites_clock),
    "couple-heart" to IconArt(R.drawable.ic_sites_heart, R.drawable.ic_sites_heart),
)

@Composable
internal fun DiaryIcon(
    name: String,
    description: String? = null,
    tint: Color = LocalContentColor.current,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    size: Dp = 22.dp,
    duotone: Boolean = false,
) {
    val art = icons[name] ?: icons.getValue("more")
    val useDuo = duotone || (name == "star" && filled)
    Icon(
        painter = painterResource(if (useDuo) art.duo else art.mono),
        contentDescription = description,
        modifier = modifier.size(size),
        tint = if (useDuo) Color.Unspecified else tint,
    )
}
