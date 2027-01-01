package com.yhirsh.nyxcast

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Apple TV remote, like the iPhone's Control Center remote.
 * Talks to the Nyx Remote service on the NAS (pyatv), which talks to the Apple TV.
 */
class RemoteActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor() // keeps key presses in order
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("nyxcast", MODE_PRIVATE) }

    private lateinit var status: TextView
    private lateinit var pairPanel: LinearLayout
    private lateinit var remotePanel: LinearLayout
    private lateinit var gear: Button
    private lateinit var layout: RemoteLayout
    private val dp by lazy { resources.displayMetrics.density }
    private val pending = AtomicInteger(0) // calls not answered yet; held arrows wait for them
    private var editing = false
    private var selected: String? = null
    private var builtHeight = 0
    private var editScroll = 0
    private var powerOn = true
    private var polling = false

    private val server get() = prefs.getString("remote_server", "10.100.102.8:7790")!!
    private val token get() = prefs.getString("remote_token", null)

    // MARK: - Layout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        layout = RemoteLayout(prefs)
        val pad = (20 * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            setBackgroundColor(Color.rgb(13, 8, 30))
            fitsSystemWindows = true
        }

        gear = pill("⚙️", 20f) { setEditing(!editing) }.apply {
            contentDescription = "Customize"
            setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE) // its width follows the text
            textSize = 18f
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@RemoteActivity).apply {
                text = "Apple TV Remote"
                textSize = 26f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(170, 140, 255))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(gear, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(48)))
        })
        status = TextView(this).apply {
            text = "Connecting…"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            setPadding(0, pad / 4, 0, pad / 2)
            setLines(2) // fixed, so the buttons never move under a finger
        }
        root.addView(status)

        // Pairing panel (shown until this phone has a token)
        pairPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pairPanel.addView(TextView(this).apply {
            text = "Pair once: the TV shows a 4-digit PIN (twice: AirPlay, then Remote). " +
                "Type each one here."
            setTextColor(Color.LTGRAY)
            textSize = 15f
        })
        pairPanel.addView(button("🔗  Pair with Apple TV") { startPairing() })
        root.addView(pairPanel)

        // Remote panel
        remotePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Button heights depend on the real space, so rebuild whenever that changes.
        remotePanel.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            if (bottom - top != builtHeight) remotePanel.post { buildRemote() }
        }
        buildRemote()
        root.addView(remotePanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        showPanels()
    }

    override fun onResume() {
        super.onResume()
        polling = true
        poll()
    }

    override fun onPause() {
        polling = false
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun showPanels() {
        val paired = token != null
        pairPanel.visibility = if (paired) View.GONE else View.VISIBLE
        remotePanel.visibility = if (paired) View.VISIBLE else View.GONE
        gear.visibility = if (paired) View.VISIBLE else View.GONE
        if (!paired) status.text = "Not paired yet"
    }

    // MARK: - The remote itself, built from the saved layout

    private fun buildRemote() {
        builtHeight = remotePanel.height
        remotePanel.removeAllViews()
        val rows = layout.rows()
        val gap = px(4)

        // Wanted height, unless that would squeeze the touchpad / arrows too much.
        var h = px(layout.size.heightDp)
        if (builtHeight > 0 && rows.isNotEmpty()) {
            val room = (builtHeight - px(MIN_PAD_DP)) / rows.size - 2 * gap
            h = minOf(h, maxOf(room, px(44)))
        }

        val top: View = when {
            editing -> customizePanel()
            layout.arrows -> arrowPad()
            else -> TouchPad(this) { gesture -> onGesture(gesture) }
        }
        remotePanel.addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            .apply { bottomMargin = gap })

        rows.forEach { ids ->
            val line = LinearLayout(this)
            ids.forEach { id ->
                val b = pill(RemoteLayout.BUTTONS.getValue(id), layout.size.textSp, editing && id == selected) {
                    if (editing) { selected = if (selected == id) null else id; editScroll = 0; buildRemote() } else press(id)
                }
                b.contentDescription = RemoteLayout.NAMES.getValue(id)
                line.addView(b, LinearLayout.LayoutParams(0, h, 1f).apply { setMargins(gap, gap, gap, gap) })
            }
            remotePanel.addView(line)
        }
    }

    private fun press(id: String) {
        when (id) {
            "back" -> key("menu")
            "home" -> key("home")
            "play" -> key("play_pause")
            "rewind" -> key("skip_backward")
            "forward" -> key("skip_forward")
            "vol_down" -> volume(false)
            "vol_up" -> volume(true)
            "type" -> openKeyboard()
            "apps" -> openApps()
            "power" -> togglePower()
        }
    }

    /** Big arrows + OK, for anyone who doesn't like swiping. Holding an arrow keeps moving. */
    private fun arrowPad(): View {
        fun cell(v: View?) = (v ?: View(this)) to
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(px(4), px(4), px(4), px(4))
            }
        fun arrow(label: String, name: String) = pill(label, 34f) { key(name) }.apply {
            contentDescription = name
            val again = object : Runnable {
                override fun run() {
                    if (!isPressed || !isAttachedToWindow) return
                    if (pending.get() == 0) key(name)
                    main.postDelayed(this, 200)
                }
            }
            setOnLongClickListener { again.run(); true }
        }
        val ok = pill("OK", 30f, true) { key("select") }.apply {
            setOnLongClickListener { key("select", "hold"); true }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            listOf(
                listOf(null, arrow("▲", "up"), null),
                listOf(arrow("◀\uFE0E", "left"), ok, arrow("▶\uFE0E", "right")),
                listOf(null, arrow("▼", "down"), null),
            ).forEach { views ->
                val line = LinearLayout(this@RemoteActivity)
                views.forEach { v -> cell(v).let { (view, lp) -> line.addView(view, lp) } }
                addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        }
    }

    // MARK: - Customize (⚙️): the real buttons below are the live preview

    private fun setEditing(on: Boolean) {
        editing = on
        editScroll = 0
        selected = null
        gear.text = if (on) "✓ Done" else "⚙️"
        gear.contentDescription = if (on) "Done" else "Customize"
        buildRemote()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (editing) setEditing(false) else super.onBackPressed()
    }

    private fun customizePanel(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun title(t: String) = box.addView(TextView(this).apply {
            text = t
            textSize = 15f
            setTextColor(Color.LTGRAY)
            setPadding(px(6), px(8), px(6), px(2))
        })
        fun line(vararg views: View) = box.addView(LinearLayout(this).apply {
            views.forEach {
                addView(it, LinearLayout.LayoutParams(0, px(48), 1f).apply { setMargins(px(4), px(4), px(4), px(4)) })
            }
        })
        fun change(edit: () -> Unit): () -> Unit = { edit(); layout.save(); buildRemote() }

        val id = selected
        if (id == null) {
            title("👇 Tap a button below to move or hide it")
        } else {
            title("${RemoteLayout.NAMES.getValue(id)}: move it or hide it")
            line(
                pill("◀\uFE0E Move", 16f, onClick = change { layout.move(id, -1) }),
                pill("Hide", 16f, onClick = change { layout.hidden.add(id); selected = null }),
                pill("Move ▶\uFE0E", 16f, onClick = change { layout.move(id, 1) }),
            )
        }
        if (layout.hidden.isNotEmpty()) {
            title("Hidden: tap to bring back")
            layout.order.filter { it in layout.hidden }.chunked(3).forEach { ids ->
                line(*ids.map { h ->
                    pill("+ " + RemoteLayout.BUTTONS.getValue(h), 16f, onClick = change { layout.hidden.remove(h) })
                        .apply { contentDescription = "Show " + RemoteLayout.NAMES.getValue(h) }
                }.toTypedArray())
            }
        }
        title("Button size")
        line(*RemoteLayout.Size.values().map { z ->
            pill(z.label, 16f, layout.size == z, change { layout.size = z })
        }.toTypedArray())
        title("Moving around")
        line(
            pill("👆 Swipe", 16f, !layout.arrows, change { layout.arrows = false }),
            pill("✥ Arrows", 16f, layout.arrows, change { layout.arrows = true }),
        )
        title("Start over")
        line(pill("Reset everything", 16f, onClick = change { layout.reset(); selected = null }))
        return ScrollView(this).apply {
            addView(box)
            post { scrollTo(0, editScroll) }
            setOnScrollChangeListener { _, _, y, _, _ -> editScroll = y }
        }
    }

    // MARK: - Hardware volume keys drive the TV while this screen is open

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (token != null) when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> { volume(true); return true }
            KeyEvent.KEYCODE_VOLUME_DOWN -> { volume(false); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // MARK: - Commands

    private fun onGesture(g: String) {
        when (g) {
            "tap" -> key("select")
            "hold" -> key("select", "hold")
            else -> key(g) // up / down / left / right
        }
    }

    private fun key(name: String, action: String? = null) {
        window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        call("POST", "/key/$name" + (action?.let { "?action=$it" } ?: ""))
    }

    private fun volume(up: Boolean) {
        window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        call("POST", "/volume/" + if (up) "up" else "down")
    }

    private fun togglePower() {
        call("POST", "/power/" + if (powerOn) "off" else "on") { powerOn = !powerOn }
    }

    private fun openApps() {
        call("GET", "/apps") { body ->
            val list = JSONArray(body)
            val names = Array(list.length()) { list.getJSONObject(it).optString("name", "?") }
            val ids = Array(list.length()) { list.getJSONObject(it).getString("id") }
            AlertDialog.Builder(this)
                .setTitle("Open on the TV")
                .setItems(names) { _, i -> call("POST", "/app/${ids[i]}") }
                .show()
        }
    }

    private fun openKeyboard() {
        val field = EditText(this).apply {
            hint = "Type here, it appears on the TV"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val sendLater = Runnable { call("POST", "/text", JSONObject().put("text", field.text.toString())) }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                main.removeCallbacks(sendLater)
                main.postDelayed(sendLater, 250)
            }
        })
        AlertDialog.Builder(this)
            .setTitle("⌨️ Keyboard")
            .setView(field)
            .setPositiveButton("Done") { _, _ ->
                main.removeCallbacks(sendLater)
                sendLater.run()
            }
            .setNegativeButton("Close", null)
            .show()
        field.requestFocus()
    }

    private fun poll() {
        if (!polling) return
        if (token != null) {
            call("GET", "/status", quiet = true) { body ->
                val s = JSONObject(body)
                powerOn = s.optString("power") != "off"
                val title = s.optString("title").takeIf { it.isNotBlank() && it != "null" }
                val app = s.optString("app").takeIf { it.isNotBlank() && it != "null" }
                val keyboard = s.optString("keyboard") == "focused"
                status.text = when {
                    keyboard -> "⌨️ A text field is open on the TV: tap Type"
                    title != null -> "▶︎ $title" + (app?.let { " · $it" } ?: "")
                    app != null -> "📺 $app"
                    !powerOn -> "💤 Apple TV is asleep"
                    else -> "📺 Connected"
                }
            }
        }
        main.postDelayed({ poll() }, 3000)
    }

    // MARK: - Pairing

    private fun startPairing() {
        status.text = "Asking the TV for a PIN…"
        call("POST", "/pair/start", JSONObject(), auth = false) { body ->
            val protocol = JSONObject(body).optString("protocol")
            askPin(protocol)
        }
    }

    private fun askPin(protocol: String) {
        val step = if (protocol == "airplay") "Step 1 of 2 (AirPlay)" else "Step 2 of 2 (Remote)"
        val field = EditText(this).apply {
            hint = "PIN on the TV"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        status.text = "Enter the PIN shown on the TV"
        AlertDialog.Builder(this)
            .setTitle("🔗 $step")
            .setMessage("Type the PIN the Apple TV is showing now.")
            .setView(field)
            .setCancelable(false)
            .setPositiveButton("Pair") { _, _ ->
                call("POST", "/pair/finish", JSONObject().put("pin", field.text.toString()), auth = false) { body ->
                    val r = JSONObject(body)
                    when {
                        r.has("token") -> {
                            prefs.edit().putString("remote_token", r.getString("token")).apply()
                            status.text = "✅ Paired"
                            showPanels()
                        }
                        r.has("next") -> startPairing()
                    }
                }
            }
            .setNegativeButton("Cancel") { _, _ -> status.text = "Pairing cancelled" }
            .show()
        field.requestFocus()
    }

    // MARK: - HTTP to the NAS (serialised on one thread)

    private fun call(
        method: String,
        path: String,
        json: JSONObject? = null,
        auth: Boolean = true,
        quiet: Boolean = false,
        onOk: ((String) -> Unit)? = null,
    ) {
        val tok = token
        if (auth && tok == null) { showPanels(); return }
        if (!quiet) pending.incrementAndGet()
        io.execute {
            var code = -1
            var text = ""
            try {
                val conn = URL("http://$server$path").openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 20000 // pairing and app lists can be slow
                conn.requestMethod = method
                if (auth) conn.setRequestProperty("X-Token", tok)
                if (json != null || method == "POST") {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write((json ?: JSONObject()).toString().toByteArray()) }
                }
                code = conn.responseCode
                text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()
            } catch (e: Exception) {
                text = e.message ?: "network error"
            }
            if (!quiet) pending.decrementAndGet()
            main.post {
                if (isFinishing || isDestroyed) return@post
                when {
                    code in 200..299 -> runCatching { onOk?.invoke(text) }
                    code == 401 -> {
                        prefs.edit().remove("remote_token").apply()
                        showPanels()
                    }
                    !quiet -> status.text = "⚠️ " + (runCatching { JSONObject(text).optString("error") }
                        .getOrNull()?.takeIf { it.isNotBlank() } ?: text.ifBlank { "Can't reach the NAS ($server)" })
                }
            }
        }
    }

    // MARK: - Small view helpers

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 17f
        setOnClickListener { onClick() }
    }

    /** Rounded button whose text shrinks to fit rather than getting cut off. */
    private fun pill(label: String, sp: Float, highlight: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        maxLines = 1
        setTextColor(Color.WHITE)
        setAutoSizeTextTypeUniformWithConfiguration(10, sp.toInt(), 1, TypedValue.COMPLEX_UNIT_SP)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(px(8), px(4), px(8), px(4))
        stateListAnimator = null
        background = RippleDrawable(
            ColorStateList.valueOf(Color.argb(90, 255, 255, 255)),
            GradientDrawable().apply {
                cornerRadius = 18 * dp
                setColor(if (highlight) Color.rgb(106, 76, 214) else Color.rgb(44, 35, 88))
            },
            null,
        )
        setOnClickListener { onClick() }
    }

    private fun px(v: Int) = (v * dp).toInt()

    private companion object {
        const val MIN_PAD_DP = 220
    }
}

