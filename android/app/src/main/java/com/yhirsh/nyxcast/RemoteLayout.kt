package com.yhirsh.nyxcast

import android.content.SharedPreferences

/** What the remote looks like on this phone: size, order, hidden buttons, arrows or touchpad. */
class RemoteLayout(private val prefs: SharedPreferences) {

    enum class Size(val label: String, val heightDp: Int, val textSp: Float, val perRow: Int) {
        NORMAL("Normal", 50, 17f, 3),
        LARGE("Large", 72, 24f, 3),
        HUGE("Huge", 92, 30f, 2),
    }

    var size = Size.values().firstOrNull { it.name == prefs.getString("remote_size", null) } ?: Size.LARGE
    var arrows = prefs.getBoolean("remote_arrows", false)
    val hidden: MutableSet<String> = read("remote_hidden").toMutableSet()

    // Saved order first, then anything a newer version added.
    var order: MutableList<String> = (read("remote_order") + BUTTONS.keys).distinct().toMutableList()
        private set

    private fun read(key: String) =
        (prefs.getString(key, "") ?: "").split(',').filter { it in BUTTONS }

    fun visible() = order.filter { it !in hidden }

    /** Even rows, shorter ones on top: 10 buttons, 3 per row → 2, 2, 3, 3. */
    fun rows(): List<List<String>> {
        val all = visible()
        if (all.isEmpty()) return emptyList()
        val count = (all.size + size.perRow - 1) / size.perRow
        val base = all.size / count
        val longer = all.size % count
        var at = 0
        return List(count) { i ->
            val n = base + if (i >= count - longer) 1 else 0
            all.subList(at, at + n).also { at += n }
        }
    }

    /** Swaps with the next visible button in that direction, skipping hidden ones. */
    fun move(id: String, by: Int) {
        val seen = visible()
        val other = seen.getOrNull(seen.indexOf(id) + by) ?: return
        val a = order.indexOf(id)
        val b = order.indexOf(other)
        order[a] = other
        order[b] = id
    }

    fun reset() {
        size = Size.LARGE
        arrows = false
        hidden.clear()
        order = BUTTONS.keys.toMutableList()
    }

    fun save() {
        prefs.edit()
            .putString("remote_size", size.name)
            .putBoolean("remote_arrows", arrows)
            .putString("remote_hidden", hidden.joinToString(","))
            .putString("remote_order", order.joinToString(","))
            .apply()
    }

    companion object {
        /** id → label, in the default order. */
        val BUTTONS = linkedMapOf(
            "back" to "◀\uFE0E Back",
            "home" to "📺 TV",
            "vol_down" to "🔉",
            "vol_up" to "🔊",
            "rewind" to "⏪",
            "play" to "⏯",
            "forward" to "⏩",
            "type" to "⌨️ Type",
            "apps" to "📱 Apps",
            "power" to "Power",
        )
        val NAMES = mapOf(
            "back" to "Back", "home" to "TV / Home", "vol_down" to "Volume down", "vol_up" to "Volume up",
            "rewind" to "Skip back", "play" to "Play / Pause", "forward" to "Skip forward",
            "type" to "Keyboard", "apps" to "Apps", "power" to "Power",
        )
    }
}
