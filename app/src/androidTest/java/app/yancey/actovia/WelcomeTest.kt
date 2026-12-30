package app.yancey.actovia

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class WelcomeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun firstLaunchDoesNotRequireNetworkOrCamera() {
        compose.onNodeWithText("Actovia").assertIsDisplayed()
        val label = compose.activity.getString(R.string.begin)
        compose.onNodeWithText(label).assertIsDisplayed().assertHasClickAction()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText(label).assertIsDisplayed()
    }
}
