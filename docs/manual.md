# Rvset — LSPosed 动态插桩 + MCP

> 模块显示名、界面、图标、抽象 socket 前缀均为 **Rvset**。
> 0.7.0 起包名为 `com.rvset.hook`。这是一个新的应用 ID：需要重新安装、在 LSPosed 里启用新模块并重新选择作用域；旧包名的模块请卸载，避免重复注入。MCP 协议名与示例 serverName 为 `rvset`。

Rvset 把 LSPosed 模块当作注入目标进程的「Java + 原生插桩终端」：

- Java 方法 Hook（XposedBridge/ART）：参数、this、返回值、异常、调用栈
- `override` / `set_args` / **Rhino JS 脚本**（enter/leave 两阶段，可改参数、改返回值）
- 反射调用、构造对象、读写字段、对象 ref
- **原生 ARM64 入口插桩（Dobby）** + **libc 函数追踪**（open/openat/read/write/close/connect/dlopen/dlsym）
- **SSE / WebSocket** 事件推送
- 双传输：`127.0.0.1:27042..` HTTP，以及**抽象 Unix socket `@rvset_<port>`**（目标没有 INTERNET 权限也能用）
- RPC Token 鉴权（HTTP 头 / `token` 查询参数 / Unix socket 请求字段）
- **内置 MCP 服务器**：每个注入进程直接提供 `http://127.0.0.1:<port>/mcp`（Streamable HTTP：initialize / tools/list / tools/call，46 工具）；另附 stdio 桥 `mcp/mcp_server.py`（给只支持 stdio 的客户端或 Unix socket 目标）
- **iOS 风格界面**：分组卡片、大圆角、柔和阴影、系统蓝强调色；双岛开合动画、启动动画、全自绘图标与 App 图标
- **实时调试面板**：按进程显示已注入状态/Hook 数/事件数/类数；Hook / Native / 日志三路实时 feed

```
MCP client (Claude / Cursor / DSH / ...)
        │ MCP Streamable HTTP  http://127.0.0.1:<port>/mcp
        │   （或 stdio: mcp_server.py -> HTTP / unix）
        ▼
                                 target app process
                                 ├ RpcServer /mcp + /rpc + /events/stream + /ws
                                 ├ LocalRpcServer @rvset_<port>
                                 ├ Dispatcher + RefStore + LogBuffer
                                 ├ HookManager + JsHook (Rhino)
                                 ├ ClassRegistry
                                 └ NativeManager + DobbyInstrument (ARM64)
Rvset UI ── SharedPreferences("rvset_config") ──► Config（注入进程每秒轮询）
```

## 目录

| 路径 | 说明 |
|---|---|
| `module/app/src/main/java/com/rvset/hook/` | 模块与界面源码 |
| `module/build/Rvset.apk` | 构建产物（签名 APK） |
| `MainActivity.java` | 仪表盘（注入 / 实时调试 / 设置 / 传输） |
| `Glyphs.java`, `GlyphView.java`, `InkSwitch.java`, `DualIslandHeader.java`, `SplashView.java`, `BrandView.java`, `UiPalette.java` | 全自绘界面组件（iOS 风格） |
| `Config.java` | 目标进程读取 UI 设置（libxposed `getRemotePreferences`，1 秒轮询） |
| `HookManager.java`, `JsHook.java` | Java Hook、事件、脚本 |
| `NativeManager.java`, `JsNative.java`, `NativeBridge.java` | Dobby 插桩、libc 追踪、原生脚本 |
| `LocalRpcServer.java` | 抽象 Unix socket 传输 |
| `EventStream.java` | SSE 与 WebSocket |
| `module/app/src/main/cpp/rvset_native.cpp` | JNI 桥（寄存器、内存读取、Dobby 回调） |
| `module/third_party/dobby/` | Dobby 源码（已打 Android/ELF 兼容补丁） |
| `module/libs/rhino-1.7.14.jar` | JS 引擎（编译期 + 打进 APK） |
| `module/app/src/main/res/` | 自绘图标（由 `tools/make_icons.py` 生成） |
| `mcp/mcp_server.py` | 零依赖 MCP stdio 桥（46 工具，可选） |
| `tools/build_native.sh` | 用 Zig clang + NDK sysroot 编译 `librvset_native.so` |
| `tools/build_module.sh` | 一条命令重建 Rvset APK |
| `tools/make_icons.py` | 重新生成图标 PNG / 自适应图标 |
| `tools/test.sh` | JVM 单测 + MCP 端到端 + 服务端流测试 |

