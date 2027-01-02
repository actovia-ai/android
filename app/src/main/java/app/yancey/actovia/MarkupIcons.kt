package app.yancey.actovia

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.SoftReference

// Keep the full catalog outside the WebView. Only send shapes for icons in this
// document, and never resolve a model-provided name to a URL or file path.
internal class MarkupIcons private constructor(private val data: String) {
    private val start = data.indexOf('\n') + 1
    private val names = JSONObject(data.substring(0, start)).getJSONObject("names")
    private val normalized = names.keys().asSequence().sorted().associateBy { normalize(it) }

    private fun normalize(name: String) = name.lowercase().replace("-", "").replace("_", "")

    private fun shapes(name: String): JSONArray? {
        val key = normalize(name)
        val exact = aliases[name] ?: name.takeIf(names::has) ?: normalized[key] ?: normalized[key + "icon"]
        val span = names.optJSONArray(exact ?: "CircleIcon") ?: return null
        val offset = start + span.getInt(0)
        return JSONArray(data.substring(offset, offset + span.getInt(1)))
    }

    companion object {
        private val aliases = mapOf(
            "plane" to "AirplaneIcon", "train" to "Train01Icon", "hotel" to "HotelIcon",
            "map-pin" to "Location01Icon", "calendar" to "Calendar03Icon", "clock" to "Clock01Icon",
            "globe" to "Globe02Icon", "check" to "CheckmarkCircle02Icon", "alert" to "Alert02Icon",
            "info" to "InformationCircleIcon", "arrow-left" to "ArrowLeft01Icon", "arrow-right" to "ArrowRight01Icon",
            "external-link" to "ArrowUpRight01Icon", "download" to "Download01Icon", "link" to "Link01Icon",
            "mail" to "Mail01Icon", "database" to "Database01Icon", "chart" to "ChartBarLineIcon",
            "code" to "CodeIcon", "book" to "BookOpen01Icon", "wallet" to "Wallet01Icon", "user" to "UserIcon"
        )
        private val icon = Regex("""<Icon\s[^<>]*?\bname\s*=\s*"([A-Za-z0-9_-]{1,80})"""")
        private var cache = SoftReference<MarkupIcons>(null)

        @Synchronized private fun catalog(assets: AssetManager): MarkupIcons =
            // Android's asset merger inflates .gz inputs and strips the suffix inside the APK.
            cache.get() ?: assets.open("icons.catalog").bufferedReader().use {
                MarkupIcons(it.readText())
            }.also { cache = SoftReference(it) }

        fun forMarkup(assets: AssetManager, markup: String): String {
            if (!markup.contains("<Icon")) return "{}"
            val names = icon.findAll(markup).map { it.groupValues[1] }.distinct().take(128)
            val shapes = JSONObject()
            val icons = catalog(assets)
            for (name in names) shapes.put(name, icons.shapes(name))
            return shapes.toString()
        }
    }
}
