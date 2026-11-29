package ru.kurer.app

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.text.Editable
import android.text.TextWatcher
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.Executors

/**
 * ARGEDA palettes. Each app has a light and a dark theme; the brand accent stays:
 * violet for the client app, lime for the courier app.
 */
class Palette(courier: Boolean, val dark: Boolean) {
    private fun pick(light: Long, darkV: Long) = (if (dark) darkV else light).toInt()
    val bg = pick(0xFFF4F3FA, 0xFF0C0A1C)
    val card = pick(0xFFFFFFFF, 0xFF161331)
    val field = pick(0xFFF0EEF8, 0xFF0C0A1C)
    val ink = pick(0xFF120F2E, 0xFFF1EFFF)
    val muted = pick(0xFF6B6790, 0xFF9A95C0)
    val line = pick(0xFFE4E1F2, 0xFF272250)
    // button gradient
    val accent = if (courier) 0xFFC6F24E.toInt() else pick(0xFF5B3DF5, 0xFF7B5CFF)
    val accent2 = if (courier) 0xFF8FE04A.toInt() else pick(0xFF8C5BFF, 0xFFA07BFF)
    val onAccent = if (courier) 0xFF120F2E.toInt() else Color.WHITE
    /** Accent used for text and thin lines: must stay readable on bg. */
    val accentInk = if (courier) pick(0xFF4C7A00, 0xFFC6F24E) else pick(0xFF5B3DF5, 0xFFB9A8FF)
    val soft = if (courier) pick(0xFFEFF8D6, 0xFF221E45) else pick(0xFFEEE9FF, 0xFF221E45)
    val link = pick(0xFF5B3DF5, 0xFFB9AEFF)
    val ok = pick(0xFF14936A, 0xFF6EE7A8)
    val okSoft = pick(0xFFE4F7EF, 0xFF15352C)
    val bad = pick(0xFFD03A2A, 0xFFFF8080)
    val warn = pick(0xFFFFF4DC, 0xFF2A2440)
    val star = 0xFFFFB21F.toInt()
    val lime = 0xFFC6F24E.toInt()
    val hero = if (dark) intArrayOf(0xFF3A2C8C.toInt(), 0xFF120E2E.toInt())
               else if (courier) intArrayOf(0xFF4A3AB0.toInt(), 0xFF1E1650.toInt()) else intArrayOf(0xFF8C5BFF.toInt(), 0xFF3B22C9.toInt())
}