## 构建

APK 构建需要 JDK、`aapt2`、`zip`、`zipalign`、`apksigner` 和 Android SDK 的 `android.jar`（API 34）。
原生库额外需要 **Zig 0.14.1** 和 **NDK r25b 的 sysroot**（只用于头文件和 stub 库，编译器用 Zig 自带的 clang）：

```bash
pip install ziglang==0.14.1
curl -o /tmp/ndk-r25b.zip https://dl.google.com/android/repository/android-ndk-r25b-linux.zip
SYS=/tmp/ndk/android-ndk-r25b/toolchains/llvm/prebuilt/linux-x86_64/sysroot
RT=android-ndk-r25b/toolchains/llvm/prebuilt/linux-x86_64/lib64/clang/14.0.6/lib/linux
unzip -q /tmp/ndk-r25b.zip \
  "android-ndk-r25b/toolchains/llvm/prebuilt/linux-x86_64/sysroot/*" \
  "$RT/libclang_rt.builtins-aarch64-android.a" \
  "$RT/aarch64/libunwind.a" -d /tmp/ndk
# 编译器内建头（stddef.h 等）转发到 Zig 自带的那份
ZIGINC=$(python3 -c "import ziglang,os;print(os.path.join(os.path.dirname(ziglang.__file__),'lib','include'))")
mkdir -p /tmp/ndk/shim/include
for f in "$ZIGINC"/*; do b=$(basename "$f"); [ -f "$f" ] || continue
  [ -e "$SYS/usr/include/$b" ] || [ -e "$SYS/usr/include/aarch64-linux-android/$b" ] || \
    printf '#include "%s"\n' "$f" > "/tmp/ndk/shim/include/$b"
done
cd Rvset
bash tools/build_module.sh          # 默认会重编 native；SKIP_NATIVE=1 可跳过
```

对 Dobby master 做的补丁（都在 `third_party/dobby` 里）：

- 补回被上游删掉的 `source/core/arch/Cpu.h`（最小 include 头）
- `closure_bridge_arm64.asm`：`@PAGE/@PAGEOFF` 在 `__APPLE__` 之外改用 ELF 的 `:lo12:`
- `RuntimeModule` 增加 `load_address`，`ProcessRuntime` 比较器改为 `start()`
- 不编译 `builtin-plugin/SymbolResolver`（上游与 ProcessRuntime 不匹配）；解析符号改用 `dlopen/dlsym` + `/proc/self/maps`

依赖脚本可通过环境变量覆盖：`ANDROID_JAR`、`ANDROID_AAPT2` 等（见 `tools/build_module.sh` 顶部），
原生构建需要 `NDK_SYSROOT`、`NDK_SHIM`、`CLANG_RT`、`CLANG_UNWIND`。

## 安装 / 启用

1. 安装 APK（新包名 `com.rvset.hook`，versionCode 23 / versionName 0.7.0；需在 LSPosed 重新启用并勾选作用域）。
2. LSPosed 管理器启用 **Rvset**，作用域勾选目标 App。
3. 强行停止并重启目标 App，让模块注入。
4. 打开 **Rvset** 应用：启动动画结束后自动展开「注入」面板。

端口：TCP 从基址 27042 起找 16 个空闲端口；抽象 socket 同名槽位 `rvset_27042..27057`（可改基址）。
多进程 App 每个进程各占一个端口；`lsp_targets` 会按 `transport` 列出。
没有 INTERNET 权限的目标不会创建 TCP socket，但 Unix socket 仍可用。

> 目标 App **有 INTERNET 权限** 时 TCP 与 Unix 都会启动；MCP / UI 优先用 TCP，否则用 Unix。
> RPC Token 设置后：HTTP 用 `X-Rvset-Token` 头（或 `Authorization: Bearer <token>`；SSE/WS 也可用 `token=` 查询参数），Unix 用请求里的 `"token"` 字段。
> MCP 桥通过环境变量 `RVSET_TOKEN` 携带同一个值。

