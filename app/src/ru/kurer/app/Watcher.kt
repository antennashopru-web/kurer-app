package ru.kurer.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import org.json.JSONObject

/**
 * Notifications. The app is compiled against API 23, so channel calls (API 26+) go through reflection.
 */
object Notes {
    const val CH_ALERT = "alerts"
    const val CH_SILENT = "status"
    const val ID_ONGOING = 1

    fun setup(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val cls = Class.forName("android.app.NotificationChannel")
            val ctor = cls.getConstructor(String::class.java, CharSequence::class.java, Int::class.javaPrimitiveType)
            val create = NotificationManager::class.java.getMethod("createNotificationChannel", cls)
            val alertName = if (ROLE == "courier") "Новые заказы" else "Статус заказа"
            create.invoke(nm, ctor.newInstance(CH_ALERT, alertName, 4 /* IMPORTANCE_HIGH */))
            create.invoke(nm, ctor.newInstance(CH_SILENT, "Работа в фоне", 2 /* IMPORTANCE_LOW */))
        } catch (e: Exception) { }
    }

    fun build(ctx: Context, channel: String, title: String, text: String, ongoing: Boolean): Notification {
        val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val b = Notification.Builder(ctx)
            .setSmallIcon(icon(ctx)).setContentTitle(title).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi).setOngoing(ongoing).setAutoCancel(!ongoing)
            .setColor(if (ROLE == "courier") 0xFF8FE04A.toInt() else 0xFF5B3DF5.toInt())
            .setCategory(if (ongoing) Notification.CATEGORY_SERVICE else Notification.CATEGORY_MESSAGE)
        if (!ongoing) {
            @Suppress("DEPRECATION")
            b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
        }
        if (Build.VERSION.SDK_INT >= 26) try {
            Notification.Builder::class.java.getMethod("setChannelId", String::class.java).invoke(b, channel)
        } catch (e: Exception) { }
        return b.build()
    }

    fun alert(ctx: Context, key: String, title: String, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try { nm.notify(key.hashCode() and 0x7fffffff or 2, build(ctx, CH_ALERT, title, text, false)) } catch (e: Exception) { }
    }

    private fun icon(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("ic_stat", "drawable", ctx.packageName)
        return if (id != 0) id else ctx.applicationInfo.icon
    }
}

/**
 * Keeps an eye on orders while the app is closed.
 * Courier: runs while the shift is open, alerts about every new order.
 * Client: runs while the client has an order in progress, alerts on every status change.
 */
class Watcher : Service() {
    companion object {
        /** True while MainActivity is on screen: it shows its own alerts then. */
        @Volatile var appVisible = false

        fun start(ctx: Context) {
            val i = Intent(ctx, Watcher::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) Context::class.java.getMethod("startForegroundService", Intent::class.java).invoke(ctx, i)
                else ctx.startService(i)
            } catch (e: Exception) { }
        }

        fun stop(ctx: Context) { try { ctx.stopService(Intent(ctx, Watcher::class.java)) } catch (e: Exception) { } }

