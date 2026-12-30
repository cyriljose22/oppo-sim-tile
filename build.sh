#!/bin/bash
# Needs: sudo apt install default-jdk-headless aapt aidl apksigner zipalign dalvik-exchange android-sdk-platform-23
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
AIDL_FW=$(dirname "$SDK")/framework.aidl
JC="javac -nowarn -Xlint:none -encoding UTF-8 -source 8 -target 8"
rm -rf build && mkdir -p build/{gen,stubs,classes,test}

echo "== engine tests"
$JC -d build/test src/app/simswitch/SimEngine.java test/app/simswitch/EngineTest.java
java -cp build/test app.simswitch.EngineTest

echo "== resources"
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -I "$SDK" -0 arsc -F build/base.apk

echo "== compile"
for f in $(cd vendor/shizuku-aidl && find . -name '*.aidl'); do aidl -p"$AIDL_FW" -Ivendor/shizuku-aidl -obuild/gen "vendor/shizuku-aidl/$f"; done
aidl -p"$AIDL_FW" -Iaidl -obuild/gen aidl/app/simswitch/ISwitch.aidl
$JC -bootclasspath "$SDK" -d build/stubs $(find stubs -name '*.java')
$JC -bootclasspath "$SDK" -classpath build/stubs -d build/classes $(find src vendor/shizuku build/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output=build/classes.dex build/classes

echo "== package"
(cd build && aapt add base.apk classes.dex >/dev/null)
zipalign -f -p 4 build/base.apk build/aligned.apk
[ -f signing.keystore ] || keytool -genkeypair -keystore signing.keystore -storepass simswitch -keypass simswitch \
    -alias key -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=SIM Switch"
apksigner sign --ks signing.keystore --ks-pass pass:simswitch --min-sdk-version 28 --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out SIM-Switch-1.0.apk build/aligned.apk
apksigner verify --verbose --min-sdk-version 28 SIM-Switch-1.0.apk | head -4
ls -l SIM-Switch-1.0.apk
