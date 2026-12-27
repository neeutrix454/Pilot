set -x
A=pl.tymon.pilotmibox; mkdir -p shots
cp app/build/outputs/apk/debug/app-debug.apk real.apk
sed -i 's/applicationId = .*/applicationId = "com.samsung.android.oneconnect"/' app/build.gradle.kts; gradle -q :app:assembleDebug; cp app/build/outputs/apk/debug/app-debug.apk fake.apk
SM=$ANDROID_HOME/cmdline-tools/latest/bin; export ANDROID_AVD_HOME=$HOME/.android/avd; mkdir -p $ANDROID_AVD_HOME
sudo chmod 666 /dev/kvm
IMG=$($SM/sdkmanager --list 2>/dev/null | grep -oE "system-images;android-37[^ ;]*;google_apis[a-z0-9_]*;x86_64" | head -1); IMG=${IMG:-"system-images;android-36;google_apis;x86_64"}; echo "OBRAZ $IMG"; yes | $SM/sdkmanager "$IMG" emulator platform-tools >/dev/null
echo no | $SM/avdmanager create avd -n t -k "$IMG" -d pixel_6
export PATH=$ANDROID_HOME/platform-tools:$PATH
nohup $ANDROID_HOME/emulator/emulator -avd t -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot >emu.log 2>&1 &
timeout 420 adb wait-for-device shell 'while [ -z "$(getprop sys.boot_completed)" ]; do sleep 2; done'; sleep 20
adb install -r real.apk
shot(){ adb exec-out screencap -p > shots/$1.png; }
tap(){ adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml > u.xml; c=$(python3 ci/find.py "$1"); echo "tap $1 $c"; [ -n "$c" ] && adb shell input tap $c; }
adb logcat -c; adb shell am start -W -n $A/.MainActivity; sleep 8; shot 0-zgoda; tap Allow; sleep 5; shot 1-start; adb shell getprop ro.build.version.sdk > shots/sdk.txt
adb shell am force-stop $A
adb shell "run-as $A cat shared_prefs/pilot.xml" | sed 's#</map>#<string name="ids">1,2</string><string name="current">2</string><string name="d1.type">MIBOX</string><string name="d1.name">Mi Box</string><string name="d1.host">10.0.2.99</string><string name="d2.type">SAMSUNG</string><string name="d2.name">TV</string><string name="d2.host">10.0.2.2</string></map>#' > pilot.xml
adb push pilot.xml /data/local/tmp/; adb shell "run-as $A cp /data/local/tmp/pilot.xml shared_prefs/pilot.xml"
adb shell am start -W -n $A/.MainActivity; sleep 5; shot 2-mibox
top(){ adb shell dumpsys activity activities | grep -m1 -iE "topResumedActivity" | tee -a shots/top.txt; }
tap "Samsung"; sleep 5; shot 3-bez-smartthings; top
adb install -r fake.apk
adb shell am start -W -n $A/.MainActivity; sleep 3
tap "Samsung"; sleep 5; top
adb shell am start -W -n $A/.MainActivity; sleep 3; tap "Urządzenia"; sleep 3; shot 4-lista
tap "Telewizor Samsung"; sleep 5; top
adb shell "run-as $A cat shared_prefs/pilot.xml" | sed -E 's/(name="(key|cert)">)[^<]*/\1../' > shots/prefs.txt
adb logcat -d | grep -E "FATAL|E AndroidRuntime" > shots/crash.txt || true
