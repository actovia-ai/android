package app.yancey.actovia

import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.descendants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class RichReplyControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun sixCallsLeaveOneSummaryAndOneSourceAction() {
        val source = SourceLink("Device list", "example.test", "https://example.test/devices")
        val results = List(6) { i ->
            Line("result$i", "toolResult", "", "run", tool = if (i < 4) "web_search" else "web_fetch",
                result = ToolResult("$i", false, "Query $i", "Found $i", listOf(source), null))
        }
        val turn = (results + Line("reply", "assistant", "Done", "run", durationMs = 12000)).transcript().single()
        var opened: TurnPanel? = null
        rule.setContent {
            ActoviaTheme {
                TurnContent(turn, rememberMarkdownRenderer(), false, true, {}, null, null, open = { opened = it })
            }
        }
        rule.onNodeWithText("Query 0").assertDoesNotExist()
        rule.onNodeWithText("Device list").assertDoesNotExist()
        val count = rule.activity.resources.getQuantityString(R.plurals.turn_steps, 6, 6)
        rule.onNodeWithText(count, substring = true).assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(TurnPanel(turn.id), opened) }
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.turn_sources)).performClick()
        rule.runOnIdle { assertEquals(TurnPanel(turn.id, sources = true), opened) }
    }

    @Test fun v9GridLoadsPackagedIconsAndKeepsCurrencyWithItsLabel() {
        val card = ReplyPart.Code("actovia-ui", """
            <UI version="9">
              <Card title="你的双机组合">
                <Grid columns="2">
                  <Stack gap="small"><Icon name="SmartPhone01Icon" size="large"/><Heading text="iPhone 15 Pro Max"/></Stack>
                  <Stack gap="small"><Icon name="AndroidIcon" size="large"/><Heading text="Google Pixel"/></Stack>
                </Grid>
                <Row><Icon name="ComputerIcon"/><Text text="Mac mini M4"/></Row>
                <Row>
                  <Metric label="估算综合成本" value="5646" format="currency" currency="CNY"/>
                  <Metric label="剩余金额" value="751" format="currency" currency="CNY"/>
                </Row>
              </Card>
            </UI>
        """.trimIndent(), true)
        rule.setContent {
            ActoviaTheme {
                Box(Modifier.requiredWidth(336.dp)) {
                    InteractivePart(card, rememberMarkdownRenderer(), "run", null)
                }
            }
        }
        val result = AtomicReference<String>()
        rule.waitUntil(timeoutMillis = 15000) {
            rule.runOnUiThread {
                val root = rule.activity.findViewById<ViewGroup>(android.R.id.content)
                root.descendants.filterIsInstance<WebView>().firstOrNull()?.evaluateJavascript("""
                    (() => {
                      if (!window.rendered) return null
                      const columns = document.querySelectorAll('.grid > section')
                      const icons = [...document.querySelectorAll('svg.glyph')]
                      const metrics = [...document.querySelectorAll('.stat')]
                      return [
                        columns.length === 2 && columns[0].offsetTop === columns[1].offsetTop,
                        icons.length === 3 && icons.every(icon => icon.querySelector('path')),
                        metrics.length === 2 && metrics.every(el =>
                          el.querySelector('small').offsetHeight <= 23 &&
                          el.querySelector('output').offsetTop > el.querySelector('small').offsetTop &&
                          el.scrollWidth <= el.clientWidth + 1),
                        document.documentElement.scrollWidth <= window.innerWidth
                      ]
                    })()
                """.trimIndent()) { if (it != "null") result.set(it) }
            }
            result.get() != null
        }
        assertEquals("[true,true,true,true]", result.get())
    }

    @Test fun unfinishedUiKeepsSourceBehindExplicitAction() {
        val part = ReplyPart.Code("actovia-ui", "<UI", false)
        rule.setContent { ActoviaTheme { InteractivePart(part, rememberMarkdownRenderer(), "run", null) } }
        rule.onNodeWithText(part.text).assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.ui_show_code)).performClick()
        rule.onNodeWithText(part.text).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.ui_hide_code)).performClick()
        rule.onNodeWithText(part.text).assertDoesNotExist()
    }

    @Test fun tableAndSuggestionsHideTransportDataAndWaitUntilComplete() {
        val current = mutableStateOf(true)
        val text = "A | B\n---|---\nLeft | Right\n\n```actovia-follow-ups\n" +
            """[{"type":"prompt","text":"Next question"}]""" + "\n```"
        val send = mutableListOf<String>()
        rule.setContent {
            ActoviaTheme {
                TurnContent(listOf(Line("a", "assistant", text)).transcript().single(), rememberMarkdownRenderer(), current.value, true,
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
