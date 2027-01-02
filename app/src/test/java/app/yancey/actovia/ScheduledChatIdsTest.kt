package app.yancey.actovia

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledChatIdsTest {
    @Test
    fun includesChatAssociationsAcrossBothSchedules() {
        val upcoming = JSONArray("""[{"conversationId":"c1"},{"conversationId":null}]""")
        val recurring = JSONArray("""[{"conversationId":"c1"},{"conversationId":"c2"},{"title":"unlinked"}]""")

        assertEquals(setOf("c1", "c2"), scheduledChatIds(upcoming, recurring))
    }
}