/**
 * Glass touchpad: drag to move (one arrow per ~48dp, so long swipes scroll),
 * tap to select, press and hold for the context menu.
 */
class TouchPad(context: Context, private val onGesture: (String) -> Unit) : View(context) {
    private val step = 48 * resources.displayMetrics.density
    private val slop = 10 * resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(29, 22, 64) }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(110, 100, 150)
        textAlign = Paint.Align.CENTER
        textSize = 15 * resources.displayMetrics.density
    }
    private val rect = RectF()
    private val ticker = Handler(Looper.getMainLooper())

    private var lastX = 0f
    private var lastY = 0f
    private var accX = 0f
    private var accY = 0f
    private var moved = false
    private var held = false
    private val holdCheck = Runnable {
        if (!moved) {
            held = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onGesture("hold")
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = 28 * resources.displayMetrics.density
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, r, r, paint)
        canvas.drawText("swipe · tap · hold", width / 2f, height / 2f, hint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = e.x; lastY = e.y; accX = 0f; accY = 0f
                moved = false; held = false
                ticker.postDelayed(holdCheck, 550)
            }
            MotionEvent.ACTION_MOVE -> {
                accX += e.x - lastX
                accY += e.y - lastY
                lastX = e.x; lastY = e.y
                if (abs(accX) > slop || abs(accY) > slop) {
                    moved = true
                    ticker.removeCallbacks(holdCheck)
                }
                // Emit along the dominant axis, one step at a time.
                while (abs(accX) >= step || abs(accY) >= step) {
                    if (abs(accX) >= abs(accY)) {
                        onGesture(if (accX > 0) "right" else "left")
                        accX -= if (accX > 0) step else -step
                        accY = 0f
                    } else {
                        onGesture(if (accY > 0) "down" else "up")
                        accY -= if (accY > 0) step else -step
                        accX = 0f
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                ticker.removeCallbacks(holdCheck)
                if (!moved && !held) {
                    performClick()
                    onGesture("tap")
                }
            }
            MotionEvent.ACTION_CANCEL -> ticker.removeCallbacks(holdCheck)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
