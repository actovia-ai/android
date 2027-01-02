package app.yancey.actovia

import android.text.SpannableString
import android.graphics.Bitmap
import android.text.Spanned
import android.text.style.LineHeightSpan
import android.text.style.URLSpan
import android.view.ViewGroup
import android.widget.TextView
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.view.descendants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger

class ChatTurnTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun iconsShareInflightRequestsAndCacheFailures() = runBlocking {
        val requests = AtomicInteger()
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val icons = SiteIcons { url ->
            requests.incrementAndGet()
            bitmap.takeIf { url.queryParameter("url") == "https://example.com" ||
                url.queryParameter("domain") == "other.example.com" }
        }
        val results = List(6) { async { icons.load("example.com") } }.awaitAll()
        assertTrue(results.all { it === bitmap })
        assertEquals(bitmap, icons.cached("example.com"))
        assertEquals(1, requests.get())
        assertEquals(bitmap, icons.load("other.example.com"))
        assertEquals(3, requests.get())
        repeat(2) { assertEquals(null, icons.load("offline.example.com")) }
        assertEquals(5, requests.get())
    }

    @Test fun codeGrammarsRunOnAndroidAndKeepTheSourceIntact() {
        for ((language, code) in mapOf("kt" to "val a = 1", "sh" to "echo 'hello'",
            "js" to "const a = 1", "python" to "print('你好')", "json" to """{"key":true}""")) {
            val result = highlightCode(code, language, true)
            assertEquals(code, result.text)
            assertTrue(language, result.spanStyles.isNotEmpty())
        }
    }

    @Test fun generatedImageAppearsOutsideTheDisclosureAndCanOpenFullScreen() {
        val api = Transport(Computer(listOf("127.0.0.1"), 1, "", "Fixture", "fixture"))
        val frame = GeneratedImage("chat", "one.png", 1f)
        val path = requireNotNull(frame.path())
        val result = ToolResult("call", false, null, "details", emptyList(), null, images = listOf(frame))
        try {
            val bytes = compose.activity.resources.openRawResource(R.drawable.actovia).use { it.readBytes() }
            runBlocking {
                val first = api.pictureCache.get(path) { bytes }
                assertTrue(first === api.pictureCache.get(path) { error("downloaded twice") })
            }
            compose.setContent {
                ActoviaTheme { ToolCard("image_generation", null, result, null, api, "chat") }
            }
            compose.onNodeWithText("details").assertDoesNotExist()
            compose.onNodeWithContentDescription(compose.activity.getString(R.string.generated_image))
                .assertIsDisplayed().performClick()
            compose.onNodeWithContentDescription(compose.activity.getString(R.string.preview_close))
                .assertIsDisplayed().performClick()
        } finally {
            api.close()
        }
    }

    @Test fun attachmentStripSurvivesHistoryTruncationAndKeepsTheCaption() {
        val api = Transport(Computer(listOf("127.0.0.1"), 1, "", "Fixture", "fixture"))
        val line = Line("msg", "user", "两张附件", truncated = true, pictures = listOf(null, null))
        try {
            val bytes = compose.activity.resources.openRawResource(R.drawable.actovia).use { it.readBytes() }
            runBlocking {
                repeat(2) { api.pictureCache.get("chat/chat/messages/msg#$it") { bytes } }
            }
            compose.setContent {
                ActoviaTheme {
                    TurnContent(listOf(line).transcript().single(), rememberMarkdownRenderer(), false, true,
                        {}, null, null, api = api, chat = "chat")
                }
            }
            compose.onNodeWithText("两张附件").assertIsDisplayed()
            compose.onAllNodesWithText(compose.activity.getString(R.string.full_message)).assertCountEquals(0)
            compose.onAllNodesWithContentDescription(compose.activity.getString(R.string.attached)).assertCountEquals(2)
        } finally {
            api.close()
        }
    }

    @Test fun tappingCitationOpensItsNumberInTheSourcesPanel() {
        val source = SourceLink("Device list", "example.test", "https://example.test/devices", 8, "Android")
        val other = SourceLink("OS", "os.test", "https://os.test/", 9)
        val turn = listOf(Line("r", "assistant", "Devices【8-source】【8,9-source】."))
            .transcript(listOf(source, other)).single()
        var panel: TurnPanel? = null
        compose.setContent {
            ActoviaTheme {
                TurnContent(turn, rememberMarkdownRenderer(), false, true, {}, null, null, open = { panel = it })
            }
        }
        fun body() = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            .descendants.filterIsInstance<TextView>().firstOrNull { it.text.toString() == "DevicesAndroid +1." && it.layout != null }
        compose.waitUntil(5000) { compose.runOnUiThread { body() != null } }
        compose.runOnIdle {
            val view = requireNotNull(body())
            val text = view.text as Spanned
            val badge = text.getSpans(0, text.length, CitationBadge::class.java).single()
            assertEquals("example.test", badge.host)
            val left = view.layout.getPrimaryHorizontal(text.getSpanStart(badge))
            val right = view.layout.getPrimaryHorizontal(text.getSpanEnd(badge))
            val x = (left + right) / 2 + view.totalPaddingLeft
            val y = view.layout.getLineBottom(0) / 2f + view.totalPaddingTop
            val time = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val tap = MotionEvent.obtain(time, time, action, x, y, 0)
                view.dispatchTouchEvent(tap)
                tap.recycle()
            }
        }
        compose.runOnIdle { assertEquals(TurnPanel(turn.id, sources = true, sourceNumber = 1), panel) }
    }

    @Test fun replyActionsFollowTheMessageAndWaitForCompletion() {
        val streaming = mutableStateOf(true)
        var retries = 0
        val reply = Line("reply", "assistant", "中文消息\n\n**Hello from Actovia!**")
        compose.setContent {
            ActoviaTheme {
                val renderer = rememberMarkdownRenderer()
                LazyColumn(reverseLayout = true) {
                    item {
                        TurnContent(listOf(reply).transcript().single(), renderer, streaming.value, showAuthor = true, expand = {},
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
