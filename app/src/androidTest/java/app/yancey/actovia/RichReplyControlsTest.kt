package app.yancey.actovia

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RichReplyControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun tableAndSuggestionsHideTransportDataAndWaitUntilComplete() {
        val current = mutableStateOf(true)
        val text = "A | B\n---|---\nLeft | Right\n\n```actovia-follow-ups\n" +
            """[{"type":"prompt","text":"Next question"}]""" + "\n```"
        val send = mutableListOf<String>()
        rule.setContent {
            ActoviaTheme {
                ChatTurn(Line("a", "assistant", text), rememberMarkdownRenderer(), current.value, true,
                    {}, null, null, respond = { send.add(it) })
            }
        }
        rule.onNodeWithText("Right").assertIsDisplayed()
        rule.onNodeWithText("Next question").assertDoesNotExist()
        rule.onNodeWithText("actovia-follow-ups", substring = true).assertDoesNotExist()
        rule.runOnIdle { current.value = false }
        rule.onNodeWithText("Next question").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(listOf("Next question"), send) }
    }

    @Test fun questionnaireReportsTheOriginalRunAndSelectedOption() {
        val part = ReplyPart.Code("actovia-ask",
            """{"title":"Trip","questions":[{"id":"q","type":"single","text":"Where?","options":["Tokyo","Osaka"]}],"submit":"Go"}""", true)
        var response = ""
        rule.setContent {
            ActoviaTheme {
                InteractivePart(part, rememberMarkdownRenderer(), "run-a") { response = it }
            }
        }
        rule.onNodeWithText("Go").assertIsNotEnabled()
        rule.onNodeWithText("Tokyo").performClick()
        rule.onNodeWithText("Osaka").performClick()
        rule.onNodeWithText("Go").performClick()
        rule.runOnIdle {
            assertTrue("run-a" in response)
            assertEquals("**Where?** Osaka", readableAnswer(response))
        }
    }
}
