package ru.kurer.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, assetDir = "/home/claude/kt/assets-src", qualifiers = "w390dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AppTest {
  static String shots = System.getProperty("shots", "/tmp");

  static void collect(View v, Class<?> cls, List<View> out) {
    if (cls.isInstance(v)) out.add(v);
    if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), cls, out);
  }
  static <T extends View> List<T> all(View root, Class<T> cls) { List<View> l = new ArrayList<>(); collect(root, cls, l); List<T> r = new ArrayList<>(); for (View x : l) r.add(cls.cast(x)); return r; }
  static TextView byText(View root, String t) { for (TextView v : all(root, TextView.class)) if (v.getText().toString().startsWith(t)) return v; fail("no view with text " + t); return null; }
  static boolean hasText(View root, String t) { for (TextView v : all(root, TextView.class)) if (v.getText().toString().contains(t)) return true; return false; }

  static void settle() throws Exception { for (int i = 0; i < 12; i++) { Thread.sleep(150); ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS); } }

  static void shot(MainActivity a, String name) throws Exception {
    View content = ((ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
    View inner = ((ScrollView) content).getChildAt(0);
    int w = content.getWidth();
    inner.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
    inner.layout(0, 0, w, inner.getMeasuredHeight());
    Bitmap b = Bitmap.createBitmap(w, inner.getMeasuredHeight(), Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(b);
    c.drawColor(((android.graphics.drawable.ColorDrawable) content.getBackground()).getColor());
    inner.draw(c);
    try (FileOutputStream f = new FileOutputStream(shots + "/" + name + ".png")) { b.compress(Bitmap.CompressFormat.PNG, 100, f); }
  }

  static JSONObject prefsOrders(Context ctx) throws Exception { return new JSONObject(ctx.getSharedPreferences("kurer", 0).getString("local_orders", "{}")); }
  static void putOrders(Context ctx, JSONObject o) { ctx.getSharedPreferences("kurer", 0).edit().putString("local_orders", o.toString()).commit(); }

  static void shotView(View v, String name) throws Exception {
    int w = 780, h = 1600;
    v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
    v.layout(0, 0, w, h);
    Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    v.draw(new Canvas(b));
    try (FileOutputStream f = new FileOutputStream(shots + "/" + name + ".png")) { b.compress(Bitmap.CompressFormat.PNG, 100, f); }
  }

  /** First launch shows three welcome slides once; finishing them is remembered. */
  @Test public void onboarding() throws Exception {
    Context ctx = RuntimeEnvironment.getApplication();
    String role = (String) Class.forName("ru.kurer.app.RoleKt").getField("ROLE").get(null);
    Robolectric.buildActivity(MainActivity.class).setup(); settle();
    android.app.Dialog dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertNotNull("welcome slides on first launch", dlg); assertTrue(dlg.isShowing());
    View dv = dlg.getWindow().getDecorView();
    shotView(dv, "onboard1-" + role);
    byText(dv, "Далее").performClick(); settle();
    byText(dv, "Далее").performClick(); settle();
    shotView(dv, "onboard3-" + role);
    byText(dv, role.equals("client") ? "Сделать первый заказ" : "Начать работу").performClick(); settle();
    assertFalse(dlg.isShowing());
    assertTrue(ctx.getSharedPreferences("kurer", 0).getBoolean("onboarded", false));
    // second launch: no slides
    Robolectric.buildActivity(MainActivity.class).setup(); settle();
    android.app.Dialog again = org.robolectric.shadows.ShadowDialog.getLatestDialog();
    assertTrue("slides only once", again == dlg || again instanceof android.app.AlertDialog);
    System.out.println("ONBOARDING OK");
  }

  /** Real network: reads updates/update.json from GitHub, downloads the APK, checks the install intent. */
  @Test public void update() throws Exception {
    Context ctx = RuntimeEnvironment.getApplication();
    String role = (String) Class.forName("ru.kurer.app.RoleKt").getField("ROLE").get(null);
    // pretend an old build is installed
    org.robolectric.Shadows.shadowOf(ctx.getPackageManager()).getInternalMutablePackageInfo(ctx.getPackageName()).versionCode = 7;
    Updater.Info info = Updater.INSTANCE.check(ctx);
    assertNotNull("update must be offered to version 7", info);
    System.out.println("UPDATE " + info.getCode() + " " + info.getUrl());
    assertTrue(info.getUrl().endsWith("kurer-" + role + ".apk"));
    org.robolectric.Shadows.shadowOf(ctx.getPackageManager()).getInternalMutablePackageInfo(ctx.getPackageName()).versionCode = 99;
    assertNull("no update when already on the latest", Updater.INSTANCE.check(ctx));
    // download (package check needs a real parser, so only size + install intent are verified here)
    java.io.File f = Updater.INSTANCE.apkFile(ctx);
    try (java.io.InputStream in = new java.net.URL(info.getUrl()).openStream(); java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { in.transferTo(o); }
    assertTrue(f.length() > 500_000);
    android.content.Intent i = Updater.INSTANCE.installIntent(ctx, f);
    assertEquals("content://" + ctx.getPackageName() + ".apk/update.apk", i.getData().toString());
    assertEquals("application/vnd.android.package-archive", i.getType());
    android.content.pm.ProviderInfo pi = new android.content.pm.ProviderInfo(); pi.authority = ctx.getPackageName() + ".apk";
    org.robolectric.Robolectric.buildContentProvider(ApkProvider.class).create(pi);
    try (android.os.ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(i.getData(), "r")) { assertEquals(f.length(), pfd.getStatSize()); }
    System.out.println("UPDATE OK");
  }

  /** Fixes from the audit: errands stay one item, order numbers, ghost orders, form kept on rotation. */
  @Test public void audit() throws Exception {
    assertEquals(1, OrdersKt.parseItems("Забери посылку и привези: ул. Ленина, 5").size());
    assertEquals(2, OrdersKt.parseItems("Купи хлеб и мороженое").size());
    String n = OrdersKt.newOrderNum(); assertEquals(6, n.length()); assertTrue(n.matches("[1-9][0-9]{5}"));
    Context ctx = RuntimeEnvironment.getApplication();
    putOrders(ctx, new JSONObject()
      .put("ok", new JSONObject("{\"num\":\"1\",\"what\":\"Купи хлеб\",\"addr\":\"ул. 1\",\"step\":0}"))
      .put("ghost", new JSONObject("{\"rating\":5}")));
    OrderStore st = new OrderStore(ctx.getSharedPreferences("kurer", 0));
    assertEquals("ghost order is hidden", 1, st.all().size());
    putOrders(ctx, new JSONObject());
    String role = (String) Class.forName("ru.kurer.app.RoleKt").getField("ROLE").get(null);
    if (role.equals("client")) {
      ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class).setup(); settle();
      View root = ctl.get().findViewById(android.R.id.content);
      List<EditText> f = all(root, EditText.class);
      f.get(0).setText("Купи сыр, молоко");
      android.os.Bundle b = new android.os.Bundle();
      ctl.saveInstanceState(b).pause().stop().destroy();
      ActivityController<MainActivity> ctl2 = Robolectric.buildActivity(MainActivity.class).setup(b); settle();
      List<EditText> f2 = all(ctl2.get().findViewById(android.R.id.content), EditText.class);
      assertEquals("form text survives rotation", "Купи сыр, молоко", f2.get(0).getText().toString());
    } else {
      ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class).setup(); settle();
      android.os.Bundle b = new android.os.Bundle();
      ctl.saveInstanceState(b).pause().stop().destroy();
      Robolectric.buildActivity(MainActivity.class).setup(b); settle(); // courier screen restores without the client form
    }
    System.out.println("AUDIT OK");
  }

  @Test public void run() throws Exception {
    String role = (String) Class.forName("ru.kurer.app.RoleKt").getField("ROLE").get(null);
    Context ctx = RuntimeEnvironment.getApplication();
    long now = System.currentTimeMillis();
    if (role.equals("client")) {
      ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class).setup();
      MainActivity a = ctl.get(); settle();
      View root = a.findViewById(android.R.id.content);
      assertTrue(hasText(root, "Мои заказы"));
      ((View) byText(root, "Продукты").getParent()).performClick();
      List<EditText> f = all(root, EditText.class);
      assertEquals("Купи хлеб и мороженое", f.get(0).getText().toString());
      f.get(1).setText("ул. Абовяна, 12, кв. 5"); f.get(2).setText("+7 900 123");
      byText(root, "Отправить курьеру").performClick(); settle();
      assertEquals("short phone must be rejected", 0, prefsOrders(ctx).length());
      f.get(2).setText("+7 900 123-45-67"); f.get(3).setText("600");
      shot(a, "client-form");
      byText(root, "Отправить курьеру").performClick(); settle();
      System.out.println("TOAST: " + ShadowToast.getTextOfLatestToast());
      JSONObject all = prefsOrders(ctx);
      assertEquals(1, all.length());
      String id = all.keys().next();
      JSONObject o = all.getJSONObject(id);
      assertEquals(2, o.getJSONArray("items").length());
      assertEquals("хлеб", o.getJSONArray("items").getJSONObject(0).getString("t"));
      assertTrue(hasText(root, "Список: хлеб, мороженое"));
      assertTrue(hasText(root, "Ищем свободного курьера"));
      // courier took it, bought bread only, is on the way
      o.put("step", 3).put("courierId", "c1").put("courierName", "Арам").put("courierPhone", "+7 900 555-00-11").put("receipt", 540);
      o.getJSONArray("items").getJSONObject(0).put("ok", true);
      o.put("msgs", new JSONObject().put("m1", new JSONObject().put("from", "courier").put("t", "Пломбира нет, взять эскимо?").put("time", now - 60000)));
      all.put(id, o);
      // an older delivered order from the same phone (e.g. before reinstall: other device id)
      all.put("old", new JSONObject("{\"num\":\"07120\",\"what\":\"Купи воду 5 л и яйца\",\"items\":[{\"t\":\"воду 5 л\",\"ok\":true},{\"t\":\"яйца\",\"ok\":true}],\"addr\":\"ул. Абовяна, 12, кв. 5\",\"phone\":\"8 (900) 123-45-67\",\"budget\":0,\"note\":\"\",\"step\":4,\"clientId\":\"other\",\"courierName\":\"Арам\",\"receipt\":310}").put("time", now - 86400000L));
      putOrders(ctx, all);
      settle();
      assertTrue(hasText(root, "Курьер Арам"));
      assertTrue(hasText(root, "Не нашлось: мороженое"));
      assertTrue(hasText(root, "Сумма по чеку: 540 ₽"));
      assertTrue(hasText(root, "История · 1"));
      assertTrue(hasText(root, "Оцените доставку"));
      assertTrue(hasText(root, "Пломбира нет, взять эскимо?"));
      assertTrue(hasText(root, "Как можно скорее"));
      byText(root, "Можно замену").performClick(); settle();
      JSONObject msgs = prefsOrders(ctx).getJSONObject(id).getJSONObject("msgs");
      assertEquals(2, msgs.length());
      shot(a, "client");
      // rate the old order 5 stars
      List<TextView> starsV = new ArrayList<>();
      for (TextView t : all(root, TextView.class)) if (t.getText().toString().equals("☆")) starsV.add(t);
      assertEquals(5, starsV.size());
      starsV.get(4).performClick(); settle();
      assertEquals(5, prefsOrders(ctx).getJSONObject("old").getInt("rating"));
      assertTrue(hasText(root, "Ваша оценка: ★★★★★"));
      // repeat it
      byText(root, "↻ Повторить заказ").performClick(); settle();
      assertEquals("Купи воду 5 л и яйца", all(root, EditText.class).get(0).getText().toString());
      ctx.getSharedPreferences("kurer", 0).edit().putString("theme", "dark").commit();
      MainActivity d = Robolectric.buildActivity(MainActivity.class).setup().get(); settle();
      byText(d.findViewById(android.R.id.content), "Мои заказы").performClick(); settle();
      shot(d, "client-dark");
      System.out.println("CLIENT OK");
    } else {
      ctx.getSharedPreferences("kurer", 0).edit().putString("device_id", "me").putString("name", "Арам").putString("my_phone", "+7 900 555-00-11").putBoolean("shift", true).commit();
      JSONObject all = new JSONObject()
        .put("a", new JSONObject("{\"num\":\"08371\",\"what\":\"Купи хлеб и мороженое\",\"items\":[{\"t\":\"хлеб\",\"ok\":false},{\"t\":\"мороженое\",\"ok\":false}],\"addr\":\"ул. Абовяна, 12, кв. 5\",\"phone\":\"+7 900 123-45-67\",\"budget\":600,\"note\":\"Пломбир\",\"step\":0,\"clientId\":\"x\"}").put("time", now - 120000))
        .put("b", new JSONObject("{\"num\":\"08390\",\"what\":\"Купи в аптеке: пластырь\",\"items\":[{\"t\":\"пластырь\",\"ok\":true}],\"addr\":\"пр. Маштоца, 3\",\"phone\":\"+7 900 555-12-12\",\"budget\":0,\"note\":\"\",\"step\":2,\"clientId\":\"y\",\"courierId\":\"me\"}").put("time", now - 900000))
        .put("c", new JSONObject("{\"num\":\"08402\",\"what\":\"Забери посылку\",\"items\":[{\"t\":\"посылку\",\"ok\":false}],\"addr\":\"ул. Туманяна, 8\",\"phone\":\"+7 900 777-12-12\",\"budget\":0,\"note\":\"\",\"step\":1,\"clientId\":\"z\",\"courierId\":\"other\"}").put("time", now - 300000))
        .put("d", new JSONObject("{\"num\":\"08405\",\"what\":\"Купи цветы\",\"items\":[{\"t\":\"цветы\",\"ok\":false}],\"addr\":\"ул. Пушкина, 1\",\"phone\":\"+7 900 777-33-44\",\"budget\":0,\"note\":\"\",\"step\":0,\"clientId\":\"w\"}").put("time", now - 60000))
        .put("e", new JSONObject("{\"num\":\"08301\",\"what\":\"Купи воду 5 л\",\"items\":[{\"t\":\"воду 5 л\",\"ok\":true}],\"addr\":\"ул. Абовяна, 2\",\"phone\":\"+7 900 777-33-44\",\"budget\":0,\"note\":\"\",\"step\":4,\"clientId\":\"w\",\"courierId\":\"me\",\"receipt\":120,\"rating\":5}").put("time", now - 3000000).put("doneAt", now - 2000000));
      putOrders(ctx, all);
      MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get(); settle();
      View root = a.findViewById(android.R.id.content);
      assertTrue(hasText(root, "Мои заказы · 1"));
      assertTrue(hasText(root, "Новые заказы · 2"));
      assertTrue(hasText(root, "ещё 1 в работе у других курьеров"));
      assertFalse("order of another courier is hidden", hasText(root, "Забери посылку"));
      assertTrue(hasText(root, "Смена открыта"));
      // someone else grabs "d" right before we press accept on it
      List<TextView> accept = new ArrayList<>();
      for (TextView t : all(root, Button.class)) if (t.getText().toString().equals("Принять заказ")) accept.add(t);
      assertEquals(2, accept.size());
      JSONObject cur = prefsOrders(ctx); cur.getJSONObject("d").put("step", 1).put("courierId", "other"); putOrders(ctx, cur);
      accept.get(1).performClick(); settle();  // fresh sorted oldest first: a, d
      System.out.println("TOAST: " + ShadowToast.getTextOfLatestToast());
      assertEquals("Этот заказ уже взял другой курьер", ShadowToast.getTextOfLatestToast());
      assertEquals("other", prefsOrders(ctx).getJSONObject("d").getString("courierId"));
      byText(root, "Принять заказ").performClick(); settle();
      JSONObject after = prefsOrders(ctx);
      assertEquals(1, after.getJSONObject("a").getInt("step"));
      assertEquals("me", after.getJSONObject("a").getString("courierId"));
      assertEquals("Арам", after.getJSONObject("a").getString("courierName"));
      for (CheckBox cb : all(root, CheckBox.class)) if (cb.getText().toString().equals("хлеб")) { cb.performClick(); break; }
      settle();
      after = prefsOrders(ctx);
      assertTrue(after.getJSONObject("a").getJSONArray("items").getJSONObject(0).getBoolean("ok"));
      assertEquals("ticking moves to Покупаю", 2, after.getJSONObject("a").getInt("step"));
      assertTrue(hasText(root, "Выполнено сегодня · 1"));
      byText(root, "Я в магазине").performClick(); settle();
      assertEquals(1, prefsOrders(ctx).getJSONObject("b").getJSONObject("msgs").length());
      assertTrue(hasText(root, "Я в магазине"));
      shot(a, "courier");
      byText(root, "Готово").performClick(); settle(); shot(a, "courier-done");
      ctx.getSharedPreferences("kurer", 0).edit().putString("theme", "dark").commit();
      MainActivity d = Robolectric.buildActivity(MainActivity.class).setup().get(); settle();
      shot(d, "courier-dark");
      System.out.println("COURIER OK");
    }
  }
}
