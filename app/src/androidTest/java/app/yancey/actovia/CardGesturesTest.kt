package app.yancey.actovia

import android.graphics.PointF
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class CardGesturesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val drawer = DrawerState(DrawerValue.Closed)
    private val list = LazyListState()

    // Send real touch events through the whole Activity, including the drawer and
    // scrolling list. Dispatching straight to the WebView skips both gesture owners.
    private fun swipe(from: PointF, to: PointF) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val start = SystemClock.uptimeMillis()
        for (i in 0..16) {
            val action = when (i) {
                0 -> MotionEvent.ACTION_DOWN
                16 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                from.x + (to.x - from.x) * i / 16, from.y + (to.y - from.y) * i / 16, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
            SystemClock.sleep(18)
        }
        rule.waitForIdle()
    }

    private fun element(selector: String, extra: String): JSONArray {
        val result = AtomicReference<JSONArray>()
        rule.waitUntil(15000) {
            rule.runOnUiThread {
                val web = rule.activity.findViewById<ViewGroup>(android.R.id.content)
                    .descendants.filterIsInstance<WebView>().firstOrNull() ?: return@runOnUiThread
                val pos = IntArray(2)
                web.getLocationOnScreen(pos)
                web.evaluateJavascript("""
                    (() => {
                      if (!window.rendered) return null
                      const node = document.querySelector('$selector')
                      if (!node) return null
                      const box = node.getBoundingClientRect()
                      return [${pos[0]} + box.left * devicePixelRatio,
                          ${pos[1]} + (box.top + box.height / 2) * devicePixelRatio,
                          box.width * devicePixelRatio, $extra]
                    })()
                """.trimIndent()) { if (it.startsWith("[")) result.set(JSONArray(it)) }
            }
            result.get() != null
        }
        return result.get()
    }

    private fun slider() = element("input[type=range]", "node.valueAsNumber")

    @Test fun cardLinksGroupCitationsAndOpenTheCorrectPage() {
        val card = ReplyPart.Code("actovia-ui", """
            <UI version="9"><Card title="全球档期">
              <Row><Icon name="CheckmarkCircle02Icon"/><Text text="正式公布。【2,9,19-source】"/></Row>
            </Card></UI>
        """.trimIndent(), true)
        var opened = 0
        val sources = (1..4).map { SourceLink("Page $it", "site$it.example.com", "https://site$it.example.com") }
        val citations = Citations(mapOf(2 to 2, 9 to 3, 19 to 4), sources) { opened = it }
        val icons = SiteIcons { android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888) }
        rule.setContent {
            ActoviaTheme {
                CompositionLocalProvider(LocalCitations provides citations, LocalSiteIcons provides icons) {
                    Box(Modifier.safeDrawingPadding().padding(16.dp)) { MarkupCard(card) }
                }
            }
        }
        val box = element("a.citation i.loaded", "node.parentElement.textContent, document.body.textContent, window.cardSources()")
        assertEquals("site2.example.com+2", box.getString(3))
        assertFalse(box.getString(4).contains("-source】"))
        assertEquals("[2]", box.getJSONArray(5).toString())
        val x = (box.getDouble(0) + box.getDouble(2) / 2).toFloat()
        val y = box.getDouble(1).toFloat()
        val device = InstrumentationRegistry.getInstrumentation()
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { device.sendPointerSync(event) } finally { event.recycle() }
        }
        rule.waitUntil(3000) { rule.runOnUiThread { opened == 2 } }
    }

    @Test fun sliderOwnsHorizontalDragButStillAllowsChatScrollAndDrawerOutside() {
        val card = ReplyPart.Code("actovia-ui", """
            <UI version="9"><Card title="计划">
              <Slider label="计划持有时间" min="0" max="10" step="1" default="0" bind="years" suffix=" 年"/>
              <Metric label="成本" value="years*700" format="currency" currency="CNY"/>
            </Card></UI>
        """.trimIndent(), true)
        rule.setContent {
            ActoviaTheme {
                ModalNavigationDrawer(drawerState = drawer, drawerContent = {
                    ModalDrawerSheet { Text("Sidebar") }
                }) {
                    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), state = list) {
                        item {
                            Column(Modifier.padding(horizontal = 18.dp)) {
                                Spacer(Modifier.height(56.dp))
                                MarkupCard(card)
                                Spacer(Modifier.height(1200.dp))
                            }
                        }
                    }
                }
            }
        }
        val box = slider()
        val x = box.getDouble(0).toFloat()
        val y = box.getDouble(1).toFloat()
        val width = box.getDouble(2).toFloat()
        fun point(fraction: Float) = PointF(x + width * fraction, y)
        swipe(point(.024f), point(.50f))
        assertTrue("Left thumb drag opened drawer", drawer.isClosed)
        assertTrue("Left thumb drag failed", slider().getInt(3) in 4..6)
        swipe(point(.50f), point(.90f))
        assertTrue("Center thumb drag opened drawer", drawer.isClosed)
        assertTrue("Center thumb drag failed", slider().getInt(3) >= 8)
        swipe(point(.9f), point(.1f))
        assertTrue("Reverse thumb drag failed", slider().getInt(3) <= 2)
        swipe(PointF(x + width * .4f, y + width * .16f), PointF(x + width * .4f, y - width * .15f))
        assertTrue("Vertical drag over card did not scroll chat", list.firstVisibleItemScrollOffset > 0)
        val outside = y + width * .4f
        swipe(PointF(x, outside), PointF(x + width * .9f, outside))
        assertTrue("Drawer no longer opens on chat background", drawer.isOpen)
    }
}