        /** What the client already knows about: order id -> step. Shared with the activity. */
        fun seenSteps(ctx: Context): JSONObject =
            try { JSONObject(ctx.getSharedPreferences("kurer", 0).getString("seen_steps", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        fun saveSeenSteps(ctx: Context, o: JSONObject) { ctx.getSharedPreferences("kurer", 0).edit().putString("seen_steps", o.toString()).apply() }

        fun seenNew(ctx: Context): Set<String> = ctx.getSharedPreferences("kurer", 0).getStringSet("seen_new", null) ?: emptySet()
        fun saveSeenNew(ctx: Context, s: Set<String>) { ctx.getSharedPreferences("kurer", 0).edit().putStringSet("seen_new", HashSet(s)).apply() }

        /** Messages to me from the other side. */
        fun incoming(o: Order) = o.msgs.filter { it.from != ROLE }

        fun seenMsgs(ctx: Context): JSONObject =
            try { JSONObject(ctx.getSharedPreferences("kurer", 0).getString("seen_msgs", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        fun saveSeenMsgs(ctx: Context, o: JSONObject) { ctx.getSharedPreferences("kurer", 0).edit().putString("seen_msgs", o.toString()).apply() }

        /** Returns new incoming messages per order and marks them as seen. First sight of an order counts as seen. */
        fun takeNewMsgs(ctx: Context, orders: List<Order>): List<Pair<Order, Msg>> {
            val seen = seenMsgs(ctx); val out = mutableListOf<Pair<Order, Msg>>()
            orders.forEach { o ->
                val inc = incoming(o); val was = seen.optInt(o.id, -1)
                if (was >= 0 && inc.size > was) inc.drop(was).forEach { out += o to it }
                seen.put(o.id, inc.size)
            }
            saveSeenMsgs(ctx, seen); return out
        }

        fun statusText(o: Order) = when (o.step) {
            1 -> if (o.courierName.isEmpty()) "Курьер принял заказ" else "Курьер ${o.courierName} принял заказ"
            2 -> "Курьер покупает: ${o.what}"
            3 -> "Курьер в пути" + (if (o.receipt > 0) ". Сумма по чеку ${o.receipt} ₽" else "")
            4 -> "Заказ доставлен. Спасибо!"
            else -> "Ищем курьера"
        }
    }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private lateinit var store: OrderStore
    private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notes.setup(this)
        store = OrderStore(getSharedPreferences("kurer", 0))
        thread = HandlerThread("watcher").apply { start() }
        h = Handler(thread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val first = if (ROLE == "courier") "Смена открыта" else "Следим за вашим заказом"
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                Service::class.java.getMethod("startForeground", Int::class.javaPrimitiveType, Notification::class.java, Int::class.javaPrimitiveType)
                    .invoke(this, Notes.ID_ONGOING, ongoing(first, "Проверяю заказы…"), 1 /* FOREGROUND_SERVICE_TYPE_DATA_SYNC */)
            } else startForeground(Notes.ID_ONGOING, ongoing(first, "Проверяю заказы…"))
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        prefs().edit().putBoolean("watching", true).apply()
        if (!running) { running = true; h.post(loop) }
        return START_STICKY
    }

    override fun onDestroy() { running = false; h.removeCallbacksAndMessages(null); thread.quit(); super.onDestroy() }

    private fun ongoing(title: String, text: String) = Notes.build(this, Notes.CH_SILENT, title, text, true)

    private fun show(title: String, text: String) {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(Notes.ID_ONGOING, ongoing(title, text))
    }

    private val loop: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            try { if (ROLE == "courier") checkCourier() else checkClient() } catch (e: Exception) { }
            checkUpdateDaily()
            if (running) h.postDelayed(this, if (store.shared) 10_000L else 5_000L)
        }
    }

    private fun prefs() = getSharedPreferences("kurer", 0)

    /** While the app sits in the background for hours (a courier's shift), tell about a new version once. */
    private fun checkUpdateDaily() {
        if (System.currentTimeMillis() - prefs().getLong("upd_checked", 0) < 6 * 3600_000L) return
        try {
            val u = Updater.check(this) ?: return
            if (prefs().getInt("upd_notified", 0) == u.code) return
            prefs().edit().putInt("upd_notified", u.code).apply()
            Notes.alert(this, "update", "Доступна новая версия ${u.name}", "Откройте приложение и нажмите «Обновить»." + if (u.notes.isNotEmpty()) "\n" + u.notes else "")
        } catch (e: Exception) { prefs().edit().putLong("upd_checked", System.currentTimeMillis()).apply() }
    }

    private fun checkCourier() {
        if (!prefs().getBoolean("shift", false)) { finish(); return }
        val all = store.all()
        val me = prefs().getString("device_id", "") ?: ""
        val fresh = all.filter { it.step == 0 }
        val seen = seenNew(this)
        if (!appVisible) fresh.filter { it.id !in seen }.forEach { o ->
            Notes.alert(this, o.id, "Новый заказ №${o.num}" + (if (o.budget > 0) " · до ${o.budget} ₽" else ""), "${o.what}\n📍 ${o.addr}")
        }
        saveSeenNew(this, fresh.map { it.id }.toSet())
        val myOrders = all.filter { it.step in 1..3 && it.courierId == me }
        if (!appVisible) takeNewMsgs(this, myOrders).forEach { (o, m) -> Notes.alert(this, o.id + "m" + m.time, "Клиент, заказ №${o.num}", m.t) }
        val mine = myOrders.size
        show("Смена открыта", "Новых заказов: ${fresh.size} · у вас в работе: $mine")
    }

    private fun checkClient() {
        val me = prefs().getString("device_id", "") ?: ""
        val phone = phoneKey(prefs().getString("phone", "") ?: "")
        val mine = store.all().filter { it.clientId == me || (phone.isNotEmpty() && phoneKey(it.phone) == phone) }
        val seen = seenSteps(this)
        mine.forEach { o ->
            val was = seen.optInt(o.id, -1)
            if (was >= 0 && o.step != was && !appVisible) Notes.alert(this, o.id, "Заказ №${o.num}: ${STEPS[o.step]}", statusText(o))
            seen.put(o.id, o.step)
        }
        saveSeenSteps(this, seen)
        if (!appVisible) takeNewMsgs(this, mine.filter { it.step < 4 }).forEach { (o, m) ->
            Notes.alert(this, o.id + "m" + m.time, (if (o.courierName.isEmpty()) "Курьер" else "Курьер ${o.courierName}") + ", заказ №${o.num}", m.t)
        }
        val active = mine.filter { it.step < 4 }.sortedByDescending { it.time }
        if (active.isEmpty()) { finish(); return }
        val o = active.first()
        show("Заказ №${o.num}: ${STEPS[o.step]}", statusText(o) + if (active.size > 1) " · ещё заказов: ${active.size - 1}" else "")
    }

    private fun finish() {
        running = false
        prefs().edit().putBoolean("watching", false).apply()
        @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }
}

/**
 * After a phone restart or an app update Android does not bring the watcher back by itself:
 * start it again if a courier's shift is open or a client's order was being watched.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        val p = ctx.getSharedPreferences("kurer", 0)
        val want = if (ROLE == "courier") p.getBoolean("shift", false) else p.getBoolean("watching", false)
        if (want) Watcher.start(ctx)
    }
}
