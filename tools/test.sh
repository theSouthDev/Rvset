#!/usr/bin/env bash
# Run the JVM-side unit tests and the MCP end-to-end test.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

mkdir -p test/jvm/out
javac -encoding UTF-8 -classpath test/jvm/json.jar:test/jvm/rhino.jar:module/libs/libxposed-api-102.jar -d test/jvm/out \
  test/jvm/src/de/robv/android/xposed/*.java \
  test/jvm/src/android/os/*.java \
  test/jvm/src/android/app/*.java \
  test/jvm/src/android/content/*.java \
  test/jvm/src/android/widget/*.java \
  test/jvm/src/com/rvset/hook/ActivityTracker.java \
  test/jvm/src/com/rvset/hook/AppInfoProvider.java \
  test/jvm/src/com/rvset/hook/CrashCenter.java \
  test/jvm/src/com/rvset/hook/ApkProvider.java \
  test/jvm/src/com/rvset/hook/UiDriver.java \
  module/app/src/main/java/com/rvset/hook/PluginManager.java \
  test/jvm/src/com/rvset/hook/RpcServer.java \
  test/jvm/src/com/rvset/hook/NativeBridge.java \
  test/jvm/src/com/rvset/hook/NativeManager.java \
  test/jvm/src/com/rvset/hook/LocalRpcServer.java \
  test/jvm/src/com/rvset/hook/BackgroundManager.java \
  test/jvm/src/com/rvset/hook/TestMain.java \
  module/app/src/main/java/com/rvset/hook/Hooks.java \
  module/app/src/main/java/com/rvset/hook/AppContext.java \
  module/app/src/main/java/com/rvset/hook/Values.java \
  module/app/src/main/java/com/rvset/hook/RefStore.java \
  module/app/src/main/java/com/rvset/hook/LogBuffer.java \
  module/app/src/main/java/com/rvset/hook/Config.java \
  module/app/src/main/java/com/rvset/hook/Dispatcher.java \
  module/app/src/main/java/com/rvset/hook/HookManager.java \
  module/app/src/main/java/com/rvset/hook/JsHook.java \
  module/app/src/main/java/com/rvset/hook/ClassRegistry.java
java -classpath test/jvm/out:test/jvm/json.jar:test/jvm/rhino.jar:module/libs/libxposed-api-102.jar com.rvset.hook.TestMain
echo
python3 test/test_mcp.py

# --- server streaming test (real RpcServer + EventStream) ---
rm -rf test/jvm/server-out && mkdir -p test/jvm/server-out
javac -encoding UTF-8 -classpath test/jvm/json.jar:test/jvm/rhino.jar:module/libs/libxposed-api-102.jar -d test/jvm/server-out \
  test/jvm/src/de/robv/android/xposed/*.java \
  test/jvm/src/android/os/*.java \
  test/jvm/src/android/app/*.java \
  test/jvm/src/android/content/*.java \
  test/jvm/src/android/widget/*.java \
  test/jvm/src/com/rvset/hook/ActivityTracker.java \
  test/jvm/src/com/rvset/hook/AppInfoProvider.java \
  test/jvm/src/com/rvset/hook/CrashCenter.java \
  test/jvm/src/com/rvset/hook/ApkProvider.java \
  test/jvm/src/com/rvset/hook/UiDriver.java \
  module/app/src/main/java/com/rvset/hook/PluginManager.java \
  test/jvm/src/com/rvset/hook/NativeBridge.java \
  test/jvm/src/com/rvset/hook/NativeManager.java \
  test/jvm/src/com/rvset/hook/LocalRpcServer.java \
  test/jvm/src/com/rvset/hook/BackgroundManager.java \
  test/jvm/src/com/rvset/hook/ServerTestMain.java \
  module/app/src/main/java/com/rvset/hook/Hooks.java \
  module/app/src/main/java/com/rvset/hook/AppContext.java \
  module/app/src/main/java/com/rvset/hook/Values.java \
  module/app/src/main/java/com/rvset/hook/RefStore.java \
  module/app/src/main/java/com/rvset/hook/LogBuffer.java \
  module/app/src/main/java/com/rvset/hook/Config.java \
  module/app/src/main/java/com/rvset/hook/Dispatcher.java \
  module/app/src/main/java/com/rvset/hook/HookManager.java \
  module/app/src/main/java/com/rvset/hook/JsHook.java \
  module/app/src/main/java/com/rvset/hook/ClassRegistry.java \
  module/app/src/main/java/com/rvset/hook/RpcServer.java \
  module/app/src/main/java/com/rvset/hook/EventStream.java \
  module/app/src/main/java/com/rvset/hook/McpHttp.java
java -classpath test/jvm/server-out:test/jvm/json.jar:test/jvm/rhino.jar:module/libs/libxposed-api-102.jar com.rvset.hook.ServerTestMain