class MainActivity : Activity() {
    private val courier = ROLE == "courier"
    private lateinit var c: Palette
    /** Writes and other user actions. */
    private val io = Executors.newSingleThreadExecutor()
    /** List loads: their own thread, at most one in flight, so a slow network can't pile them up in front of writes. */
    private val net = Executors.newSingleThreadExecutor()
    private var loading = false
    private var loadAgain = false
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
    /** Warns when notifications are off or the phone may stop the app in the background. */
    private lateinit var alertBanner: TextView
    private lateinit var updBanner: TextView
    private var update: Updater.Info? = null
    private var downloading = false
    private var pendingInstall = false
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
    private var addrChips: LinearLayout? = null
    private var due = 0L
    private var dueChip = 0
    private var pay = "cash"
    private var dueChips: List<TextView> = emptyList()
    private var payChips: List<TextView> = emptyList()
    /** Unsent chat text per order, kept across list rebuilds. */
    private val drafts = HashMap<String, String>()
    /** Orders whose whole chat history is shown, not only the last messages. */
    private val openChats = HashSet<String>()
    private var focusedChat: String? = null
    private var tab = 0
    private var tabChosen = false
    private val tabViews = mutableListOf<TextView>()
    private val tabNames = mutableListOf<String>()
    private var formSection: View? = null
    private lateinit var ordersSection: LinearLayout
    private val courierBoxes = mutableListOf<LinearLayout>()
    /** Illustrations from assets, decoded once. */
    private val bitmaps = HashMap<String, Bitmap?>()
    /** Cards that already played their entry animation. */
    private val entered = HashSet<String>()
    private var onboarding: Dialog? = null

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
        c = Palette(courier, isDark())
        window.statusBarColor = c.bg
        window.navigationBarColor = c.bg
        if (!c.dark && Build.VERSION.SDK_INT >= 23) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        setContentView(buildScreen())
        prefs.getString("addr", null)?.let { fAddr?.setText(it) }
        prefs.getString("phone", null)?.let { fPhone?.setText(it) }
        state?.let { restoreState(it) }
        askNotificationPermission()
        if (courier) {
            if (shift && myName.isNotEmpty()) Watcher.start(this)
            updateShift()
        }
        ui.post {
            if (!prefs.getBoolean("onboarded", false)) showOnboarding()
            else if (courier && myName.isEmpty()) openSettings(first = true)
        }
    }

    override fun onDestroy() { onboarding?.dismiss(); onboarding = null; super.onDestroy() }

    /** The screen is rebuilt on rotation and theme switch: keep what the person typed. */
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("f_what", fWhat?.text?.toString()); out.putString("f_addr", fAddr?.text?.toString())
        out.putString("f_phone", fPhone?.text?.toString()); out.putString("f_budget", fBudget?.text?.toString())
        out.putString("f_note", fNote?.text?.toString())
        out.putLong("f_due", due); out.putInt("f_due_chip", dueChip); out.putString("f_pay", pay)
        out.putInt("tab", tab); out.putBoolean("tab_chosen", tabChosen)
        out.putString("drafts", JSONObject(drafts as Map<*, *>).toString())
        out.putStringArrayList("open_chats", ArrayList(openChats))
    }

    private fun restoreState(st: Bundle) {
        if (!courier) {
            st.getString("f_what")?.let { fWhat?.setText(it) }; st.getString("f_addr")?.let { fAddr?.setText(it) }
            st.getString("f_phone")?.let { fPhone?.setText(it) }; st.getString("f_budget")?.let { fBudget?.setText(it) }
            st.getString("f_note")?.let { fNote?.setText(it) }
            val d = st.getLong("f_due", 0L); val chip = st.getInt("f_due_chip", 0)
            if (d > System.currentTimeMillis() && chip > 0) setDue(d, chip) else setDue(0L, 0)
            st.getString("f_pay")?.let { k -> if (k in PAY) { pay = k; markChips(payChips, PAY.keys.indexOf(k)) } }
        }
        tabChosen = st.getBoolean("tab_chosen", false); selectTab(st.getInt("tab", 0))
        try { val j = JSONObject(st.getString("drafts") ?: "{}"); j.keys().forEach { drafts[it] = j.getString(it) } } catch (e: Exception) { }
        st.getStringArrayList("open_chats")?.let { openChats += it }
    }

    /** "system" (default) follows the phone setting; "light" / "dark" are forced. */
    private val theme get() = prefs.getString("theme", "system") ?: "system"
    private fun isDark() = when (theme) {
        "dark" -> true
        "light" -> false
        else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    private fun themeIcon() = when (theme) { "dark" -> "🌙"; "light" -> "☀"; else -> "◐" }

    private fun cycleTheme() {
        val next = when (theme) { "system" -> "light"; "light" -> "dark"; else -> "system" }
        prefs.edit().putString("theme", next).commit()
        toast(when (next) { "light" -> "Светлая тема"; "dark" -> "Тёмная тема"; else -> "Тема как в телефоне" })
        recreate()
    }

    override fun onResume() {
        super.onResume(); Watcher.appVisible = true; polling = true; tick(); updateAlerts()
        if (pendingInstall && Updater.canInstall(this)) { pendingInstall = false; install() }
        else if (System.currentTimeMillis() - prefs.getLong("upd_checked", 0) > 3 * 3600_000L) checkUpdate(false)
    }

    // ---------------- updates ----------------

    private fun checkUpdate(manual: Boolean) {
        io.execute {
            val r = try { Result.success(Updater.check(this)) } catch (e: Exception) { Result.failure(e) }
            ui.post {
                val info = r.getOrNull()
                if (info != null) { update = info; showUpdBanner() }
                if (manual) toast(when {
                    r.isFailure -> "Не удалось проверить обновления. Проверьте интернет."
                    info == null -> "У вас последняя версия ${Updater.installedName(this)}"
                    else -> "Доступна версия ${info.name}"
                })
            }
        }
    }

    private fun showUpdBanner(text: String? = null) {
        val u = update ?: return
        updBanner.visibility = View.VISIBLE
        updBanner.text = text ?: ("⬆ Доступна новая версия ${u.name}" + (if (u.notes.isNotEmpty()) "\n${u.notes}" else "") + "\nНажмите, чтобы обновить")
    }

    private fun startUpdate() {
        val u = update ?: return
        if (downloading) return
        val f = Updater.apkFile(this)
        @Suppress("DEPRECATION")
        val ready = f.exists() && packageManager.getPackageArchiveInfo(f.path, 0)?.versionCode == u.code
        if (ready) { install(); return }
        downloading = true; showUpdBanner("⬇ Скачиваю обновление ${u.name}…")
        io.execute {
            val err = try { Updater.download(this, u) { p -> ui.post { showUpdBanner("⬇ Скачиваю обновление ${u.name}… $p%") } }; null } catch (e: Exception) { e.message ?: "ошибка" }
            ui.post {
                downloading = false
                if (err != null) { showUpdBanner("⚠ Не удалось скачать обновление ($err). Нажмите, чтобы попробовать ещё раз"); return@post }
                showUpdBanner("✓ Обновление ${u.name} скачано. Нажмите, чтобы установить")
                install()
            }
        }
    }

    private fun install() {
        if (!Updater.canInstall(this)) {
            dialog().setTitle("Разрешите установку обновлений")
                .setMessage("Android попросит один раз разрешить этому приложению устанавливать обновления. Включите переключатель и вернитесь назад.")
                .setPositiveButton("Открыть настройки") { _, _ -> pendingInstall = true; open(Updater.allowInstallsIntent(this)) }
                .setNegativeButton("Позже", null).show()
            return
        }
        open(Updater.installIntent(this, Updater.apkFile(this)))
    }

    override fun onPause() { super.onPause(); Watcher.appVisible = false; polling = false; ui.removeCallbacks(tickR) }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        val p = "android.permission.POST_NOTIFICATIONS"
        if (checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("asked_notif", false)) {
            prefs.edit().putBoolean("asked_notif", true).apply()
            requestPermissions(arrayOf(p), 7)
        }
    }

    private fun notificationsOn(): Boolean = try {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (Build.VERSION.SDK_INT >= 24) nm.javaClass.getMethod("areNotificationsEnabled").invoke(nm) as Boolean else true
    } catch (e: Exception) { true }

    private fun batteryFree(): Boolean = Build.VERSION.SDK_INT < 23 ||
        (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName)

    /** Shown at the top of the screen, re-checked every time the app comes back. */
    private fun updateAlerts() {
        if (!::alertBanner.isInitialized) return
        val needWatch = if (courier) shift else mine(orders).any { it.step < 4 }
        when {
            !notificationsOn() -> {
                alertBanner.text = if (courier) "⚠ Уведомления выключены: вы не узнаете о новых заказах, пока приложение свёрнуто. Нажмите, чтобы включить."
                                   else "⚠ Уведомления выключены: вы не узнаете, когда курьер примет заказ. Нажмите, чтобы включить."
                alertBanner.setOnClickListener {
                    open(Intent("android.settings.APP_NOTIFICATION_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", packageName)
                        .putExtra("app_package", packageName).putExtra("app_uid", applicationInfo.uid))
                }
                alertBanner.visibility = View.VISIBLE
            }
            courier && needWatch && !batteryFree() -> {
                alertBanner.text = "Телефон может выключать приложение в фоне, и заказы будут приходить с опозданием. Нажмите и выберите для «${applicationInfo.loadLabel(packageManager)}» «Не экономить заряд». На Xiaomi также включите «Автозапуск»."
                alertBanner.setOnClickListener { open(Intent("android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS")) }
                alertBanner.visibility = View.VISIBLE
            }
            else -> alertBanner.visibility = View.GONE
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
        if (loading) { loadAgain = true; return }
        loading = true; loadAgain = false
        val gen = writeGen
        net.execute {
            val r = try { Result.success(store.all()) } catch (e: Exception) { Result.failure(e) }
            ui.post {
                loading = false
                if (gen == writeGen) onOrders(r.getOrNull(), if (r.isFailure) "нет интернета или база недоступна" else null)
                if (loadAgain || gen != writeGen) refresh()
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
                Watcher.takeNewMsgs(this, all.filter { it.step in 1..3 && it.courierId == deviceId }).lastOrNull()?.let { (o, m) ->
                    toast("Клиент (№${o.num}): ${m.t}"); buzz(longArrayOf(0, 120, 80, 120))
                }
            } else {
                val seen = Watcher.seenSteps(this)
                var changed: Order? = null
                mine(all).forEach { o -> val was = seen.optInt(o.id, -1); if (was >= 0 && was != o.step) changed = o; seen.put(o.id, o.step) }
                Watcher.saveSeenSteps(this, seen)
                changed?.let { toast("Заказ №${it.num}: ${Watcher.statusText(it)}"); buzz(longArrayOf(0, 120)) }
                Watcher.takeNewMsgs(this, mine(all).filter { it.step < 4 }).lastOrNull()?.let { (_, m) ->
                    toast("Курьер: ${m.t}"); buzz(longArrayOf(0, 120, 80, 120))
                }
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
        pressable(this)
    }

    private fun ghost(label: String, color: Int = c.muted, onClick: () -> Unit) = Button(this).apply {
        text = label; setAllCaps(false); textSize = 15f; setTextColor(color)
        background = round(Color.TRANSPARENT, 14, c.line); stateListAnimator = null; minHeight = dp(46); setOnClickListener { onClick() }
        pressable(this)
    }

    private fun label(s: String) = text(s.uppercase(), 12f, c.muted, true).apply { letterSpacing = 0.05f }

    private fun field(hint: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, lines: Int = 1) = EditText(this).apply {
        this.hint = hint; setHintTextColor(c.muted); setTextColor(c.ink); textSize = 16f; inputType = type
        background = round(c.field, 14, if (c.dark) c.line else null); setPadding(dp(14), dp(12), dp(14), dp(12))
        if (lines > 1) { minLines = lines; gravity = Gravity.TOP or Gravity.START; inputType = type or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        else imeOptions = EditorInfo.IME_ACTION_NEXT
    }

    private fun labeled(name: String, v: View) = vbox(6).apply { addView(label(name)); addView(v) }

    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun dialog() = AlertDialog.Builder(this,
        if (c.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    /** An illustration from assets (null if missing). */
    private fun img(name: String): Bitmap? = bitmaps.getOrPut(name) {
        try { assets.open("$name.jpg").use { BitmapFactory.decodeStream(it) } } catch (e: Exception) {
            // fallback: read the file straight from the APK (also how the tests find it)
            try { javaClass.classLoader?.getResourceAsStream("assets/$name.jpg")?.use { BitmapFactory.decodeStream(it) } } catch (e2: Exception) { null }
        }
    }

    /** Illustration on a white rounded plate: the pictures are drawn on white, so they look right in both themes. */
    private fun art(name: String, radius: Int = 18) = ImageView(this).apply {
        img(name)?.let { setImageBitmap(it) }
        scaleType = ImageView.ScaleType.CENTER_CROP; adjustViewBounds = true
        background = round(Color.WHITE, radius); clipToOutline = true
    }

    /** Small "press" feedback: the view shrinks a little under the finger. */
    private fun <T : View> pressable(v: T): T {
        v.setOnTouchListener { x, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> x.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> x.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
        return v
    }

    /** Cards slide up and fade in the first time they appear. */
    private fun enter(v: View, key: String, i: Int = 0): View {
        if (entered.add(key)) {
            v.alpha = 0f; v.translationY = dpf(18)
            v.animate().alpha(1f).translationY(0f).setStartDelay(40L * i.coerceAtMost(6)).setDuration(320).start()
        }
        return v
    }

    private fun buildScreen(): View {
        val root = vbox(16).apply { setPadding(dp(16), dp(14), dp(16), dp(40)) }

        // header
        val header = hbox(12).apply { setGravity(Gravity.CENTER_VERTICAL) }
        header.addView(ImageView(this).apply {
            try { setImageDrawable(packageManager.getApplicationIcon(applicationInfo)) } catch (e: Exception) { }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(vbox(0).apply {
            addView(text("ARGEDA", 20f, c.ink, true).apply { letterSpacing = 0.18f })
            addView(text(if (courier) "курьер по городу · для курьера" else "курьер по городу", 12f, c.muted, true))
        }, weight())
        header.addView(text(themeIcon(), 19f, c.ink).apply {
            gravity = Gravity.CENTER; background = round(c.card, 14, c.line); setOnClickListener { cycleTheme() }
            contentDescription = "Тема оформления"
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(text("⚙", 20f, c.muted).apply {
            gravity = Gravity.CENTER; background = round(c.card, 14, c.line); setOnClickListener { openSettings() }
            contentDescription = "Настройки"
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(header)

        dbBanner = text("Общая база заказов не подключена: заказы видны только на этом телефоне. Нажмите, чтобы подключить.", 14f, c.ink).apply {
            background = round(c.warn, 16); setPadding(dp(14), dp(12), dp(14), dp(12)); setOnClickListener { openSettings() }
        }
        root.addView(dbBanner)

        alertBanner = text("", 14f, c.ink).apply {
            background = round(c.warn, 16, c.bad); setPadding(dp(14), dp(12), dp(14), dp(12)); visibility = View.GONE
        }
        root.addView(alertBanner)
        updBanner = text("", 14f, c.onAccent, true).apply {
            background = grad(intArrayOf(c.accent, c.accent2), 16, GradientDrawable.Orientation.LEFT_RIGHT)
            setPadding(dp(14), dp(12), dp(14), dp(12)); visibility = View.GONE; setOnClickListener { startUpdate() }
        }
        root.addView(updBanner)

        root.addView(hero(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (courier) 190 else 180)))

        if (courier) {
            val stats = hbox(8)
            fun stat(caption: String, hot: Boolean): TextView {
                val n = text("0", 26f, if (hot) c.accentInk else c.ink, true)
                stats.addView(vbox(0).apply {
                    background = round(c.card, 18, c.line); setPadding(dp(14), dp(12), dp(14), dp(12))
                    addView(n); addView(text(caption, 12f, c.muted, true))
                }, weight())
                return n
            }
            stNew = stat("новых", true); stWork = stat("у меня", false); stToday = stat("за сегодня", false)
            root.addView(stats)
            root.addView(tabs(listOf("Новые", "Мои", "Готово")), full())
            status = text("Загружаю заказы…", 13f, c.muted)
            root.addView(status)
            list = vbox(12)
            root.addView(list, full())
        } else {
            root.addView(tabs(listOf("Новый заказ", "Мои заказы")), full())
            formSection = vbox(16).apply {
                addView(categories())
                formCard = orderForm()
                addView(formCard)
            }
            root.addView(formSection, full())
            ordersSection = vbox(12)
            status = text("", 13f, c.bad).apply { visibility = View.GONE }
            ordersSection.addView(status)
            list = vbox(12)
            ordersSection.addView(list, full())
            root.addView(ordersSection, full())
        }
        selectTab(0)

        scroll = ScrollView(this).apply { setBackgroundColor(c.bg); isFillViewport = true; addView(root) }
        return scroll
    }

    /** Segmented control under the hero. */
    private fun tabs(names: List<String>): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = round(c.card, 16, c.line); setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        tabNames.clear(); tabNames += names
        names.forEachIndexed { i, n ->
            val t = text(n, 14f, c.muted, true).apply {
                gravity = Gravity.CENTER; setPadding(dp(6), dp(11), dp(6), dp(11))
                setOnClickListener { tabChosen = true; selectTab(i) }
            }
            tabViews += t; bar.addView(t, weight())
        }
        return bar
    }

    private fun selectTab(i: Int) {
        val changed = i != tab
        tab = i
        tabViews.forEachIndexed { j, t ->
            t.background = if (j == i) grad(intArrayOf(c.accent, c.accent2), 12, GradientDrawable.Orientation.LEFT_RIGHT) else null
            t.setTextColor(if (j == i) c.onAccent else c.muted)
        }
        if (courier) courierBoxes.forEachIndexed { j, b -> b.visibility = if (j == i) View.VISIBLE else View.GONE }
        else {
            formSection?.visibility = if (i == 0) View.VISIBLE else View.GONE
            if (::ordersSection.isInitialized) ordersSection.visibility = if (i == 1) View.VISIBLE else View.GONE
        }
        if (changed) {
            val shown = if (courier) courierBoxes.getOrNull(i) else if (i == 0) formSection else if (::ordersSection.isInitialized) ordersSection else null
            shown?.apply { alpha = 0f; translationY = dpf(10); animate().alpha(1f).translationY(0f).setDuration(220).start() }
        }
    }

    private fun tabLabel(i: Int, n: Int) { tabViews.getOrNull(i)?.text = if (n > 0) "${tabNames[i]} · $n" else tabNames[i] }

    private fun hero(): View {
        val frame = FrameLayout(this).apply { background = grad(c.hero, 24, GradientDrawable.Orientation.TR_BL); clipToOutline = true }
        val pic = img("banner-$ROLE")
        if (pic != null) {
            frame.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(pic) }, FrameLayout.LayoutParams(-1, -1))
            // darken the left side, where the text sits, so it stays readable on any picture
            frame.addView(View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(if (courier) 0xCC0C0A1C.toInt() else 0xAA2A1690.toInt(), 0x00000000))
            }, FrameLayout.LayoutParams(-1, -1))
        } else {
            // no picture bundled: big ARGEDA "A" mark on the gradient
            frame.addView(text("A", 210f, 0x22FFFFFF, true).apply {
                includeFontPadding = false; setPadding(0, 0, dp(10), 0)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        }
        frame.addView(View(this).apply { background = round(c.lime, 999) },
            FrameLayout.LayoutParams(dp(54), dp(6), Gravity.TOP or Gravity.START).apply { setMargins(dp(18), dp(20), 0, 0) })
        frame.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0x66000000))
        }, FrameLayout.LayoutParams(-1, -1))
        val box = vbox(4).apply { setPadding(dp(18), dp(18), dp(18), dp(18)) }
        heroTitle = text(if (courier) "Смена открыта" else greeting() + "\nКупим и привезём", 24f, Color.WHITE, true).apply {
            setShadowLayer(dpf(6), 0f, dpf(1), 0x66000000)
        }
        heroSub = text(if (courier) "" else "Напишите, что нужно, курьер сделает", 14f, 0xEEFFFFFF.toInt()).apply {
            setShadowLayer(dpf(4), 0f, dpf(1), 0x66000000); maxWidth = dp(230)
        }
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

    private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> "Доброе утро!"; in 12..17 -> "Добрый день!"; in 18..22 -> "Добрый вечер!"; else -> "Доброй ночи!"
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
        updateShift(); updateAlerts()
    }

    private fun categories(): View {
        val box = vbox(10)
        box.addView(text("Что привезти?", 17f, c.ink, true))
        val row = hbox(8)
        val tiles = mutableListOf<LinearLayout>()
        listOf(Triple("cat-food", "Продукты", "Купи хлеб и мороженое"), Triple("cat-pharmacy", "Аптека", "Купи в аптеке: "),
            Triple("cat-parcel", "Посылка", "Забери посылку и привези: "), Triple("cat-other", "Другое", "")).forEach { (pic, name, fill) ->
            val t = vbox(6).apply {
                setGravity(Gravity.CENTER_HORIZONTAL); background = round(c.card, 20, c.line); setPadding(dp(6), dp(6), dp(6), dp(10))
                contentDescription = name
                addView(art(pic, 16), LinearLayout.LayoutParams(-1, -2))
                addView(text(name, 13f, c.ink, true).apply { gravity = Gravity.CENTER }, full())
            }
            t.setOnClickListener {
                tiles.forEach { x -> x.background = round(if (x === t) c.soft else c.card, 20, if (x === t) c.accentInk else c.line) }
                fWhat?.apply { setText(fill); setSelection(text.length); requestFocus() }
            }
            tiles += pressable(t); row.addView(t, weight())
        }
        box.addView(row, full())
        return box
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
        addrChips = hbox(6)
        form.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(addrChips) })
        fillAddrChips()
        fPhone = field("+7 900 000-00-00", InputType.TYPE_CLASS_PHONE)
        fBudget = field("500", InputType.TYPE_CLASS_NUMBER)
        val row = hbox(12)
        row.addView(labeled("Телефон", fPhone!!), weight())
        row.addView(labeled("Бюджет, ₽", fBudget!!), weight())
        form.addView(row)
        fNote = field("Например: хлеб чёрный, пломбир")
        form.addView(labeled("Комментарий", fNote!!))
        val dueRow = hbox(6)
        val dueOpts = listOf("Как можно скорее" to 0L, "Через час" to 3600_000L, "Через 2 часа" to 7200_000L, "Ко времени…" to -1L)
        dueChips = dueOpts.map { (name, off) ->
            chip(name) {
                when {
                    off == 0L -> setDue(0L, 0)
                    off > 0 -> setDue(System.currentTimeMillis() + off, dueOpts.indexOfFirst { it.second == off })
                    else -> pickTime()
                }
            }.also { dueRow.addView(it) }
        }
        form.addView(labeled("Когда доставить", HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(dueRow) }))
        val payRow = hbox(6)
        payChips = PAY.entries.map { (k, name) -> chip(name) { pay = k; markChips(payChips, PAY.keys.indexOf(k)) }.also { payRow.addView(it) } }
        form.addView(labeled("Оплата покупок", payRow))
        markChips(dueChips, 0); markChips(payChips, 0)
        lateinit var send: Button
        send = primary("Отправить курьеру") { submit(send) }
        form.addView(send, full())
        return form
    }

    private fun chip(s: String, onClick: () -> Unit) = text(s, 14f, c.ink, true).apply {
        background = round(c.field, 999, c.line); setPadding(dp(14), dp(8), dp(14), dp(8)); setOnClickListener { onClick() }
        pressable(this)
    }

    private fun markChips(chips: List<TextView>, sel: Int) = chips.forEachIndexed { i, t ->
        t.background = round(if (i == sel) c.soft else c.field, 999, if (i == sel) c.accentInk else c.line)
        t.setTextColor(if (i == sel) c.accentInk else c.ink)
    }

    private fun setDue(t: Long, chipIdx: Int) {
        due = t; dueChip = chipIdx; markChips(dueChips, chipIdx)
        if (chipIdx == 3) dueChips[3].text = "Ко времени: " + hhmm(t) else dueChips[3].text = "Ко времени…"
    }

    private fun pickTime() {
        val cal = Calendar.getInstance().apply { add(Calendar.HOUR_OF_DAY, 1) }
        TimePickerDialog(this, { _, h, m ->
            val t = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0) }
            if (t.timeInMillis < System.currentTimeMillis()) t.add(Calendar.DAY_OF_YEAR, 1)
            setDue(t.timeInMillis, 3)
        }, cal.get(Calendar.HOUR_OF_DAY), 0, true).show()
    }

    private fun hhmm(t: Long): String {
        val k = Calendar.getInstance().apply { timeInMillis = t }
        val today = Calendar.getInstance().get(Calendar.DAY_OF_YEAR) == k.get(Calendar.DAY_OF_YEAR)
        return (if (today) "" else "завтра ") + String.format("%02d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
    }

    private fun dueText(o: Order) = if (o.due > 0) "🕑 Доставить к ${hhmm(o.due)}" else "⚡ Как можно скорее"

    private fun savedAddrs(): List<String> = try {
        val a = JSONArray(prefs.getString("addrs", "[]")); (0 until a.length()).map { a.getString(it) }
    } catch (e: Exception) { emptyList() }

    private fun rememberAddr(addr: String) {
        val l = (listOf(addr) + savedAddrs().filter { it != addr }).take(4)
        prefs.edit().putString("addrs", JSONArray(l).toString()).apply(); fillAddrChips()
    }

    private fun fillAddrChips() {
        val box = addrChips ?: return
        box.removeAllViews()
        savedAddrs().forEach { a -> box.addView(chip("📍 $a") { fAddr?.setText(a); fAddr?.setSelection(a.length) }) }
        (box.parent as? View)?.visibility = if (box.childCount == 0) View.GONE else View.VISIBLE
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
        val items = parseItems(what).ifEmpty { listOf(Item(what, false)) }  // errands ("забери…") stay one item
        val o = Order("", newOrderNum(), what, items, addr, phone,
            fBudget!!.text.toString().toIntOrNull() ?: 0, fNote!!.text.toString().trim(), 0, System.currentTimeMillis(), deviceId,
            due = due, pay = pay)
        btn.isEnabled = false; btn.text = "Отправляю…"
        writeGen++
        io.execute {
            val err = try { store.add(o); null } catch (e: Exception) { e.message ?: "ошибка" }
            ui.post {
                btn.isEnabled = true; btn.text = "Отправить курьеру"
                if (err == null) {
                    prefs.edit().putString("addr", addr).putString("phone", phone).apply()
                    rememberAddr(addr); setDue(0L, 0)
                    fWhat!!.setText(""); fNote!!.setText(""); fBudget!!.setText("")
                    listOf(fWhat, fAddr, fPhone).forEach { it?.error = null }
                    toast("Заказ №${o.num} отправлен. Сообщим, когда курьер примет его.")
                    Watcher.start(this)
                    refresh()
                    tabChosen = true; selectTab(1); scroll.smoothScrollTo(0, 0)
                } else toast("Не удалось отправить заказ. Проверьте интернет и попробуйте ещё раз.")
            }
        }
    }

    /** Fill the form with an old order, so the client can send it again in one tap. */
    private fun repeatOrder(o: Order) {
        fWhat?.setText(o.what); fAddr?.setText(o.addr); fPhone?.setText(o.phone)
        fBudget?.setText(if (o.budget > 0) o.budget.toString() else ""); fNote?.setText(o.note)
        pay = o.pay; markChips(payChips, PAY.keys.indexOf(o.pay).coerceAtLeast(0)); setDue(0L, 0)
        tabChosen = true; selectTab(0)
        ui.post { scroll.smoothScrollTo(0, formSection?.top ?: 0) }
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
            bars.addView(View(this).apply { background = round(if (i <= o.step) (if (o.step == 4) c.ok else c.accentInk) else c.line, 3) }, LinearLayout.LayoutParams(0, dp(6), 1f))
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
        val active = mine.filter { it.step < 4 }
        tabLabel(1, active.size)
        if (loaded && !tabChosen) { tabChosen = true; if (active.isNotEmpty()) selectTab(1) }
        if (mine.isEmpty()) {
            list.addView(if (loaded) emptyArt("Заказов пока нет. Откройте «Новый заказ» и напишите поручение, например «купи хлеб и мороженое».") else empty("Загружаю ваши заказы…"), full())
            if (loaded) list.addView(primary("Сделать заказ") { tabChosen = true; selectTab(0) }, full())
            return
        }
        val done = mine.filter { it.step == 4 }
        if (active.isEmpty()) list.addView(empty("Активных заказов нет"))
        active.forEachIndexed { i, o -> list.addView(enter(clientCard(o), "c" + o.id, i), full()) }
        if (done.isNotEmpty()) {
            list.addView(section("История · ${done.size}"))
            val shown = if (showAllHistory) done else done.take(3)
            shown.forEachIndexed { i, o -> list.addView(enter(clientDoneCard(o), "d" + o.id, i), full()) }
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
        if (o.receipt > 0) lines += "Сумма по чеку: ${o.receipt} ₽ · ${PAY[o.pay]?.lowercase() ?: ""}"
        else if (o.budget > 0) lines += "Бюджет: до ${o.budget} ₽"
        lines += dueText(o)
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
            k.addView(chat(o, listOf("Можно замену", "Позвоните мне", "Жду у подъезда", "Спасибо!")), full())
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
        tabLabel(0, fresh.size); tabLabel(1, myActive.size); tabLabel(2, doneToday.size)
        courierBoxes.clear()
        val boxNew = vbox(12); val boxMine = vbox(12); val boxDone = vbox(12)
        courierBoxes += listOf(boxNew, boxMine, boxDone)
        listOf(boxNew, boxMine, boxDone).forEach { list.addView(it, full()) }

        boxNew.addView(section("Новые заказы" + if (fresh.isNotEmpty()) " · ${fresh.size}" else ""))
        if (fresh.isEmpty()) boxNew.addView(if (loaded) emptyArt("Новых заказов нет. Как только клиент отправит поручение, оно появится здесь.") else empty("Загружаю заказы…"), full())
        fresh.sortedBy { it.time }.forEachIndexed { i, o -> boxNew.addView(enter(courierCard(o), "n" + o.id, i), full()) }

        boxMine.addView(section("Мои заказы · ${myActive.size}"))
        if (myActive.isEmpty()) boxMine.addView(emptyArt("Сейчас у вас нет заказов. Возьмите заказ во вкладке «Новые»."), full())
        myActive.sortedBy { it.time }.forEachIndexed { i, o -> boxMine.addView(enter(courierCard(o), "m" + o.id, i), full()) }

        val weekStart = dayStart - 6 * 86_400_000L
        val doneWeek = orders.filter { it.step == 4 && it.courierId == deviceId && (if (it.doneAt > 0) it.doneAt else it.time) >= weekStart }
        val sum = doneToday.sumOf { it.receipt }
        boxDone.addView(section("Выполнено сегодня · ${doneToday.size}" + if (sum > 0) " · по чекам $sum ₽" else ""))
        boxDone.addView(weekCard(doneWeek, dayStart), full())
        if (doneToday.isEmpty()) boxDone.addView(empty("Сегодня пока нет доставленных заказов"))
        val rated = doneToday.filter { it.rating > 0 }
        if (rated.isNotEmpty()) boxDone.addView(text("Средняя оценка: " + String.format("%.1f", rated.map { it.rating }.average()) + " ★ · ${rated.size} " + plural(rated.size, "оценка", "оценки", "оценок"), 14f, c.star, true))
        doneToday.take(30).forEach { o ->
            boxDone.addView(card(6).apply {
                addView(head(o), full()); addView(text(o.what, 16f, c.ink, true))
                if (o.receipt > 0) addView(text("По чеку: ${o.receipt} ₽", 13f, c.muted))
                if (o.rating > 0) addView(text("Оценка клиента: ${stars(o.rating)}", 13f, c.star, true))
            }, full())
        }
        if (loaded && !tabChosen) { tabChosen = true; tab = if (myActive.isNotEmpty()) 1 else 0 }
        selectTab(tab)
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
            dueText(o),
            "💳 Оплата: ${PAY[o.pay]?.lowercase() ?: "наличными"}",
            if (o.budget > 0) "Бюджет клиента: до ${o.budget} ₽" else null,
            if (o.receipt > 0) "По чеку: ${o.receipt} ₽, взять с клиента" else null,
            if (o.note.isNotEmpty()) "💬 ${o.note}" else null)
        if (extra.isNotEmpty()) k.addView(text(extra.joinToString("\n"), 15f, c.muted))
        if (o.step >= 1) k.addView(chat(o, listOf("Я в магазине", "Чего-то нет, что взять вместо?", "Буду через 10 минут", "Я на месте")), full())
        k.addView(track(o), full())
        k.addView(primary(NEXT[o.step]) { advance(o) }, full())
        if (o.step in 1..2) k.addView(ghost("Отказаться от заказа") { refuse(o) }, full())
        return k
    }

    /** Chat between the client and the courier inside one order. */
    private fun chat(o: Order, quick: List<String>): View {
        val box = vbox(8).apply { background = round(c.bg, 16); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        box.addView(label("💬 Чат с " + if (courier) "клиентом" else "курьером"))
        val shown = if (o.id in openChats) o.msgs else o.msgs.takeLast(6)
        if (o.msgs.size > shown.size) box.addView(text("Показать всю переписку (${o.msgs.size})", 13f, c.link, true).apply {
            setPadding(0, dp(2), 0, dp(2)); setOnClickListener { openChats += o.id; lastSig = ""; render() }
        })
        if (shown.isEmpty()) box.addView(text(if (courier) "Напишите клиенту, если чего-то нет или нужна замена" else "Здесь можно написать курьеру", 13f, c.muted))
        shown.forEach { m ->
            val mine = m.from == ROLE
            val bubble = text(m.t, 15f, if (mine) c.onAccent else c.ink).apply {
                background = if (mine) grad(intArrayOf(c.accent, c.accent2), 16, GradientDrawable.Orientation.LEFT_RIGHT) else round(c.card, 16, c.line)
                setPadding(dp(12), dp(8), dp(12), dp(8)); maxWidth = dp(260)
            }
            val time = text(hhmm(m.time), 11f, c.muted)
            box.addView(vbox(2).apply {
                setGravity(if (mine) Gravity.END else Gravity.START)
                addView(bubble, LinearLayout.LayoutParams(-2, -2)); addView(time, LinearLayout.LayoutParams(-2, -2))
            }, full())
        }
        val q = hbox(6)
        quick.forEach { t -> q.addView(chip(t) { sendMsg(o, t) }) }
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(q) })
        val row = hbox(8).apply { setGravity(Gravity.CENTER_VERTICAL) }
        val input = field("Сообщение…").apply {
            setText(drafts[o.id] ?: ""); imeOptions = EditorInfo.IME_ACTION_SEND
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {}
                override fun afterTextChanged(e: Editable?) { drafts[o.id] = e?.toString() ?: "" }
            })
            setOnFocusChangeListener { _, f -> if (f) focusedChat = o.id else if (focusedChat == o.id) focusedChat = null }
            setOnEditorActionListener { v, _, _ -> sendMsg(o, v.text.toString()); true }
        }
        row.addView(input, weight())
        row.addView(text("➤", 20f, c.onAccent, true).apply {
            gravity = Gravity.CENTER; background = grad(intArrayOf(c.accent, c.accent2), 14); contentDescription = "Отправить"
            setOnClickListener { sendMsg(o, input.text.toString()) }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        box.addView(row, full())
        if (focusedChat == o.id) ui.post { input.requestFocus(); input.setSelection(input.text.length) }
        return box
    }

    private fun sendMsg(o: Order, raw: String) {
        val t = raw.trim(); if (t.isEmpty()) return
        val m = Msg(ROLE, t, System.currentTimeMillis())
        drafts.remove(o.id)
        // my own message is not "incoming", so seen counters stay right
        change(o.id, { it.copy(msgs = it.msgs + m) }) { store.addMsg(o.id, m) }
    }

    /** Empty list: the sleepy-scooter picture with a hint under it. */
    private fun emptyArt(s: String) = vbox(12).apply {
        setGravity(Gravity.CENTER_HORIZONTAL); background = round(c.card, 22, c.line); setPadding(dp(20), dp(20), dp(20), dp(22))
        if (img("empty") != null) addView(art("empty", 18), LinearLayout.LayoutParams(dp(220), -2))
        addView(text(s, 15f, c.muted).apply { gravity = Gravity.CENTER }, full())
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
                val go = {
                    change(o.id, { it.copy(step = 3, receipt = sum) }, "Клиент знает, что вы в пути") {
                        store.patch(o.id, JSONObject().put("step", 3).put("receipt", sum))
                    }
                }
                if (cur.budget > 0 && sum > cur.budget) dialog().setTitle("Чек больше бюджета")
                    .setMessage("Клиент просил уложиться в ${cur.budget} ₽, а по чеку $sum ₽. Лучше сначала написать клиенту в чат или позвонить. Всё равно отправить?")
                    .setPositiveButton("Да, отправить") { _, _ -> go() }
                    .setNegativeButton("Назад", null).show()
                else go()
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

    // ---------------- week stats (courier) ----------------

    /** Bar chart of deliveries for the last 7 days, today on the right. */
    private fun weekCard(done: List<Order>, dayStart: Long): View {
        val counts = IntArray(7); val sums = IntArray(7)
        done.forEach { o ->
            val t = if (o.doneAt > 0) o.doneAt else o.time
            val back = if (t >= dayStart) 0 else ((dayStart - t - 1) / 86_400_000L + 1).toInt()
            if (back in 0..6) { counts[6 - back]++; sums[6 - back] += o.receipt }
        }
        val names = arrayOf("Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб")
        val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1
        val labels = Array(7) { i -> names[((today - 6 + i) % 7 + 7) % 7] }
        val k = card(10)
        val head = hbox(8).apply { setGravity(Gravity.CENTER_VERTICAL) }
        head.addView(vbox(2).apply {
            addView(text("За 7 дней", 13f, c.muted, true))
            addView(text("${counts.sum()} " + plural(counts.sum(), "доставка", "доставки", "доставок"), 22f, c.ink, true))
        }, weight())
        val total = sums.sum()
        if (total > 0) head.addView(text("по чекам\n$total ₽", 13f, c.accentInk, true).apply {
            gravity = Gravity.END; background = round(c.soft, 14); setPadding(dp(12), dp(8), dp(12), dp(8))
        })
        k.addView(head, full())
        k.addView(WeekChart(counts, labels), LinearLayout.LayoutParams(-1, dp(140)))
        val best = counts.indices.maxByOrNull { counts[it] }
        if (best != null && counts[best] > 0) k.addView(text("Лучший день: ${labels[best]}, ${counts[best]} " +
            plural(counts[best], "доставка", "доставки", "доставок"), 13f, c.muted))
        return k
    }

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val d = n % 10; val h = n % 100
        return if (d == 1 && h != 11) one else if (d in 2..4 && h !in 12..14) few else many
    }

    private inner class WeekChart(val counts: IntArray, val labels: Array<String>) : View(this@MainActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var grow = 0f
        init {
            val a = android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(600)
            a.addUpdateListener { grow = it.animatedValue as Float; invalidate() }
            a.startDelay = 120; a.start()
        }
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val labelH = dpf(18); val numH = dpf(16); val top = numH + dpf(2); val bottom = h - labelH - dpf(4)
            val slot = w / 7f; val bw = slot * 0.56f
            val max = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
            p.textAlign = Paint.Align.CENTER
            for (i in 0 until 7) {
                val cx = slot * i + slot / 2
                // track
                p.color = c.field; p.style = Paint.Style.FILL
                cv.drawRoundRect(RectF(cx - bw / 2, top, cx + bw / 2, bottom), dpf(8), dpf(8), p)
                val v = counts[i]
                if (v > 0) {
                    val bh = (bottom - top) * v / max * grow
                    val r = RectF(cx - bw / 2, bottom - bh.coerceAtLeast(dpf(10)), cx + bw / 2, bottom)
                    p.shader = android.graphics.LinearGradient(0f, r.top, 0f, r.bottom,
                        if (i == 6) c.accent else c.accentInk, if (i == 6) c.accent2 else (c.accentInk and 0x00FFFFFF) or 0x88000000.toInt(),
                        android.graphics.Shader.TileMode.CLAMP)
                    cv.drawRoundRect(r, dpf(8), dpf(8), p); p.shader = null
                    p.color = c.ink; p.textSize = dpf(12); p.isFakeBoldText = true
                    cv.drawText(v.toString(), cx, r.top - dpf(4), p)
                }
                p.color = if (i == 6) c.ink else c.muted; p.textSize = dpf(12); p.isFakeBoldText = i == 6
                cv.drawText(labels[i], cx, h - dpf(4), p)
            }
        }
    }

    // ---------------- onboarding ----------------

    private fun showOnboarding() {
        if (onboarding?.isShowing == true || isFinishing) return
        val slides = if (courier) listOf(
            Triple("onboard-2", "Откройте смену", "Новые заказы придут уведомлением, даже если приложение свёрнуто. Возьмите заказ одной кнопкой."),
            Triple("onboard-1", "Покупайте по списку", "Отмечайте купленное галочками. Если чего-то нет, напишите клиенту в чат."),
            Triple("onboard-3", "Доставьте и получите оплату", "Введите сумму по чеку: клиент увидит, сколько отдать. Оценки и статистика за неделю во вкладке «Готово»."))
        else listOf(
            Triple("onboard-1", "Напишите, что нужно", "Например: «купи хлеб и мороженое». Приложение само составит список покупок для курьера."),
            Triple("onboard-2", "Курьер купит и привезёт", "Следите за заказом: принят, покупаю, в пути. Можно переписываться с курьером в чате."),
            Triple("onboard-3", "Оплата при получении", "Курьер покажет сумму по чеку. Платите наличными или переводом, когда получите покупки."))
        val d = Dialog(this, if (c.dark) android.R.style.Theme_Material_NoActionBar_Fullscreen else android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
        var page = 0
        val root = vbox(0).apply { setBackgroundColor(c.bg); setPadding(dp(24), dp(16), dp(24), dp(28)) }
        val top = hbox(0).apply { setGravity(Gravity.CENTER_VERTICAL) }
        top.addView(text("ARGEDA", 16f, c.ink, true).apply { letterSpacing = 0.18f }, weight())
        top.addView(text("Пропустить", 15f, c.muted, true).apply { setPadding(dp(12), dp(10), 0, dp(10)); setOnClickListener { d.dismiss() } })
        root.addView(top, full())
        val pic = art(slides[0].first, 32)
        val title = text("", 26f, c.ink, true).apply { gravity = Gravity.CENTER }
        val body = text("", 16f, c.muted).apply { gravity = Gravity.CENTER; setLineSpacing(dpf(3), 1f) }
        val content = vbox(16).apply { setGravity(Gravity.CENTER_HORIZONTAL) }
        content.addView(pic, LinearLayout.LayoutParams(dp(290), dp(290)))
        content.addView(title, full()); content.addView(body, full())
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })
        val dots = hbox(8).apply { setGravity(Gravity.CENTER) }
        root.addView(dots, full())
        lateinit var next: Button
        fun show(i: Int, animate: Boolean) {
            page = i
            val apply = {
                pic.setImageBitmap(img(slides[i].first)); title.text = slides[i].second; body.text = slides[i].third
                dots.removeAllViews()
                slides.indices.forEach { j ->
                    dots.addView(View(this).apply { background = round(if (j == i) c.accentInk else c.line, 999) },
                        LinearLayout.LayoutParams(dp(if (j == i) 26 else 8), dp(8)))
                }
                next.text = if (i == slides.size - 1) (if (courier) "Начать работу" else "Сделать первый заказ") else "Далее"
            }
            if (!animate) { apply(); return }
            content.animate().alpha(0f).translationX(-dpf(24)).setDuration(140).withEndAction {
                apply(); content.translationX = dpf(24)
                content.animate().alpha(1f).translationX(0f).setDuration(220).start()
            }.start()
        }
        next = primary("Далее") { if (page < slides.size - 1) show(page + 1, true) else d.dismiss() }
        root.addView(next, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        show(0, false)
        d.setContentView(root)
        d.setOnDismissListener {
            onboarding = null
            prefs.edit().putBoolean("onboarded", true).apply()
            if (courier && myName.isEmpty() && !isFinishing) openSettings(first = true)
        }
        d.window?.let { w -> w.statusBarColor = c.bg; w.navigationBarColor = c.bg }
        onboarding = d
        d.show()
    }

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
        box.addView(hbox(10).apply {
            setGravity(Gravity.CENTER_VERTICAL)
            addView(text("Версия ${Updater.installedName(this@MainActivity)}", 14f, c.muted, true), weight())
            addView(ghost("Проверить обновления", c.link) { checkUpdate(true) })
        }, full())
        lateinit var dlg: AlertDialog
        box.addView(hbox(10).apply {
            addView(ghost("Как это работает", c.link) { dlg.dismiss(); showOnboarding() }, weight())
            addView(ghost("Поделиться", c.link) { shareApp() }, weight())
        }, full())
        val d = dialog()
            .setTitle(if (first) "Давайте познакомимся" else "Настройки")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить", null)
            .setNegativeButton(if (first) "Позже" else "Закрыть", null)
            .create()
        dlg = d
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

    /** Send a friend the link to the client app (couriers can share either app). */
    private fun shareApp() {
        val base = "https://raw.githubusercontent.com/antennashopru-web/kurer-app/main/updates/"
        val msg = if (courier) "Курьер по городу ARGEDA.\nПриложение для заказов: ${base}kurer-client.apk\nПриложение для курьеров: ${base}kurer-courier.apk"
                  else "Курьер по городу ARGEDA: купим и привезём за час. Скачайте приложение: ${base}kurer-client.apk"
        open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg), "Поделиться приложением"))
    }

    private fun applyDb(v: String) {
        store.baseUrl = v; knownNew = null; loaded = false; lastSig = ""; writeGen++
        orders = emptyList(); render(); refresh()
    }
}
