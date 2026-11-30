package cn.heartdiary.m1.lab.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.Composable
import org.json.JSONArray
import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading

/** The acknowledged couple profile snapshot belonging to the current authenticated scope. */
internal val LocalSitesProfiles = staticCompositionLocalOf<JSONArray?> { null }
internal val LocalSitesNotificationTarget = staticCompositionLocalOf { false }
internal val LocalSitesParentTab = staticCompositionLocalOf { SitesTab.OURS }
/** Pixels of the single actual source page; never a second interactive page tree. */
internal val LocalSitesBackdrop = staticCompositionLocalOf<@Composable () -> Unit> { {} }
internal val LocalSitesNewEntry = staticCompositionLocalOf<((String?) -> Unit)?> { null }

internal fun sitesOverlayRoute(screen:Screen,filter:String="",origins:List<Pair<Screen,StoryReading>> = emptyList()):Boolean =
    screen in setOf(Screen.EDITOR,Screen.NOTIFICATIONS,Screen.DETAIL,Screen.NOTES,Screen.NOTE_EDITOR,
        Screen.EVENT_EDITOR,Screen.QUESTION_DAY,Screen.SUGGESTION_EDITOR,Screen.ALBUM_EDITOR) ||
        screen==Screen.MOODS&&filter !in setOf("history","maintenance","draft") ||
        screen==Screen.ALBUM_DETAIL&&filter=="delete" || sitesNotificationTarget(screen,origins)

internal fun sitesNotificationTarget(screen:Screen,origins:List<Pair<Screen,StoryReading>>):Boolean =
    screen in setOf(Screen.DETAIL,Screen.NOTE_EDITOR,Screen.QUESTION_DAY,Screen.SUGGESTION_EDITOR) &&
        origins.lastOrNull()?.first == Screen.NOTIFICATIONS
