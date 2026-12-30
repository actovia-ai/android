package app.yancey.actovia

import android.text.SpannableString
import android.text.Spanned
import android.text.style.LineHeightSpan
import android.text.style.URLSpan
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatTurnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun replyActionsFollowTheMessageAndWaitForCompletion() {
        val streaming = mutableStateOf(true)
        var retries = 0
        val reply = Line("reply", "assistant", "中文消息\n\n**Hello from Actovia!**")
        compose.setContent {
            ActoviaTheme {
                val renderer = rememberMarkdownRenderer()
                LazyColumn(reverseLayout = true) {
                    item {
                        ChatTurn(reply, renderer, streaming.value, showAuthor = true, expand = {},
                            retry = if (streaming.value) null else ({ retries++ }), choose = null)
                    }
                }
            }
        }
        val copy = compose.onNodeWithContentDescription(compose.activity.getString(R.string.copy_reply))
        val retry = compose.onNodeWithContentDescription(compose.activity.getString(R.string.regenerate))
        copy.assertDoesNotExist()
        retry.assertDoesNotExist()
        compose.runOnIdle { streaming.value = false }
        val author = compose.onNodeWithText("Actovia").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(copy.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top > author.bottom)
        assertTrue(retry.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top > author.bottom)
        retry.performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test fun paragraphSpacingPreservesTextAndLinkTargets() {
        val source = SpannableString("A\n\nActovia\nB")
        val link = URLSpan("https://example.com")
        source.setSpan(link, 3, 10, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val result = spacedMarkdown(source, 10)
        assertEquals(source.toString(), result.toString())
        assertEquals(3, result.getSpanStart(link))
        assertEquals(10, result.getSpanEnd(link))
        val spacing = result.getSpans(0, result.length, LineHeightSpan::class.java).single()
        assertEquals(2, result.getSpanStart(spacing))
        assertEquals(3, result.getSpanEnd(spacing))
    }
}
