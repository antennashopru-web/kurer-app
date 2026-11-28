package ru.kurer.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

val STEPS = listOf("Новый", "Принят", "Покупаю", "В пути", "Доставлен")
val NEXT = listOf("Принять заказ", "Начать покупки", "Всё купил, еду", "Доставил")

data class Item(val t: String, val ok: Boolean)

/** A chat message inside an order. from: "client" or "courier". */
data class Msg(val from: String, val t: String, val time: Long)

val PAY = linkedMapOf("cash" to "Наличными", "transfer" to "Переводом курьеру")

data class Order(
    val id: String,
    val num: String,
    val what: String,
    val items: List<Item>,
    val addr: String,
    val phone: String,
    val budget: Int,
    val note: String,
    val step: Int,
    val time: Long,
    val clientId: String,
    val courierId: String = "",
    val courierName: String = "",
    val courierPhone: String = "",
    /** Sum on the shop receipt, entered by the courier. */
    val receipt: Int = 0,
    val doneAt: Long = 0,
    /** 1..5 stars from the client, 0 = not rated. */
    val rating: Int = 0,
    val msgs: List<Msg> = emptyList(),
    /** Wanted delivery time, epoch ms; 0 = as soon as possible. */
    val due: Long = 0,
    val pay: String = "cash",
) {
    val missing get() = items.filter { !it.ok }

    fun toJson(): JSONObject = JSONObject()
        .put("num", num).put("what", what).put("items", itemsJson(items))
        .put("addr", addr).put("phone", phone).put("budget", budget).put("note", note)
        .put("step", step).put("time", time).put("clientId", clientId)
        .put("courierId", courierId).put("courierName", courierName).put("courierPhone", courierPhone)
        .put("receipt", receipt).put("doneAt", doneAt).put("rating", rating)
        .put("due", due).put("pay", pay)

    companion object {
        fun fromJson(id: String, o: JSONObject): Order {
            val arr = o.optJSONArray("items") ?: JSONArray()
            val items = (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { Item(it.optString("t"), it.optBoolean("ok")) }
            }
            return Order(
                id, o.optString("num"), o.optString("what"), items, o.optString("addr"),
                o.optString("phone"), o.optInt("budget"), o.optString("note"),
                o.optInt("step").coerceIn(0, 4), o.optLong("time"), o.optString("clientId"),
                o.optString("courierId"), o.optString("courierName"), o.optString("courierPhone"),
                o.optInt("receipt"), o.optLong("doneAt"), o.optInt("rating").coerceIn(0, 5),
                parseMsgs(o.opt("msgs")), o.optLong("due"), o.optString("pay", "cash").ifEmpty { "cash" },
            )
        }
    }
}

/** Firebase POST stores messages as {pushKey: msg}; keys sort by time. Arrays are accepted too. */
fun parseMsgs(v: Any?): List<Msg> {
    fun one(m: JSONObject?) = m?.let { Msg(it.optString("from"), it.optString("t"), it.optLong("time")) }
    val list = when (v) {
        is JSONObject -> v.keys().asSequence().mapNotNull { one(v.optJSONObject(it)) }.toList()
        is JSONArray -> (0 until v.length()).mapNotNull { one(v.optJSONObject(it)) }
        else -> emptyList()
    }
    return list.filter { it.t.isNotBlank() }.sortedBy { it.time }
}

fun itemsJson(items: List<Item>): JSONArray =
    JSONArray().apply { items.forEach { put(JSONObject().put("t", it.t).put("ok", it.ok)) } }

/** Order numbers people read out on the phone: 6 random digits, so two orders almost never share one. */
fun newOrderNum(): String = (100000 + java.security.SecureRandom().nextInt(900000)).toString()

/** An errand ("забери посылку и привези") is one task, not a shopping list to split on "и". */
private val ERRAND = Regex("^\\s*(забери|заберите|забрать|привези|привезите|отвези|отвезите|отнеси|отнесите|доставь|доставьте|передай|передайте)(?=[\\s:,.]|$)", RegexOption.IGNORE_CASE)

/** "Купи хлеб и мороженое" -> [хлеб, мороженое] */
fun parseItems(text: String): List<Item> {
    if (ERRAND.containsMatchIn(text)) return listOf(Item(text.trim().trimEnd(':', ' '), false))
    val body = text.replace(Regex("^\\s*(купи(те)?|купить|принеси(те)?)\\s+", RegexOption.IGNORE_CASE), "")
    return body.split(Regex("\\s*(?:,|;|\\n|\\s+и\\s+)\\s*", RegexOption.IGNORE_CASE))
        .map { it.trim() }.filter { it.isNotEmpty() }.map { Item(it, false) }
}

/** Last 10 digits, so "+7 900 123-45-67" and "8 (900) 1234567" match. */
fun phoneKey(p: String): String = p.filter { it.isDigit() }.takeLast(10)

fun stars(n: Int) = "★".repeat(n) + "☆".repeat(5 - n)

class Resp(val code: Int, val body: String, val etag: String?)

/** Someone else changed the order first (another courier took it, or the client cancelled). */
class Conflict(msg: String) : RuntimeException(msg)

/**
 * Orders live in Firebase Realtime Database (REST, same base URL in both apps).
 * Without a URL they are kept on this phone only. All calls block: run them off the UI thread.
 */
