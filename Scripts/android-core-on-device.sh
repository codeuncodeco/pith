#!/bin/zsh
# Runs the Kotlin core's tests on an Android device or emulator, because Android's
# regex engine and code pages differ from desktop Java's.
#   ANDROID_SERIAL=emulator-5554 Scripts/android-core-on-device.sh [TestClass ...]
set -euo pipefail
ROOT=${0:A:h:h}
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
BT=$(ls -d $SDK/build-tools/* | sort -V | tail -1)
export JAVA_HOME=${JAVA_HOME:-/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home}
W=$(mktemp -d /tmp/pith-devtests.XXXX)
INIT=$W/cp.gradle
cat > $INIT <<'G'
allprojects { if (name == "core") tasks.register("printTestClasspath") {
    dependsOn("testClasses"); def cp = project.sourceSets.getByName("test").runtimeClasspath
    doLast { println("CP=" + cp.asPath) } } }
G
cd $ROOT/android
./gradlew -q --no-configuration-cache -I $INIT :core:printTestClasspath | grep '^CP=' | sed 's/^CP=//' | tr ':' '\n' > $W/cp.txt
mkdir $W/classes
for d in core/build/classes/java/test core/build/classes/kotlin/test core/build/classes/java/main core/build/classes/kotlin/main core/build/resources/main core/build/resources/test; do
  [[ -d $d ]] && cp -R $d/. $W/classes/
done
(cd $W/classes && $JAVA_HOME/bin/jar cf $W/core.jar .)
JARS=("${(@f)$(grep '\.jar$' $W/cp.txt)}")
$BT/d8 --min-api 29 --release --lib $SDK/platforms/android-36/android.jar --output $W/dex.jar $W/core.jar "${JARS[@]}" 2>&1 | grep -vi '^warning' || true
A=$SDK/platform-tools/adb
$A shell rm -rf /data/local/tmp/pith-fixtures
$A push $ROOT/fixtures /data/local/tmp/pith-fixtures >/dev/null
$A push $W/dex.jar /data/local/tmp/pith-core-tests.jar >/dev/null
if (( $# )); then TESTS=("${@/#/com.codeuncode.pith.core.}")
else TESTS=(); for f in core/src/test/kotlin/com/codeuncode/pith/core/*Test.kt; do TESTS+=com.codeuncode.pith.core.${f:t:r}; done; fi
$A shell "CLASSPATH=/data/local/tmp/pith-core-tests.jar app_process -Xmx1g -Dpith.fixtures=/data/local/tmp/pith-fixtures /data/local/tmp org.junit.runner.JUnitCore ${TESTS[*]}" | tee $W/out.txt | grep -vE '^\s+at '
rm -rf $W