## Rvset 界面

- **风格**：浅色 iOS 分组界面——`#F2F2F7` 背景、白色 16dp 圆角卡片、柔和阴影、系统蓝 `#007AFF`、
  绿/橙/红状态色，行内 inset 分隔线，圆角输入框与胶囊按钮。
- **双岛开合**：顶部两枚胶囊「注入」「调试」。点一枚 → 它展开为整行蓝色胶囊、另一枚收成仅图标的白色小岛；
  再点一次合回两枚等宽；点小岛会先合后开切换。下方对应面板交叉淡入。
- **启动动画**：渐变蓝 App 标弹出，`Rvset` 大标题与副标题淡入，两枚小胶囊向两侧分开，然后整层淡出。
- **注入面板**：服务总开关；**连接**卡片包含 **MCP 地址**（`http://127.0.0.1:<port>/mcp`，点击复制）、
  Unix Socket、**MCP stdio 桥**命令与 **mcpServers 配置**复制（HTTP / stdio 两种，不含本机绝对路径）；
  **作用域进程**卡片（目标 App 图标与应用名、包名、状态胶囊、pid/进程、MCP 地址与 unix 地址、
  实时 Hook 数 / 事件数 / 类数 / 原生库加载状态）；
  **功能脚本**卡片（导入 JS 脚本；每个脚本单独选择导入的目标进程，可移除/清除；没有内置功能）；
  设置（端口、记录类名、原生 libc 追踪、自动刷新、RPC Token）。
- **调试题面板**：实时状态点（实时/待机/已关闭），Hook / Native / 日志 **伸缩分段控件**——
  白色指示块在标签间滑动时向两侧拉伸、到达后收回到段宽；最新在前的事件流——Hook 显示 类.方法、参数、
  返回值或异常、线程与耗时；Native 显示符号、格式化后的 libc 调用或 x0–x3、来源与脚本错误；
  日志显示时间、来源、标签胶囊与消息。
- **图标**：全部由 `Glyphs.java` 以 Canvas 绘制（圆头线条、2dp 网格；无 icon font / 系统图标 / emoji）。
  **App 图标**由 `tools/make_icons.py` 自绘：`#64D2FF→#0A84FF→#5856D6` 渐变圆角方 + 白色圆体 R，
  含 adaptive icon 与 mdpi–xxxhdpi 各密度 PNG。

## 直接连接 MCP（无需桥进程）

模块本身就是 MCP Streamable HTTP 服务器。注入进程后，把下面这个**本机地址**填进任何支持
Streamable HTTP 的 MCP 客户端即可（多进程时端口各不相同，界面「作用域进程」里每个进程的
MCP 地址可以直接复制）：

```json
{
  "mcpServers": {
    "rvset": {
      "type": "http",
      "url": "http://127.0.0.1:27042/mcp"
    }
  }
}
```

- `POST /mcp`：JSON-RPC 2.0，支持 `initialize`（协议 2025-11-25 / 2025-06-18 / 2025-03-26 / 2024-11-05）、
  `tools/list`（46 个 `lsp_*` 工具）、`tools/call`、`ping` 等；通知返回 202。
- `GET /mcp` 返回 405（不提供服务端主动流）；`DELETE /mcp` 返回 200。
- 设置 Token 后：用 `Authorization: Bearer <token>` 或 `X-Rvset-Token` 头。
- 每个进程只暴露自己的工具集，`lsp_targets` 返回当前进程；不需要 `lsp_attach`。

### stdio 桥（可选）

只支持 stdio 的客户端、或目标没有 INTERNET 权限只能走 Unix socket 时，用仓库里的
`mcp/mcp_server.py`（零第三方依赖，Python 3.8+）：

```json
{
  "mcpServers": {
    "rvset": {
      "command": "python3",
      "args": ["/path/to/Rvset/mcp/mcp_server.py"]
    }
  }
}
```