class OrderStore(private val prefs: SharedPreferences) {
    var baseUrl: String
        get() = prefs.getString("db_url", "") ?: ""
        set(v) { prefs.edit().putString("db_url", v.trim().trimEnd('/')).apply() }

    val shared get() = baseUrl.isNotEmpty()

    fun all(): List<Order> {
        val root: JSONObject = if (shared) parse(ok(req("GET", "/orders", null)).body) else local()
        return root.keys().asSequence().mapNotNull { k -> root.optJSONObject(k)?.let { Order.fromJson(k, it) } }
            .filter { it.what.isNotBlank() && it.addr.isNotBlank() }.toList()
    }

    fun add(o: Order) {
        if (shared) ok(req("POST", "/orders", serverTime(o.toJson(), "time").toString()))
        else saveLocal(local().put("l" + System.currentTimeMillis(), o.toJson()))
    }

    fun patch(id: String, data: JSONObject) {
        if (shared) ok(req("PATCH", "/orders/" + enc(id), serverTime(JSONObject(data.toString()), "doneAt").toString()))
        else {
            val all = local(); val cur = all.optJSONObject(id) ?: return
            data.keys().forEach { cur.put(it, data.get(it)) }
            saveLocal(all)
        }
    }

    /**
     * Change an order only if [check] (returns an error text or null) still passes on its latest
     * version (data = null deletes it). Uses Firebase ETags, so two couriers pressing "Принять" at once can't both get it.
     */
    fun update(id: String, check: (Order) -> String?, data: JSONObject?) {
        if (!shared) {
            val all = local(); val cur = all.optJSONObject(id) ?: throw Conflict("Заказ уже отменён")
            check(Order.fromJson(id, cur))?.let { throw Conflict(it) }
            if (data == null) all.remove(id) else data.keys().forEach { cur.put(it, data.get(it)) }
            saveLocal(all); return
        }
        val path = "/orders/" + enc(id)
        repeat(3) {
            val r = ok(req("GET", path, null, mapOf("X-Firebase-ETag" to "true")))
            if (r.body.isBlank() || r.body.trim() == "null") throw Conflict("Заказ уже отменён")
            val cur = JSONObject(r.body)
            check(Order.fromJson(id, cur))?.let { throw Conflict(it) }
            data?.keys()?.forEach { cur.put(it, data.get(it)) }
            val w = if (data == null) req("DELETE", path, null, mapOf("if-match" to (r.etag ?: "")))
                    else req("PUT", path, cur.toString(), mapOf("if-match" to (r.etag ?: "")))
            if (w.code == 412) return@repeat // changed in between: read again
            ok(w); return
        }
        throw Conflict("Заказ только что изменился, попробуйте ещё раз")
    }

    fun addMsg(id: String, m: Msg) {
        val j = JSONObject().put("from", m.from).put("t", m.t).put("time", m.time)
        if (shared) ok(req("POST", "/orders/" + enc(id) + "/msgs", serverTime(JSONObject(j.toString()), "time").toString()))
        else {
            val all = local(); val cur = all.optJSONObject(id) ?: throw Conflict("Заказ уже отменён")
            val box = cur.optJSONObject("msgs") ?: JSONObject().also { cur.put("msgs", it) }
            box.put("m" + System.nanoTime(), j); saveLocal(all)
        }
    }

    fun delete(id: String) {
        if (shared) ok(req("DELETE", "/orders/" + enc(id), null))
        else { val all = local(); all.remove(id); saveLocal(all) }
    }

    /** Check that [url] is a reachable Firebase database. Returns null when fine, else a human message. */
    fun probe(url: String): String? = try {
        val r = req("GET", "/orders", null, mapOf(), url.trim().trimEnd('/'), "?shallow=true")
        when (r.code) {
            in 200..299 -> null
            401, 403 -> "база закрыта правилами доступа (Rules)"
            404 -> "база с таким адресом не найдена"
            else -> "сервер ответил ${r.code}"
        }
    } catch (e: Exception) { "нет связи с этим адресом" }

    /** Firebase fills {".sv":"timestamp"} with its own clock, so a phone with wrong time can't misplace an order. */
    private fun serverTime(j: JSONObject, key: String): JSONObject {
        if (j.optLong(key) > 0) j.put(key, JSONObject().put(".sv", "timestamp"))
        return j
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun parse(b: String) = if (b.isBlank() || b.trim() == "null") JSONObject() else JSONObject(b)
    private fun local() = try { JSONObject(prefs.getString("local_orders", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    private fun saveLocal(o: JSONObject) = prefs.edit().putString("local_orders", o.toString()).commit()
    private fun ok(r: Resp): Resp { if (r.code !in 200..299) throw RuntimeException("HTTP ${r.code}"); return r }

    private fun req(method: String, path: String, body: String?, headers: Map<String, String> = mapOf(),
                    base: String = baseUrl, query: String = ""): Resp {
        val c = URL("$base$path.json$query").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 8000
            // HttpURLConnection has no PATCH; Firebase accepts this override
            if (method == "PATCH") { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
            else c.requestMethod = method
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Resp(code, text, c.getHeaderField("ETag"))
        } finally { c.disconnect() }
    }
}
