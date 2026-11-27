package ru.kurer.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.Executors

/** Two palettes: light orange for the client app, dark navy + amber for the courier app. */
class Palette(courier: Boolean) {
    val bg = if (courier) 0xFF0F1420.toInt() else 0xFFF5F6FA.toInt()
    val card = if (courier) 0xFF18202F.toInt() else Color.WHITE
    val field = if (courier) 0xFF0F1420.toInt() else 0xFFF1F3F8.toInt()
    val ink = if (courier) 0xFFEEF2FA.toInt() else 0xFF151A2B.toInt()
    val muted = if (courier) 0xFF93A0B8.toInt() else 0xFF667089.toInt()
    val line = if (courier) 0xFF273247.toInt() else 0xFFE2E5EE.toInt()
    val accent = if (courier) 0xFFFFB21F.toInt() else 0xFFFF5A1F.toInt()
    val accent2 = if (courier) 0xFFFF8A1F.toInt() else 0xFFFFB21F.toInt()
    val onAccent = if (courier) 0xFF1B1204.toInt() else Color.WHITE
    val soft = if (courier) 0xFF22304A.toInt() else 0xFFFFF0E8.toInt()
    val link = if (courier) 0xFF8FB0FF.toInt() else 0xFF2F55E4.toInt()
    val ok = if (courier) 0xFF4FD39A.toInt() else 0xFF17915F.toInt()
    val okSoft = if (courier) 0xFF16352B.toInt() else 0xFFE6F6EE.toInt()
    val bad = if (courier) 0xFFFF7A7A.toInt() else 0xFFC8341E.toInt()
    val warn = if (courier) 0xFF2C2616.toInt() else 0xFFFFF6E0.toInt()
    val star = 0xFFFFB21F.toInt()
    val hero = if (courier) intArrayOf(0xFF3B4F7A.toInt(), 0xFF121A2B.toInt()) else intArrayOf(0xFFFFB21F.toInt(), 0xFFC2370A.toInt())
}

class MainActivity : Activity() {
    private val courier = ROLE == "courier"
    private val c = Palette(courier)
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var store: OrderStore
    private lateinit var deviceId: String

    private var orders: List<Order> = emptyList()
    private var loaded = false
    private var knownNew: Set<String>? = null
    private var polling = false
    private var netError: String? = null
    /** Bumped on every local write: list loads started before it are stale and dropped. */
    private var writeGen = 0
    private var lastSig = ""
    private var showAllHistory = false

