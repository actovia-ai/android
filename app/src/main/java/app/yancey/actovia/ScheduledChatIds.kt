package app.yancey.actovia

import org.json.JSONArray

internal fun scheduledChatIds(upcoming: JSONArray, recurring: JSONArray): Set<String> =
    (upcoming.objects() + recurring.objects()).mapNotNull { it.string("conversationId") }.toSet()