- 在仓库目录下运行时也可以写相对路径 `python3 mcp/mcp_server.py`（部分客户端需要 `cwd`）。
- 端口范围 `RVSET_PORTS`（默认 `27042-27057`）；主机 `RVSET_HOST`；Token `RVSET_TOKEN`。
- 多个目标用 `lsp_attach(package=..., process=...)` 选择，传输会自动在 TCP / Unix 间选择。

## MCP 工具（46 个）

**Java 层**
`lsp_targets` / `lsp_attach` / `lsp_info` / `lsp_find_classes` / `lsp_list_methods` / `lsp_dump_class` /
`lsp_list_fields` / `lsp_hook`（`params`、`stack`、`override`、`set_args`、`script`） /
`lsp_unhook` / `lsp_unhook_all` / `lsp_list_hooks` / `lsp_events` / `lsp_wait_events` / `lsp_clear_events` /
`lsp_logs` / `lsp_clear_logs` / `lsp_call_static` / `lsp_call_instance` / `lsp_new_instance` /
`lsp_get_static_field` / `lsp_set_static_field` / `lsp_get_fields` / `lsp_get_field` / `lsp_set_field` / `lsp_ref_info`

**原生层**
`lsp_native_hook`（`symbol`、`library?`、`script?`）/ `lsp_native_unhook` / `lsp_native_hooks` /
`lsp_native_events` / `lsp_native_clear_events` / `lsp_native_trace` / `lsp_native_info`

**运行期功能插件（JS）**
`lsp_plugin_load`（`name`、`source`、`config?`）/ `lsp_plugin_unload` / `lsp_plugin_unload_all` / `lsp_plugin_list`

**崩溃/退出诊断**
`lsp_crash_info`（Java 未捕获异常堆栈 + 最近日志；系统历史退出原因：CRASH / CRASH_NATIVE / ANR / SIGNALED / LOW_MEMORY）

**静态分析（APK）**
`lsp_apk_info` / `lsp_apk_read`（offset、length、split）

**动态 UI 调试（进程内自动化，无需无障碍）**
`lsp_ui_state` / `lsp_ui_tree` / `lsp_ui_find` / `lsp_ui_click`（坐标或选择器）/ `lsp_ui_input` / `lsp_ui_back` / `lsp_ui_launch`

工具返回统一为 JSON 文本；对象带 `ref`；`args` 里的引用写成 `{"ref": id}`，数组写 JSON 数组。

### Java Hook 脚本（Rhino）

```js
// phase 为 "enter" / "leave"；结果或异常绑定为 result / exception
if (phase === "enter") {
  helper.log("sign(" + helper.argString(0) + ")");
  helper.setArg(0, "admin");
}
if (phase === "leave" && result === "denied") {
  helper.setResult("granted");
}
```

绑定：`phase, className, methodName, thisObj, args, result, exception, helper`。
`helper`: `getArg(i)` `argString(i)` `argType(i)` `setArg(i,v)` `setResult(v)` `getResult()`
`getThrowable()` `returnType()` `ref(obj)` `deref(id)` `log(msg)` `threadName()`。
`enter` 阶段 `setResult` 会跳过原方法；`leave` 阶段可再次改返回值。编译错误在挂 Hook 时直接返回；
运行期错误不会打断目标方法，会写入日志并附在事件的 `scriptError` 上。

### 原生插桩（Dobby，ARM64）

```text
lsp_native_hook(symbol="open", script="if (phase==='enter') helper.log(helper.readCString(0));")
lsp_native_events(since=0)
lsp_native_trace(enable=true)
lsp_native_unhook(id=1)
```

- `DobbyInstrument` 是**入口插桩**：回调拿到寄存器上下文，记录 `x0..x7`，脚本可用
  `helper.x(i)` / `xHex(i)` / `setX(i,v)` 读写寄存器（写回会影响即将执行的函数），
  `helper.readCString(reg|addr,max)` / `readHex(reg,bytes)` 读取指针内容。
- **不捕获返回值**（DobbyInstrument 只在入口），需要返回值请用 Java Hook 或后续扩展 wrapper。
- `lsp_native_trace(true)` 或界面「原生 libc 追踪」会挂以下 8 个 libc 符号：
  `open, openat, read, write, close, connect, dlopen, dlsym`，事件里带格式化后的 `call`
  （路径、flags、fd、写入预览、sockaddr 等）。最多 800 条原生事件；日志限速 25 条/秒。
