# Курьер по городу

Два Android-приложения на Kotlin с общей базой заказов в Firebase Realtime Database (REST):
клиент (`ru.kurer.client`) пишет поручение, курьер (`ru.kurer.courier`) принимает и доставляет.

## Сборка (без Gradle)
`app/build.sh <client|courier> <package> <label> <icon-color>` — Kotlin 1.7.22 (`mvn dependency:copy-dependencies -DoutputDirectory=lib17`),
пакеты Ubuntu `aapt dalvik-exchange apksigner zipalign android-sdk-platform-23`.
`fw34.zip` = `AndroidManifest.xml` + `resources.arsc` из `org.robolectric:android-all-instrumented:14-robolectric-10818077-i7`
(нужен, чтобы manifest знал атрибуты API 34). Ключ подписи (`keystore.jks`) в репозиторий не кладётся.

```
./build.sh client  ru.kurer.client  "Курьер: заказ"  "#FF5A1F"
./build.sh courier ru.kurer.courier "Курьер: работа" "#FFB21F"
```

## Тесты
`test/` — Robolectric 4.14.1: `mvn -DappJar=<jar из build/<role>/classes> -Dshots=<папка> clean test`.