    private lateinit var scroll: ScrollView
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private lateinit var dbBanner: View
    private var heroTitle: TextView? = null
    private var heroSub: TextView? = null
    private var shiftBtn: TextView? = null
    private var stNew: TextView? = null
    private var stWork: TextView? = null
    private var stToday: TextView? = null
    private var fWhat: EditText? = null
    private var fAddr: EditText? = null
    private var fPhone: EditText? = null
    private var fBudget: EditText? = null
    private var fNote: EditText? = null
    private var formCard: View? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Int) = v * resources.displayMetrics.density

    private val myName get() = prefs.getString("name", "") ?: ""
    private val myPhone get() = prefs.getString(if (courier) "my_phone" else "phone", "") ?: ""
    private var shift: Boolean
        get() = prefs.getBoolean("shift", false)
        set(v) { prefs.edit().putBoolean("shift", v).apply() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = getSharedPreferences("kurer", Context.MODE_PRIVATE)
        store = OrderStore(prefs)
        deviceId = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }
        Notes.setup(this)
        window.statusBarColor = c.bg
        if (!courier && Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        setContentView(buildScreen())
        prefs.getString("addr", null)?.let { fAddr?.setText(it) }
        prefs.getString("phone", null)?.let { fPhone?.setText(it) }
        askNotificationPermission()
        if (courier) {
            if (myName.isEmpty()) ui.post { openSettings(first = true) }
            else if (shift) Watcher.start(this)
            updateShift()
        }
    }

    override fun onResume() { super.onResume(); Watcher.appVisible = true; polling = true; tick() }
    override fun onPause() { super.onPause(); Watcher.appVisible = false; polling = false; ui.removeCallbacks(tickR) }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        val p = "android.permission.POST_NOTIFICATIONS"
        if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("asked_notif", false)) {
            prefs.edit().putBoolean("asked_notif", true).apply()
            requestPermissions(arrayOf(p), 7)
        }
    }

    private val tickR = Runnable { tick() }
    private fun tick() {
        if (!polling) return
        refresh()
        ui.removeCallbacks(tickR)
        ui.postDelayed(tickR, if (store.shared) 4000L else 2000L)
    }

    private fun refresh() {
        val gen = writeGen
        io.execute {
            try {
                val all = store.all()
                ui.post { if (gen == writeGen) onOrders(all, null) }
            } catch (e: Exception) {
                ui.post { if (gen == writeGen) onOrders(null, "нет интернета или база недоступна") }
            }
        }
    }

    private fun onOrders(all: List<Order>?, error: String?) {
        loaded = true
        netError = error
        if (all != null) {
            if (courier) {
                val fresh = all.filter { it.step == 0 }.map { it.id }.toSet()
                val known = knownNew
                if (known != null && fresh.any { it !in known }) { toast("Новый заказ!"); buzz(longArrayOf(0, 200, 100, 200)) }
                knownNew = fresh
                Watcher.saveSeenNew(this, fresh)
            } else {
                val seen = Watcher.seenSteps(this)
                var changed: Order? = null
                mine(all).forEach { o -> val was = seen.optInt(o.id, -1); if (was >= 0 && was != o.step) changed = o; seen.put(o.id, o.step) }
                Watcher.saveSeenSteps(this, seen)
                changed?.let { toast("Заказ №${it.num}: ${Watcher.statusText(it)}"); buzz(longArrayOf(0, 120)) }
                if (mine(all).any { it.step < 4 }) Watcher.start(this)
            }
            orders = all.sortedByDescending { it.time }
        }
        render()
    }

    private fun buzz(p: LongArray) {
        try { @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).vibrate(p, -1) } catch (e: Exception) { }
    }

    private fun mine(all: List<Order>): List<Order> {
        val ph = phoneKey(prefs.getString("phone", "") ?: "")
        return all.filter { it.clientId == deviceId || (ph.isNotEmpty() && phoneKey(it.phone) == ph) }
    }

    /** Orders this courier works on. Old orders without courierId count as everyone's. */
    private fun isMine(o: Order) = o.courierId == deviceId || o.courierId.isEmpty()

    // ---------------- UI building ----------------

    private fun round(color: Int, radius: Int = 22, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); setCornerRadius(dpf(radius)); stroke?.let { setStroke(dp(1), it) }
    }

    private fun grad(colors: IntArray, radius: Int, orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR) =
        GradientDrawable(orientation, colors).apply { setCornerRadius(dpf(radius)) }

    private fun text(s: String, size: Float = 16f, color: Int = c.ink, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun vbox(gap: Int = 12) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(1, dp(gap)) }
    }

    private fun hbox(gap: Int = 8) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply { setSize(dp(gap), 1) }
    }

    private fun card(gap: Int = 12) = vbox(gap).apply {
        background = round(c.card, 22, c.line); setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun primary(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; setAllCaps(false); textSize = 16f; setTypeface(typeface, Typeface.BOLD)
        setTextColor(c.onAccent); background = grad(intArrayOf(c.accent, c.accent2), 16, GradientDrawable.Orientation.LEFT_RIGHT)
        stateListAnimator = null; minHeight = dp(52); setOnClickListener { onClick() }
    }

    private fun ghost(label: String, color: Int = c.muted, onClick: () -> Unit) = Button(this).apply {
        text = label; setAllCaps(false); textSize = 15f; setTextColor(color)
        background = round(Color.TRANSPARENT, 14, c.line); stateListAnimator = null; minHeight = dp(46); setOnClickListener { onClick() }
    }

    private fun label(s: String) = text(s.uppercase(), 12f, c.muted, true).apply { letterSpacing = 0.05f }

    private fun field(hint: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, lines: Int = 1) = EditText(this).apply {
        this.hint = hint; setHintTextColor(c.muted); setTextColor(c.ink); textSize = 16f; inputType = type
        background = round(c.field, 14, if (courier) c.line else null); setPadding(dp(14), dp(12), dp(14), dp(12))
        if (lines > 1) { minLines = lines; gravity = Gravity.TOP or Gravity.START; inputType = type or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        else imeOptions = EditorInfo.IME_ACTION_NEXT
    }

    private fun labeled(name: String, v: View) = vbox(6).apply { addView(label(name)); addView(v) }

    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun dialog() = AlertDialog.Builder(this,
        if (courier) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    private fun buildScreen(): View {
        val root = vbox(16).apply { setPadding(dp(16), dp(14), dp(16), dp(40)) }

        // header
        val header = hbox(10).apply { setGravity(Gravity.CENTER_VERTICAL) }
        header.addView(text(if (courier) "🛵" else "🛍", 20f, Color.WHITE).apply {
            gravity = Gravity.CENTER; background = grad(intArrayOf(c.accent, c.accent2), 13)
        }, LinearLayout.LayoutParams(dp(42), dp(42)))
        header.addView(vbox(0).apply {
            addView(text("Курьер по городу", 18f, c.ink, true))
            addView(text(if (courier) "КУРЬЕР" else "КЛИЕНТ", 12f, c.muted, true).apply { letterSpacing = 0.06f })
        }, weight())
        header.addView(text("⚙", 20f, c.muted).apply {
            gravity = Gravity.CENTER; background = round(c.card, 14, c.line); setOnClickListener { openSettings() }
            contentDescription = "Настройки"
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header)

        dbBanner = text("Общая база заказов не подключена: заказы видны только на этом телефоне. Нажмите, чтобы подключить.", 14f, c.ink).apply {
            background = round(c.warn, 16); setPadding(dp(14), dp(12), dp(14), dp(12)); setOnClickListener { openSettings() }
        }
        root.addView(dbBanner)

        root.addView(hero(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (courier) 190 else 170)))

        if (courier) {
            val stats = hbox(8)
            fun stat(caption: String, hot: Boolean): TextView {
                val n = text("0", 26f, if (hot) c.accent else c.ink, true)
                stats.addView(vbox(0).apply {
                    background = round(c.card, 18, c.line); setPadding(dp(14), dp(12), dp(14), dp(12))
                    addView(n); addView(text(caption, 12f, c.muted, true))
                }, weight())
                return n
            }
            stNew = stat("новых", true); stWork = stat("у меня", false); stToday = stat("за сегодня", false)
            root.addView(stats)
            status = text("Загружаю заказы…", 13f, c.muted)
            root.addView(status)
        } else {
            root.addView(categories())
            formCard = orderForm()
            root.addView(formCard)
            status = text("", 13f, c.bad).apply { visibility = View.GONE }
            root.addView(status)
        }
        list = vbox(12)
        root.addView(list, full())

        scroll = ScrollView(this).apply { setBackgroundColor(c.bg); isFillViewport = true; addView(root) }
        return scroll
    }

    private fun hero(): View {
        val frame = FrameLayout(this).apply { background = grad(c.hero, 22, GradientDrawable.Orientation.TR_BL); clipToOutline = true }
        try {
            assets.open("banner-$ROLE.jpg").use { s ->
                frame.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(BitmapFactory.decodeStream(s)) },
                    FrameLayout.LayoutParams(-1, -1))
            }
        } catch (e: Exception) { /* no banner image bundled: the gradient stays */ }
        frame.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0x99000000.toInt()))
        }, FrameLayout.LayoutParams(-1, -1))
        val box = vbox(4).apply { setPadding(dp(18), dp(18), dp(18), dp(18)) }
        heroTitle = text(if (courier) "Смена открыта" else "Купим и привезём за час", 22f, Color.WHITE, true)
        heroSub = text(if (courier) "" else "Напишите, что нужно, курьер сделает", 14f, 0xEEFFFFFF.toInt())
        box.addView(heroTitle); box.addView(heroSub)
        if (courier) {
            shiftBtn = text("", 15f, c.onAccent, true).apply {
                setPadding(dp(16), dp(9), dp(16), dp(9)); setOnClickListener { toggleShift() }
            }
            box.addView(shiftBtn, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        }
        frame.addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return frame
    }

    private fun updateShift() {
        val on = shift
        heroTitle?.text = if (on) "Смена открыта" else "Смена закрыта"
        heroSub?.text = if (on) "О новых заказах сообщим, даже если приложение свёрнуто"
                        else "Откройте смену, чтобы получать уведомления о новых заказах"
        shiftBtn?.apply {
            text = if (on) "Закрыть смену" else "Открыть смену"
            setTextColor(if (on) Color.WHITE else c.onAccent)
            background = if (on) round(0x33FFFFFF, 999, 0x66FFFFFF) else grad(intArrayOf(c.accent, c.accent2), 999, GradientDrawable.Orientation.LEFT_RIGHT)
        }
    }

    private fun toggleShift() {
        shift = !shift
        if (shift) { Watcher.start(this); toast("Смена открыта") } else { Watcher.stop(this); toast("Смена закрыта") }
        updateShift()
    }

    private fun categories(): View {
        val row = hbox(8)
        val tiles = mutableListOf<TextView>()
        listOf(Triple("🥖", "Продукты", "Купи хлеб и мороженое"), Triple("💊", "Аптека", "Купи в аптеке: "),
            Triple("📦", "Доставка", "Забери посылку и привези: "), Triple("✍", "Другое", "")).forEach { (icon, name, fill) ->
            val t = text("$icon\n$name", 13f, c.ink, true).apply {
                gravity = Gravity.CENTER; setLineSpacing(dpf(2), 1f); background = round(c.card, 18, c.line)
                setPadding(dp(4), dp(12), dp(4), dp(10))
            }
            t.setOnClickListener {
                tiles.forEach { x -> x.background = round(if (x === t) c.soft else c.card, 18, if (x === t) c.accent else c.line) }
                fWhat?.apply { setText(fill); setSelection(text.length); requestFocus() }
            }
            tiles += t; row.addView(t, weight())
        }
        return row
    }

    private fun orderForm(): View {
        val form = card(14)
        form.addView(text("Поручение курьеру", 17f, c.ink, true))
        fWhat = field("Например: купи хлеб и мороженое", lines = 3)
        form.addView(labeled("Что купить или сделать", fWhat!!))
        val chips = hbox(6)
        listOf("молоко", "яйца", "вода 5 л", "фрукты", "хлеб", "лекарства").forEach { w ->
            chips.addView(text("+ $w", 14f, c.ink, true).apply {
                background = round(c.soft, 999); setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    val cur = fWhat!!.text.toString().trim().trimEnd(',')
                    fWhat!!.setText(if (cur.isEmpty()) "Купи $w" else "$cur, $w"); fWhat!!.setSelection(fWhat!!.text.length)
                }
            })
        }
        form.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        fAddr = field("Улица, дом, квартира")
        form.addView(labeled("Адрес доставки", fAddr!!))
        fPhone = field("+7 900 000-00-00", InputType.TYPE_CLASS_PHONE)
        fBudget = field("500", InputType.TYPE_CLASS_NUMBER)
        val row = hbox(12)
        row.addView(labeled("Телефон", fPhone!!), weight())
        row.addView(labeled("Бюджет, ₽", fBudget!!), weight())
        form.addView(row)
        fNote = field("Например: хлеб чёрный, пломбир")
        form.addView(labeled("Комментарий", fNote!!))
        lateinit var send: Button
        send = primary("Отправить курьеру") { submit(send) }
        form.addView(send, full())
        return form
    }

    private fun submit(btn: Button) {
        val what = fWhat!!.text.toString().trim()
        val addr = fAddr!!.text.toString().trim()
        val phone = fPhone!!.text.toString().trim()
        when {
            what.isEmpty() -> { fWhat!!.error = "Напишите, что купить"; fWhat!!.requestFocus(); return }
            addr.isEmpty() -> { fAddr!!.error = "Укажите адрес"; fAddr!!.requestFocus(); return }
            phoneKey(phone).length < 10 -> { fPhone!!.error = "Укажите телефон полностью, чтобы курьер мог позвонить"; fPhone!!.requestFocus(); return }
        }
        val items = parseItems(what).ifEmpty { listOf(Item(what, false)) }
        val o = Order("", (System.currentTimeMillis() / 1000 % 100000).toString().padStart(5, '0'), what, items, addr, phone,
            fBudget!!.text.toString().toIntOrNull() ?: 0, fNote!!.text.toString().trim(), 0, System.currentTimeMillis(), deviceId)
        btn.isEnabled = false; btn.text = "Отправляю…"
        writeGen++
        io.execute {
            val err = try { store.add(o); null } catch (e: Exception) { e.message ?: "ошибка" }
            ui.post {
                btn.isEnabled = true; btn.text = "Отправить курьеру"
                if (err == null) {
                    prefs.edit().putString("addr", addr).putString("phone", phone).apply()
                    fWhat!!.setText(""); fNote!!.setText(""); fBudget!!.setText("")
                    listOf(fWhat, fAddr, fPhone).forEach { it?.error = null }
                    toast("Заказ №${o.num} отправлен. Сообщим, когда курьер примет его.")
                    Watcher.start(this)
                    refresh()
                    ui.postDelayed({ scroll.smoothScrollTo(0, list.top) }, 300)
                } else toast("Не удалось отправить заказ. Проверьте интернет и попробуйте ещё раз.")
            }
        }
    }

    /** Fill the form with an old order, so the client can send it again in one tap. */
    private fun repeatOrder(o: Order) {
        fWhat?.setText(o.what); fAddr?.setText(o.addr); fPhone?.setText(o.phone)
        fBudget?.setText(if (o.budget > 0) o.budget.toString() else ""); fNote?.setText(o.note)
        scroll.smoothScrollTo(0, formCard?.top ?: 0)
        toast("Проверьте заказ и нажмите «Отправить курьеру»")
    }

    // ---------------- rendering orders ----------------

    private fun ago(t: Long): String {
        val m = ((System.currentTimeMillis() - t) / 60000).coerceAtLeast(0)
        return when { m < 1 -> "только что"; m < 60 -> "$m мин назад"; m < 1440 -> "${m / 60} ч назад"; else -> "${m / 1440} дн назад" }
    }

    private fun head(o: Order): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setGravity(Gravity.CENTER_VERTICAL) }
        row.addView(text("№${o.num} · ${ago(o.time)}", 13f, c.muted).apply { typeface = Typeface.MONOSPACE }, weight())
        val isNew = o.step == 0
        row.addView(text(STEPS[o.step], 12f, if (isNew) c.onAccent else if (o.step == 4) c.ok else c.link, true).apply {
            background = round(if (isNew) c.accent else if (o.step == 4) c.okSoft else c.soft, 999); setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        return row
    }

    private fun track(o: Order): View {
        val box = vbox(4)
        val bars = hbox(4); val labs = hbox(4)
        STEPS.forEachIndexed { i, s ->
            bars.addView(View(this).apply { background = round(if (i <= o.step) (if (o.step == 4) c.ok else c.accent) else c.line, 3) }, LinearLayout.LayoutParams(0, dp(6), 1f))
            labs.addView(text(s, 10.5f, if (i == o.step) c.ink else c.muted, i == o.step), weight())
        }
        box.addView(bars, full()); box.addView(labs, full())
        return box
    }

    private fun pillLink(s: String, onClick: () -> Unit) = text(s, 15f, c.link, true).apply {
        background = round(c.soft, 12); setPadding(dp(12), dp(10), dp(12), dp(10)); setOnClickListener { onClick() }
    }

    private fun section(s: String) = text(s, 17f, c.ink, true).apply { setPadding(0, dp(6), 0, 0) }

    private fun call(phone: String) = open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.filter { it.isDigit() || it == '+' })))
    private fun map(addr: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse("https://yandex.ru/maps/?text=" + Uri.encode(addr))))

    private fun render() {
        val minute = System.currentTimeMillis() / 60000
        val sig = "$minute|$loaded|$netError|${store.shared}|$showAllHistory|${orders.hashCode()}"
        if (sig == lastSig) return // nothing changed: keep views, scroll and taps intact
        lastSig = sig
        dbBanner.visibility = if (store.shared) View.GONE else View.VISIBLE
        list.removeAllViews()
        if (courier) renderCourier() else renderClient()
    }

    private fun renderClient() {
        val mine = mine(orders)
        if (netError != null) { status.visibility = View.VISIBLE; status.text = "⚠ Нет связи с базой заказов: $netError. Повторяю…" } else status.visibility = View.GONE
        list.addView(section("Мои заказы"))
        if (mine.isEmpty()) { list.addView(empty(if (loaded) "Заказов пока нет. Напишите поручение выше, например «купи хлеб и мороженое»." else "Загружаю ваши заказы…")); return }
        val active = mine.filter { it.step < 4 }
        val done = mine.filter { it.step == 4 }
        if (active.isEmpty()) list.addView(empty("Активных заказов нет"))
        active.forEach { list.addView(clientCard(it), full()) }
        if (done.isNotEmpty()) {
            list.addView(section("История · ${done.size}"))
            val shown = if (showAllHistory) done else done.take(3)
            shown.forEach { list.addView(clientDoneCard(it), full()) }
            if (done.size > shown.size) list.addView(ghost("Показать все (${done.size})") { showAllHistory = true; render() }, full())
        }
    }

    private fun clientCard(o: Order): View {
        val k = card()
        k.addView(head(o), full())
        k.addView(text(o.what, 19f, c.ink, true))
        k.addView(track(o), full())
        val bought = o.items.count { it.ok }
        val lines = mutableListOf<String>()
        if (o.step >= 2) lines += "Куплено $bought из ${o.items.size}: ${o.items.joinToString(", ") { (if (it.ok) "✓ " else "") + it.t }}"
        else lines += "Список: ${o.items.joinToString(", ") { it.t }}"
        if (o.step >= 3 && o.missing.isNotEmpty()) lines += "Не нашлось: ${o.missing.joinToString(", ") { it.t }}"
        if (o.receipt > 0) lines += "Сумма по чеку: ${o.receipt} ₽"
        else if (o.budget > 0) lines += "Бюджет: до ${o.budget} ₽"
        lines += "📍 ${o.addr}"
        k.addView(text(lines.joinToString("\n"), 15f, c.muted).apply { setLineSpacing(dpf(3), 1f) })
        if (o.step == 0) {
            k.addView(text("⏳ Ищем свободного курьера. Пришлём уведомление, как только он примет заказ.", 14f, c.ink).apply {
                background = round(c.warn, 14); setPadding(dp(12), dp(10), dp(12), dp(10))
            }, full())
            k.addView(ghost("Отменить заказ", c.bad) { cancel(o) }, full())
        } else {
            val who = if (o.courierName.isNotEmpty()) "Курьер ${o.courierName}" else "Курьер принял заказ"
            if (o.courierPhone.isNotEmpty()) k.addView(pillLink("🛵 $who · ☎ позвонить") { call(o.courierPhone) }, full())
            else k.addView(text("🛵 $who", 15f, c.ink, true))
        }
        return k
    }

    private fun clientDoneCard(o: Order): View {
        val k = card(10)
        k.addView(head(o), full())
        k.addView(text(o.what, 17f, c.ink, true))
        val info = listOfNotNull(
            if (o.receipt > 0) "Сумма по чеку: ${o.receipt} ₽" else null,
            if (o.missing.isNotEmpty()) "Не нашлось: ${o.missing.joinToString(", ") { it.t }}" else null,
            if (o.courierName.isNotEmpty()) "Курьер: ${o.courierName}" else null,
        )
        if (info.isNotEmpty()) k.addView(text(info.joinToString("\n"), 14f, c.muted))
        if (o.rating == 0) {
            val row = hbox(2).apply { setGravity(Gravity.CENTER_VERTICAL) }
            row.addView(text("Оцените доставку", 14f, c.ink, true), weight())
            (1..5).forEach { n ->
                row.addView(text("☆", 26f, c.star).apply {
                    setPadding(dp(3), 0, dp(3), 0); contentDescription = "$n из 5"
                    setOnClickListener { rate(o, n) }
                })
            }
            k.addView(row, full())
        } else k.addView(text("Ваша оценка: ${stars(o.rating)}", 14f, c.star, true))
        k.addView(ghost("↻ Повторить заказ", c.link) { repeatOrder(o) }, full())
        return k
    }

    private fun renderCourier() {
        val fresh = orders.filter { it.step == 0 }
        val myActive = orders.filter { it.step in 1..3 && isMine(it) }
        val others = orders.count { it.step in 1..3 && !isMine(it) }
        val dayStart = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
        val doneToday = orders.filter { it.step == 4 && isMine(it) && (if (it.doneAt > 0) it.doneAt else it.time) >= dayStart }
        stNew?.text = fresh.size.toString()
        stWork?.text = myActive.size.toString()
        stToday?.text = doneToday.size.toString()
        status.setTextColor(if (netError != null) c.bad else c.muted)
        status.text = when {
            !loaded -> "Загружаю заказы…"
            netError != null -> "⚠ Нет связи с базой заказов: $netError. Повторяю…"
            others > 0 -> "Обновляется автоматически · ещё $others в работе у других курьеров"
            else -> "Обновляется автоматически"
        }
        if (myActive.isNotEmpty()) {
            list.addView(section("Мои заказы · ${myActive.size}"))
            myActive.sortedBy { it.time }.forEach { list.addView(courierCard(it), full()) }
        }
        list.addView(section("Новые заказы" + if (fresh.isNotEmpty()) " · ${fresh.size}" else ""))
        if (fresh.isEmpty()) list.addView(empty(if (loaded) "Новых заказов нет. Как только клиент отправит поручение, оно появится здесь." else "Загружаю заказы…"))
        fresh.sortedBy { it.time }.forEach { list.addView(courierCard(it), full()) }
        if (doneToday.isNotEmpty()) {
            val sum = doneToday.sumOf { it.receipt }
            list.addView(section("Выполнено сегодня · ${doneToday.size}" + if (sum > 0) " · по чекам $sum ₽" else ""))
            doneToday.take(20).forEach { o ->
                list.addView(card(6).apply {
                    addView(head(o), full()); addView(text(o.what, 16f, c.ink, true))
                    if (o.rating > 0) addView(text("Оценка клиента: ${stars(o.rating)}", 13f, c.star, true))
                }, full())
            }
        }
    }

    private fun courierCard(o: Order): View {
        val k = card()
        k.addView(head(o), full())
        k.addView(text(o.what, 19f, c.ink, true))
        if (o.step >= 1) {
            val items = vbox(6)
            val canTick = o.step in 1..2
            o.items.forEachIndexed { i, it ->
                items.addView(CheckBox(this).apply {
                    text = it.t; textSize = 17f; setTypeface(typeface, Typeface.BOLD); isChecked = it.ok; isEnabled = canTick
                    setTextColor(if (it.ok) c.muted else c.ink); background = round(c.bg, 14); setPadding(dp(8), dp(8), dp(12), dp(8))
                    buttonTintList = android.content.res.ColorStateList.valueOf(c.ok)
                    setOnCheckedChangeListener { _, checked -> tickItem(o.id, i, checked) }
                }, full())
            }
            k.addView(items, full())
        } else {
            k.addView(text("Список: " + o.items.joinToString(", ") { it.t }, 15f, c.muted))
        }
        k.addView(pillLink("📍 ${o.addr}") { map(o.addr) }, full())
        if (o.step >= 1) k.addView(pillLink("☎ ${o.phone}") { call(o.phone) }, full())
        val extra = listOfNotNull(
            if (o.budget > 0) "Бюджет клиента: до ${o.budget} ₽" else null,
            if (o.receipt > 0) "По чеку: ${o.receipt} ₽, взять с клиента" else null,
            if (o.note.isNotEmpty()) "💬 ${o.note}" else null)
        if (extra.isNotEmpty()) k.addView(text(extra.joinToString("\n"), 15f, c.muted))
        k.addView(track(o), full())
        k.addView(primary(NEXT[o.step]) { advance(o) }, full())
        if (o.step in 1..2) k.addView(ghost("Отказаться от заказа") { refuse(o) }, full())
        return k
    }

    private fun empty(s: String) = text(s, 15f, c.muted).apply {
        gravity = Gravity.CENTER; setPadding(dp(20), dp(28), dp(20), dp(28))
        background = GradientDrawable().apply { setCornerRadius(dpf(22)); setStroke(dp(1), c.line, dpf(6), dpf(4)) }
    }

    // ---------------- actions ----------------

    /** Show the change right away, then save it and reload from the base. */
    private fun change(id: String, local: (Order) -> Order?, ok: String? = null, save: () -> Unit) {
        writeGen++
        orders = orders.mapNotNull { if (it.id == id) local(it) else it }
        render()
        io.execute {
            val err = try { save(); null } catch (e: Conflict) { e.message } catch (e: Exception) { "Не удалось сохранить. Проверьте интернет." }
            ui.post {
                if (err != null) toast(err) else ok?.let { toast(it) }
                writeGen++; refresh()
            }
        }
    }

    private fun tickItem(id: String, i: Int, checked: Boolean) {
        val cur = orders.firstOrNull { it.id == id } ?: return
        val upd = cur.items.mapIndexed { j, x -> if (j == i) x.copy(ok = checked) else x }
        // a ticked item moves the order into "Покупаю" by itself
        val data = JSONObject().put("items", itemsJson(upd)).apply { if (cur.step == 1) put("step", 2) }
        ui.post { change(id, { it.copy(items = upd, step = if (it.step == 1) 2 else it.step) }) { store.patch(id, data) } }
    }

    private fun advance(o: Order) {
        when (o.step) {
            0 -> {
                if (myName.isEmpty()) { openSettings(first = true); return }
                val data = JSONObject().put("step", 1).put("courierId", deviceId).put("courierName", myName).put("courierPhone", myPhone)
                change(o.id, { it.copy(step = 1, courierId = deviceId, courierName = myName, courierPhone = myPhone) }, "Заказ №${o.num} ваш. Клиент получил уведомление.") {
                    store.update(o.id, { cur -> if (cur.step != 0) "Этот заказ уже взял другой курьер" else null }, data)
                }
            }
            1 -> change(o.id, { it.copy(step = 2) }) { store.patch(o.id, JSONObject().put("step", 2)) }
            2 -> askReceipt(o)
            3 -> dialog().setTitle("Заказ №${o.num} доставлен?")
                .setMessage(if (o.receipt > 0) "Получите с клиента ${o.receipt} ₽ по чеку." else "Отметьте, когда передадите покупки клиенту.")
                .setPositiveButton("Да, доставил") { _, _ ->
                    val now = System.currentTimeMillis()
                    change(o.id, { it.copy(step = 4, doneAt = now) }, "Отлично! Заказ №${o.num} выполнен") {
                        store.patch(o.id, JSONObject().put("step", 4).put("doneAt", now))
                    }
                }.setNegativeButton("Ещё нет", null).show()
        }
    }

    private fun askReceipt(o: Order) {
        val cur = orders.firstOrNull { it.id == o.id } ?: o
        val input = field("Например: 540", InputType.TYPE_CLASS_NUMBER).apply { if (cur.receipt > 0) setText(cur.receipt.toString()) }
        val box = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input, full()) }
        val missing = cur.missing
        dialog().setTitle("Сумма по чеку")
            .setMessage((if (missing.isNotEmpty()) "Не отмечено: ${missing.joinToString(", ") { it.t }}. Клиент увидит, что этого не нашлось.\n\n" else "") +
                "Сколько вышло по чеку? Клиент увидит сумму, которую нужно отдать.")
            .setView(box)
            .setPositiveButton("Еду к клиенту") { _, _ ->
                val sum = input.text.toString().toIntOrNull() ?: 0
                change(o.id, { it.copy(step = 3, receipt = sum) }, "Клиент знает, что вы в пути") {
                    store.patch(o.id, JSONObject().put("step", 3).put("receipt", sum))
                }
            }.setNegativeButton("Назад", null).show()
    }

    private fun refuse(o: Order) {
        dialog().setTitle("Отказаться от заказа №${o.num}?")
            .setMessage("Заказ снова станет новым, и его сможет взять другой курьер.")
            .setPositiveButton("Отказаться") { _, _ ->
                val reset = o.items.map { it.copy(ok = false) }
                val data = JSONObject().put("step", 0).put("courierId", "").put("courierName", "").put("courierPhone", "").put("items", itemsJson(reset))
                change(o.id, { it.copy(step = 0, courierId = "", courierName = "", courierPhone = "", items = reset) }, "Вы отказались от заказа") {
                    store.update(o.id, { cur -> if (cur.courierId.isNotEmpty() && cur.courierId != deviceId) "Заказ уже у другого курьера" else null }, data)
                }
            }.setNegativeButton("Нет", null).show()
    }

    private fun cancel(o: Order) {
        dialog().setTitle("Отменить заказ №${o.num}?")
            .setMessage(o.what)
            .setPositiveButton("Отменить заказ") { _, _ ->
                change(o.id, { null }, "Заказ отменён") {
                    store.update(o.id, { cur -> if (cur.step != 0) "Курьер уже принял заказ. Позвоните ему, чтобы отменить." else null }, null)
                }
            }.setNegativeButton("Не отменять", null).show()
    }

    private fun rate(o: Order, n: Int) {
        change(o.id, { it.copy(rating = n) }, if (n >= 4) "Спасибо за оценку!" else "Спасибо, учтём") { store.patch(o.id, JSONObject().put("rating", n)) }
    }

    private fun open(i: Intent) { try { startActivity(i) } catch (e: Exception) { toast("Нет приложения, чтобы открыть это") } }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------------- settings ----------------

    private fun openSettings(first: Boolean = false) {
        val box = vbox(12).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val name = field("Например: Арам")
        val phone = field("+7 900 000-00-00", InputType.TYPE_CLASS_PHONE)
        if (courier) {
            name.setText(myName); phone.setText(myPhone)
            box.addView(labeled("Ваше имя (увидит клиент)", name), full())
            box.addView(labeled("Ваш телефон для клиента", phone), full())
        }
        val url = field("https://…firebasedatabase.app", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI).apply { setText(store.baseUrl) }
        box.addView(labeled("Адрес общей базы заказов", url), full())
        box.addView(text("Адрес Firebase Realtime Database. Он должен быть одинаковым в приложении клиента и курьера. Пусто — заказы хранятся только на этом телефоне.", 13f, c.muted))
        val d = dialog()
            .setTitle(if (first) "Давайте познакомимся" else "Настройки")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить", null)
            .setNegativeButton(if (first) "Позже" else "Закрыть", null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val n = name.text.toString().trim()
                val v = url.text.toString().trim().trimEnd('/')
                if (courier && n.isEmpty()) { name.error = "Напишите имя"; return@setOnClickListener }
                if (courier && phoneKey(phone.text.toString()).length < 10) { phone.error = "Нужен телефон, чтобы клиент мог позвонить"; return@setOnClickListener }
                if (v.isNotEmpty() && !v.startsWith("https://")) { url.error = "Адрес должен начинаться с https://"; return@setOnClickListener }
                if (courier) prefs.edit().putString("name", n).putString("my_phone", phone.text.toString().trim()).apply()
                if (v == store.baseUrl) { d.dismiss(); if (courier && first && !shift) toggleShift(); return@setOnClickListener }
                if (v.isEmpty()) { applyDb(v); toast("Общая база отключена"); d.dismiss(); return@setOnClickListener }
                val btn = d.getButton(AlertDialog.BUTTON_POSITIVE); btn.isEnabled = false; btn.text = "Проверяю…"
                io.execute {
                    val err = store.probe(v)
                    ui.post {
                        btn.isEnabled = true; btn.text = "Сохранить"
                        if (err == null) { applyDb(v); toast("База подключена ✓"); d.dismiss(); if (courier && first && !shift) toggleShift() }
                        else url.error = "Не получилось подключиться: $err"
                    }
                }
            }
        }
        d.show()
    }

    private fun applyDb(v: String) {
        store.baseUrl = v; knownNew = null; loaded = false; lastSig = ""; writeGen++
        orders = emptyList(); render(); refresh()
    }
}