- 原生库以 3 种方式尝试加载：Rvset 的 `nativeLibraryDir` → APK 内 `apk!/lib/arm64-v8a/...` → 复制到目标
  code cache 再加载；失败会写进 UI/日志。加载/插桩是否被目标设备的 SELinux/linker 策略允许，
  取决于设备与 LSPosed，当前环境无法真机验证。

## 配置同步与原生库加载

- 0.6.0 已迁移到 **libxposed Modern API 102**：入口为 `LibXposedEntry extends XposedModule`，
  入口清单是 `META-INF/xposed/java_init.list`，配置是 `META-INF/xposed/module.prop`
  （`minApiVersion=102` / `targetApiVersion=102`）。旧的 `assets/xposed_init`、
  `xposedsharedprefs` 元数据和 `de.robv.android.xposed.*` 依赖全部移除，LSPosed 不再标记 legacy。
- 目标进程通过 `getRemotePreferences("rvset_config")` 读取界面写入的 `rvset_config` prefs；
  界面继续在每次修改脚本/选择进程时写入 `plugin_bundle`，目标进程启动时自动加载选中的 JS 脚本。
- 旧的 before/after Hook 模型由 `Hooks.java` 适配到 libxposed 拦截链（`hook(...).intercept(chain)`），
  不再使用 `XposedBridge`/`XC_MethodHook`。原生 Dobby 部分不受影响。
- 界面 RPC `update_config` 仍保留为兜底；正常运行时不再依赖 Rvset App 在后台。
- 0.6.2 起，类名枚举改为读取目标 App classloader 的 `DexFile.entries()`（反射 `pathList/dexElements`），
  不再挂 `ClassLoader.loadClass` Hook；`lsp_find_classes` 能列出 APK 内的全部类名，同时避免启动白屏。
- 原生库加载仍走 `NativeBridge` 的模块 APK 发现逻辑：从 LSPosed classloader 拿到模块 APK，
  解压 `lib/arm64-v8a/librvset_native.so` 到目标 `code_cache` 后 `System.load`。

## 崩溃与退出日志

模块会在目标进程安装未捕获异常记录器，并把诊断写到应用外部可读的位置：

- Java 未捕获异常：包装 `Thread.setDefaultUncaughtExceptionHandler`，把线程、异常、完整堆栈和最近 120 条
  Rvset 日志写入目标应用私有文件 `rvset_crash_last.txt`，并在崩溃时尝试通过 MediaStore 发布到
  `Download/DSH-Go/rvset-crash-<pkg>-<时间>.txt`。
- 系统退出原因：进程启动/首个 Activity resume 时读取 `ActivityManager.getHistoricalProcessExitReasons`
  （API 30+），对 CRASH / CRASH_NATIVE / ANR / SIGNALED / LOW_MEMORY / INITIALIZATION_FAILURE / FREEZER
  自动发布 `Download/DSH-Go/rvset-exit-<pkg>-<时间>.txt`，并把摘要写入 Rvset 日志（tag `Crash`）。
- `lsp_crash_info` 返回 `lastJavaCrash` 与最近 20 条系统退出记录（原因、描述、进程、可用 trace），
  适合在进程还活着时立刻查询。
- 设置应用内日志缓冲 400 条；崩溃文件不受 1500 字符日志截断影响。

## Agent 自动逆向与动态调试

Rvset 面向 agent 的闭环：**静态分析 → 运行期 hook 试验 → 驱动界面 → 读事件 → 生成/热重载 JS 插件 → 验证**。

1. **静态分析**
   - `lsp_apk_info` 给出 base/split APK 路径、大小、SHA-256、版本。
   - 循环 `lsp_apk_read(offset, length, split)` 把 APK 字节拉出来（每块 ≤512KB），在主机/手机侧用
     jadx / apktool / baksmali 等做反编译、看 Manifest、资源和校验逻辑。
   - 运行期再用 `lsp_find_classes` / `lsp_list_methods` / `lsp_dump_class` / `lsp_list_fields` 验证类是否真的加载。
