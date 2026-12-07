#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_JAR:=${ANDROID_HOME:-}/platforms/android-28/android.jar}"
: "${BUILD_TOOLS:=${ANDROID_HOME:-}/build-tools/34.0.0}"
: "${JAVA_HOME:?Set JAVA_HOME to a JDK}"
export PATH="$JAVA_HOME/bin:$PATH"
out=build
mkdir -p "$out"
work=$(mktemp -d "$out/staging.XXXXXX")
trap 'rm -rf "$work"' EXIT
paho="$out/org.eclipse.paho.client.mqttv3-1.2.5.jar"
if [[ ! -f "$paho" ]]; then
    curl -fsSL --retry 2 -o "$work/paho.jar" "https://repo.maven.apache.org/maven2/org/eclipse/paho/org.eclipse.paho.client.mqttv3/1.2.5/org.eclipse.paho.client.mqttv3-1.2.5.jar"
    mv "$work/paho.jar" "$paho"
fi
echo "59914287adac506a28d5e8172eed262a22605f3df4d426b9d92f41dae2448185  $paho" | shasum -a 256 -c -
mkdir "$work/classes"
"$BUILD_TOOLS/aapt2" compile --dir res -o "$work/resources.zip"
"$BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java "$work/generated" -o "$work/app.apk" "$work/resources.zip"
javac --release 8 -classpath "$ANDROID_JAR:$paho" -d "$work/classes" src/*.java "$work/generated/org/firej/kabinet/R.java"
"$BUILD_TOOLS/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$work" "$paho" "$work"/classes/org/firej/kabinet/*.class
unzip -qo "$paho" 'META-INF/services/*' 'org/eclipse/paho/client/mqttv3/internal/nls/*.properties' about.html -d "$work"
(cd "$work" && zip -q -0 -r app.apk classes.dex META-INF/services org/eclipse/paho/client/mqttv3/internal/nls about.html)
"$BUILD_TOOLS/zipalign" -f 4 "$work/app.apk" "$work/aligned.apk"
key="$out/dev-key.p12"
if [[ ! -f "$key" ]]; then
    (umask 077; keytool -genkeypair -keystore "$key" -storetype PKCS12 -storepass android -alias panel -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Kabinet Panel Local Build")
fi
"$BUILD_TOOLS/apksigner" sign --ks "$key" --ks-pass pass:android --out "$work/firej-panel.apk" "$work/aligned.apk"
"$BUILD_TOOLS/apksigner" verify "$work/firej-panel.apk"
mv "$work/firej-panel.apk" "$out/firej-panel.apk"
