package com.yhirsh.nyxcast
import android.content.Context
import android.graphics.*
import android.view.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w384dp-h800dp-xhdpi")
class Shots {
    private fun find(v: View, d: String): View? {
        if (v.contentDescription == d || (v is android.widget.Button && v.text.toString() == d)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), d)?.let { return it }
        return null
    }
    @Test fun shots() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("nyxcast", Context.MODE_PRIVATE).edit()
            .putString("remote_token", "x").putString("remote_server", "127.0.0.1:1").commit()
        val a = Robolectric.buildActivity(RemoteActivity::class.java).setup().get()
        val root = a.window.decorView
        fun idle() = Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        fun tap(d: String) { idle(); val v = find(root, d); assertNotNull("missing $d", v); v!!.performClick(); idle() }
        fun shot(n: String) { idle()
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(b)); File("../../out").mkdirs()
            File("../../out/$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
        shot("1-large"); tap("Customize"); shot("2-customize")
        tap("Skip back"); shot("3-selected"); tap("Move \u25B6\uFE0E")
        tap("Hide"); shot("4-hidden"); tap("Show Skip back")
        assertNotNull(find(root, "Skip back"))
        tap("Huge"); tap("Done"); shot("5-huge")
        tap("Customize"); tap("\u2725 Arrows"); tap("Done"); shot("6-huge-arrows")
        tap("Customize"); tap("Large"); tap("Done"); shot("7-large-arrows")
        tap("Customize"); tap("Normal"); tap("Done"); shot("8-normal-arrows")
        val l = RemoteLayout(app.getSharedPreferences("nyxcast", Context.MODE_PRIVATE))
        assertEquals(RemoteLayout.Size.NORMAL, l.size); assertTrue(l.arrows)
        assertEquals(listOf("play", "rewind"), l.order.subList(4, 6))
    }
}