2. **打开并操作目标界面（动态调试）**
   - `lsp_ui_launch` 从目标进程启动 launcher Activity（或指定 Activity）。
   - `lsp_ui_state` 看当前 Activity；`lsp_ui_tree` 导出 View 树（类名、id、文字、描述、可点击、bounds）；
     `lsp_ui_find` 按选择器查节点。
   - `lsp_ui_click` 点击（`text`/`id`/`desc`/`class`/`index` 或 `x`+`y` 坐标触摸，Compose/Flutter 用 bounds 坐标）；
     `lsp_ui_input` 给 EditText 填字；`lsp_ui_back` 返回。
   - 不需要开启系统无障碍：所有操作在已注入进程内通过目标自己的 View 树/触摸事件完成。
3. **下发 JS 试验 / 功能并热更新**
   - `lsp_plugin_load(name, source, config?)`：agent 可根据静态/动态结果自动生成 JS 插件；
     同名再次 `lsp_plugin_load` 会先卸载旧版本，实现热重载。
   - 插件里 `rvset.hook` / `rvset.hookEx` 安装 Hook，回调 `ctx.log(...)`、`setResult(...)`，
     然后用 `lsp_ui_click` 触发按钮 → `lsp_events` / `lsp_logs` 看参数、返回值、调用栈。
   - 用户也可以在 Rvset 界面「功能脚本 → 导入 JS」导入玩家脚本，AI 通过 MCP 实时下发/替换，
     两条路径都落到同一套 JS 运行时。
4. **循环验证**：改脚本 → 覆盖加载 → 再点界面 → 看事件，确认后 `lsp_plugin_unload` 或保留。
   进程重启后脚本由界面自动重发；纯 MCP 下发的脚本由调用方重新下发。

限制：`lsp_ui_tree` 只覆盖当前 Activity 的窗口（系统弹窗、其他 App、WebView 内部 DOM 不在内）；
自绘界面（Compose/Flutter）通常只能按 bounds 坐标点击；需要系统级跨 App 操作时仍用 `mcp__phone__*`。

## 运行期功能插件（JS，无需改 Rvset）

功能不是写死在 Rvset 里的：通过 MCP 或界面导入 **JS 插件**，在目标进程里运行并安装 Hook。
去广告、背景图、VIP 校验、改 UI 等都可以作为脚本下发，不必重新编译/重装 Rvset。

```text
lsp_plugin_load(name="remove_ads", source="<JS 源码>", config={...})
lsp_plugin_list()
lsp_plugin_unload(name="remove_ads")
lsp_plugin_unload_all()
```

脚本里使用全局 `rvset` 对象（Rhino 执行，可使用 Java 互操作）：

```js
rvset.hook("com.example.AdView", "show", function (ctx) {
  ctx.log("blocked ad");
  ctx.setResult(null);          // void 方法直接拦截
});
// 精确参数类型 + leave 阶段改返回值
rvset.hookEx("com.example.Vip", "isVip", [], null, function (ctx) {
  ctx.setResult(true);
});
```

API：`hook(cls, method, onEnter[, onLeave])`、`hookEx(cls, method, params, onEnter, onLeave)`、
`unhook(id)`、`log`、`toast`、`currentActivity()`、`runOnUiThread(fn)`、`findClasses(pattern)`、
`setBackgroundImage(base64[, mode, alpha, scrim, reveal])`、`clearBackground()`、`packageName()`、`processName()`。
回调 `ctx` 提供 `getArg/setArg/argString/argType/getThis/getResult/setResult/getThrowable/returnType/
className/methodName/phase/log/ref/deref/threadName`。顶层可读 `packageName`、`processName`、`config`。

- 界面：注入 → 功能脚本 → 导入 JS；脚本保存在 Rvset 私有目录。**每个脚本单独选择目标进程**
  （点脚本行的「进程」弹出多选，选择按包/进程保存）；只对选中的、当前运行中的进程 `plugin_load`，
  新进程启动且匹配选择时在刷新中自动加载；「移除」会对已选进程 `plugin_unload` 并删除脚本文件。
