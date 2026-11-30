package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.data.StoryReading
import cn.heartdiary.m1.lab.data.CoupleForm
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class SitesActivityPresentationTest {
    @Test fun emptyUnsubmittedNicknameCannotStrandAnAlreadyFrozenAvatarRetry() {
        val pending=CoupleForm(target="peng",name="",publishedName="已保存的名字",frozen="{}",phase="PENDING",savePart="avatar")
        assertTrue(profilePrimaryActionEnabled(pending))
        assertFalse(profilePrimaryActionEnabled(pending.copy(frozen=null,phase="EDIT")))
        assertFalse(profilePrimaryActionEnabled(pending.copy(phase="SENDING")))
        assertFalse(profilePrimaryActionEnabled(pending.copy(leaving=true)))
    }
    @Test fun questionCopyUsesTheEventBusinessDayRatherThanTheDayItIsRead() {
        val row=JSONObject().put("type","question_answered").put("createdAt","2026-11-17T16:01:00Z")
            .put("metadata",JSONObject().put("date","2026-11-18"))
        assertEquals("测试伙伴已经回答了今天的问题。",activityTitle(row,"测试伙伴"))
        row.getJSONObject("metadata").put("date","2026-11-17")
        assertEquals("测试伙伴补答了一道以前的问题。",activityTitle(row,"测试伙伴"))
        row.getJSONObject("metadata").put("date","unknown")
        assertEquals("测试伙伴留下了问题的答案。",activityTitle(row,"测试伙伴"))
    }

    @Test fun relativeTimeIsBoundedAndUsesShanghaiDateForOlderItems() {
        val now=Instant.parse("2026-11-18T01:00:00Z")
        assertEquals("刚刚",activityWhen("2026-11-18T01:01:00Z",now))
        assertEquals("2 分钟前",activityWhen("2026-11-18T00:58:00Z",now))
        assertEquals("1 小时前",activityWhen("2026-11-18T00:00:00Z",now))
        assertEquals("11月16日",activityWhen("2026-11-16T15:59:00Z",now))
        assertEquals("时间未记载",activityWhen("bad-date",now))
    }

    @Test fun onlyTheDirectNotificationTargetUsesItsActivitySurface() {
        val origin=listOf(Screen.HOME to StoryReading(),Screen.NOTIFICATIONS to StoryReading())
        assertTrue(sitesNotificationTarget(Screen.DETAIL,origin))
        assertTrue(sitesNotificationTarget(Screen.QUESTION_DAY,origin))
        assertFalse(sitesNotificationTarget(Screen.EDITOR,origin))
        assertFalse(sitesNotificationTarget(Screen.DETAIL,listOf(Screen.STORIES to StoryReading())))
        assertFalse(sitesNotificationTarget(Screen.HOME,origin))
    }
}
