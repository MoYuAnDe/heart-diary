package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CommunityMemberNamesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reversedProfilesKeepTheirOwnRoleNames() {
        val people = JSONArray().put(JSONObject().put("role", "ping").put("name", "云朵"))
            .put(JSONObject().put("role", "peng").put("name", "小禾"))
        compose.setContent {
            CompositionLocalProvider(LocalSitesProfiles provides people) {
                Column {
                    Text("first: " + sitesFeatureRoleName("peng"))
                    Text("second: " + sitesAuthorName("ping"))
                }
            }
        }
        compose.onNodeWithText("first: 小禾").assertExists()
        compose.onNodeWithText("second: 云朵").assertExists()
    }

    @Test fun sparseProfilesNeverBorrowTheOtherMembersName() {
        val people = JSONArray().put(JSONObject().put("role", "ping").put("name", "云朵"))
        compose.setContent {
            CompositionLocalProvider(LocalSitesProfiles provides people) {
                Column {
                    Text("first: " + sitesFeatureRoleName("peng"))
                    Text("second: " + sitesFeatureRoleName("ping"))
                }
            }
        }
        compose.onNodeWithText("first: 成员一").assertExists()
        compose.onNodeWithText("second: 云朵").assertExists()
    }
}