- **双岛开合底部栏（纯 JS 示例）**：`recipes/dual_island_bar.js` 用 JS 直接构造 Android TextView/LinearLayout
  + `TransitionManager`，通过 `rvset.hook("android.view.View","onTouchEvent", ...)` 处理触摸并路由原底部栏，在目标 Activity 底部放两个胶囊：点一个展开成蓝色、另一个收成圆形，
  再点合回等宽；`forward` 时向原底部栏对应比例位置转发触摸，保持切页。只有导入 JS 才会出现，
  不依赖任何内置功能；`recipes/clear_dual_island_bar.js` 移除（先卸载插件，再运行清除脚本）。
- 示例脚本在仓库 `recipes/`：`remove_ads.js`（常见广告 SDK 模板）、`background_image.js`（用 config 传图）、
  `vip_unlock_example.js`（改返回值模板）、`recipes/README.md`（完整 API 表）。
- 插件按进程保存在内存里，进程重启后由界面脚本管理器重新下发；纯 MCP 加载的插件需由调用方重新下发。
- 目标进程若同时有多个脚本安装同一方法 Hook，按安装顺序执行；`IN_HOOK` 防递归。

## 背景图（由 JS 脚本提供，不是内置功能）

Rvset 本体没有背景图按钮/内置脚本/RPC 工具；背景图只是一个可导入的 JS 功能：

- 界面：注入 → 功能脚本 → 导入 JS，导入 `recipes/background_image.js`（先把 `IMAGE_BASE64` 换成你的图片 base64），
  然后在进程选择对话框里选中目标进程。
- 或者通过 MCP：`lsp_plugin_load(name="background_image", source=<脚本>, config={"image": "<base64>", "mode": "cover", ...})`。
- 脚本调用的是引擎原语 `rvset.setBackgroundImage(base64, mode, alpha, scrim, reveal)`：
  把当前 Activity 的 window/content 背景替换为 `ImageBackgroundDrawable`（cover/fit/stretch，可调透明度和 scrim）。
- `reveal=true` 会遍历视图树清空面积 ≥45% 内容区的纯色容器背景露出图片；`rvset.clearBackground()` 恢复原背景。
- **Flutter / SurfaceView 应用**：自绘 Surface 是独立不透明图层，window/content 背景看不到。检测到
  SurfaceView/TextureView 时会自动在窗口顶层加一个不可点击的图片叠加层（默认 30% 不透明度，触摸会穿透，
  界面仍可见可操作）；脚本里可用 `config.overlay`（-1 自动 / 0 关闭 / 1..100 透明度）调整。
- 插件 API：`rvset.setBackgroundImage(base64, mode, alpha, scrim, reveal[, overlay])`。
- APK 内置了 `javax.lang.model.SourceVersion` 兼容类，Rhino 的 Java 互操作在 Android 上不会因缺类失败。
- 插件卸载不会自动撤销已应用的背景；需要恢复时导入并加载 `recipes/clear_background.js`（它调用 `rvset.clearBackground()`）。
- 限制：Compose / Flutter / SurfaceView 等自绘不透明表面可能盖住图片；插件来源最大 512KB（图片建议放 config 而不是嵌进脚本）；
  Activity 重建时脚本 Hook 的 onResume 会重新应用。

## 事件推送（SSE / WebSocket）

HTTP `GET`（token 可用 `X-Rvset-Token` 头或 `token=` 查询参数）：

```bash
# SSE：event: hook / log / native / state
curl -N 'http://127.0.0.1:27042/events/stream?since=0&log_since=0&native=1&interval_ms=400'
# 只要 Hook 事件： events=1&logs=0
```

```text
// WebSocket: ws://127.0.0.1:27042/ws?since=0&log_since=0&native=1
{"type":"hello","server":"rvset","version":"0.7.0","events":true,"logs":true,"native":true}
{"type":"batch","time":...,"hooks":[...],"logs":[...],"native":[...]}
```

查询参数：`since`、`log_since`、`native_since`、`events=0|1`、`logs=0|1`、`native=0|1`、`interval_ms`。
服务关闭（界面总开关 off）时推送 `{"type":"state","enabled":false}` 后关闭连接。
SSE 每 10 秒发 `: keepalive`；WS 20 秒无数据时发协议级 ping。

## 抽象 Unix socket

每个进程监听 `@rvset_<port>`（UTF-8 行分隔 JSON）：

