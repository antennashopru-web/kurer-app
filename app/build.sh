#!/bin/bash
# usage: build.sh <client|courier> <package> <label> <icon-color>
set -e
K=/home/claude/kt
ROLE=$1; PKG=$2; LABEL=$3; COLOR=$4
[ "$ROLE" = client ] || [ "$ROLE" = courier ] || { echo "bad role"; exit 1; }
SDK=/usr/lib/android-sdk; JAR=$SDK/platforms/android-23/android.jar
# Kotlin compiles against API 23 (newer calls go through reflection); aapt links the manifest against
# API 34 resources (fw34.zip = AndroidManifest.xml + resources.arsc from Robolectric android-all 14)
FW=$K/fw34.zip
B=$K/build/$ROLE
rm -rf "$K/build/$ROLE"
mkdir -p $B/res/mipmap-xxhdpi $B/res/mipmap-mdpi $B/res/drawable-xxhdpi $B/res/drawable-mdpi $B/assets $B/classes $B/gen
cp $K/banners/banner-$ROLE.jpg $B/assets/ 2>/dev/null || true
printf 'package ru.kurer.app\nconst val ROLE = "%s"\n' "$ROLE" > $B/gen/Role.kt
python3 $K/icon.py "$ROLE" "$COLOR" $B/res
cat > $B/AndroidManifest.xml <<XML
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$PKG" android:versionCode="${VERSION_CODE:-8}" android:versionName="${VERSION_NAME:-1.4}">
  <uses-sdk android:minSdkVersion="21" android:targetSdkVersion="34"/>
  <uses-permission android:name="android.permission.INTERNET"/>
  <uses-permission android:name="android.permission.VIBRATE"/>
  <uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
  <uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
  <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC"/>
  <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES"/>
  <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>
  <application android:label="$LABEL" android:icon="@mipmap/ic_launcher" android:allowBackup="false" android:theme="@android:style/Theme.Material.Light.NoActionBar">
    <activity android:name="ru.kurer.app.MainActivity" android:exported="true" android:windowSoftInputMode="adjustResize" android:launchMode="singleTop">
      <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
    </activity>
    <provider android:name="ru.kurer.app.ApkProvider" android:authorities="$PKG.apk" android:exported="false" android:grantUriPermissions="true"/>
    <service android:name="ru.kurer.app.Watcher" android:exported="false" android:foregroundServiceType="dataSync"/>
    <receiver android:name="ru.kurer.app.BootReceiver" android:exported="false">
      <intent-filter><action android:name="android.intent.action.BOOT_COMPLETED"/><action android:name="android.intent.action.MY_PACKAGE_REPLACED"/></intent-filter>
    </receiver>
  </application>
</manifest>
XML
$K/kotlinc.sh -jvm-target 1.8 -Xsam-conversions=class -Xlambdas=class -classpath $JAR:$K/lib17/kotlin-stdlib-1.7.22.jar -d $B/classes $K/src/ru/kurer/app/*.kt $B/gen/Role.kt 2>&1 | grep -v "JAVA_TOOL\|^warning" || true
[ -f $B/classes/ru/kurer/app/MainActivity.class ] || { echo "compile failed"; exit 1; }
cp -r $K/stdlib17/kotlin $B/classes/
dalvik-exchange --dex --min-sdk-version=21 --output=$B/classes.dex $B/classes
aapt package -f -M $B/AndroidManifest.xml -S $B/res -A $B/assets -I $FW -F $B/unsigned.apk
(cd $B && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f 4 $B/unsigned.apk $B/aligned.apk
apksigner sign --ks /home/claude/apk/keystore.jks --ks-pass pass:kurer123 --key-pass pass:kurer123 --out $B/out.apk $B/aligned.apk
apksigner verify $B/out.apk && echo "built $B/out.apk $(du -h $B/out.apk|cut -f1)"