```python
import socket, json
s = socket.socket(socket.AF_UNIX)
s.connect("\0rvset_27042")
s.sendall(b'{"method":"ping","params":{},"token":""}\n')
print(s.recv(65536).decode())
# -> {"ok":true,"result":{...}}
```

请求字段 `token` 可选（Token 开启后必填）。MCP 的 `lsp_targets` 同时扫描 TCP 与 Unix，并按 pid/process/package
去重（优先 TCP）。`lsp_attach` 可传 `unix="rvset_27042"` 直连。

## 内部 RPC 方法（/rpc 与 Unix socket）

`ping/info, find_classes, dump_class, list_methods, list_fields, hook, unhook, unhook_all, list_hooks,
events, clear_events, logs, clear_logs, call_static, call_instance, new_instance,
get_static_field, set_static_field, get_fields, get_field, set_field, ref_info,
native_info, native_hook, native_unhook, native_unhook_all, native_list, native_events,
native_clear_events, native_trace, set_background, clear_background, background_info,
app_info, crash_info, plugin_load, plugin_unload, plugin_unload_all, plugin_list,
apk_info, apk_read, ui_state, ui_tree, ui_find, ui_click, ui_input, ui_back, ui_launch`

## 测试

```bash
bash tools/test.sh
```

当前全部通过：

- **81 项 JVM 单测**：反射/类型转换/字段/重载、Hook 事件、override、set_args、构造器、
  `unhook_all`、类名查找、日志、**Rhino 脚本**（setArg/setResult/log/运行期错误/编译错误）
- **MCP 端到端**：mock 模块（TCP + 抽象 Unix 两个进程）↔ `mcp_server.py` ↔ 伪 MCP 客户端，
  46 工具，覆盖 unix 发现/attach、脚本 Hook、native 工具、错误路径
- **31 项服务端流测试**：真实 `RpcServer` + `EventStream` 的 HTTP ping、SSE 握手与推送、
  WebSocket 握手/hello/batch

> 未在真机/LSPosed 上验证：本环境没有可注入设备。APK 已通过 javac/d8/aapt2/签名校验，
> `librvset_native.so` 通过 Zig/NDK 头文件链接（AArch64、无未解析的非 libc 符号）；
> 界面与原生 Hook 的最终表现需要装到有 LSPosed 的手机确认。

## 已知限制

- **Java**：类名表来自目标 APK 的 `DexFile.entries()` 全量枚举（不是运行时已加载集合）；隐藏 API 反射在部分 ROM 上可能受限。
- **原生**：仅 ARM64；`DobbyInstrument` 入口插桩，不捕获返回值；libc 追踪只覆盖上面 8 个符号。
- 原生 .so 从模块 APK 跨进程加载是否成功取决于设备的 linker/SELinux 策略；失败时 UI 日志会写
  `Native library load failed`，Java 功能不受影响。
- 界面开关/Token/端口通过 libxposed `getRemotePreferences` 传播（每秒轮询）；若 LSPosed 版本不支持远程 prefs，
  设置不会生效（模块按默认值运行）。
- UI 依赖 `usesCleartextTraffic=true` 访问 127.0.0.1；目标没有 INTERNET 权限时用 Unix 传输。
- 回环端口默认无鉴权（可设 Token）；SSE/WS 的 token 放查询参数时可能出现在日志里。
- `override`/`set_args` 对 `<init>` 不生效（构造器只记录事件与脚本）；原生脚本无返回值阶段。
- 服务开关只在 RPC/事件/日志层生效，Xposed Hook 仍挂在方法上（只是空转），无法热卸载模块。


## 开源与许可

- 项目代码：MIT（见 `LICENSE`）。
- `module/third_party/dobby`：Apache-2.0（见其 LICENSE）。
- `module/libs/rhino-1.7.14.jar`：Mozilla Rhino，MPL-2.0。
- libxposed API（`module/libs/libxposed-api-102.jar`）：Apache-2.0。
- 详见 `THIRD_PARTY_NOTICES.md`。

没有任何设备相关的绝对路径、固定账号或私有服务依赖；在 Rvset 界面里填写的端口、Token、
作用域都由使用者在自己的设备上设置。
