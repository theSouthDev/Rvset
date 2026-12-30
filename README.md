<div align="center">

<img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icon.png" width="120" height="120" alt="Rvset icon">

<h1>Rvset</h1>

<p><b>把 AI Agent 直接放进目标 App 里做逆向。</b></p>

<p><sub>LSPosed 动态插桩 + 进程内 MCP 服务器 &nbsp;·&nbsp; Android ARM64 &nbsp;·&nbsp; libxposed API 102</sub></p>

<p>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-0a84ff?style=flat-square" alt="License: MIT"></a>
  <a href="docs/manual.md#已知限制"><img src="https://img.shields.io/badge/Platform-Android%20ARM64-30d158?style=flat-square" alt="Platform: Android ARM64"></a>
  <a href="docs/manual.md#安装--启用"><img src="https://img.shields.io/badge/LSPosed-API%20102-5e5ce6?style=flat-square" alt="LSPosed API 102"></a>
  <a href="docs/manual.md#直接连接-mcp无需桥进程"><img src="https://img.shields.io/badge/MCP-Streamable%20HTTP-ff9f0a?style=flat-square" alt="MCP Streamable HTTP"></a>
  <a href="#mcp-工具46-个"><img src="https://img.shields.io/badge/Tools-46-64d2ff?style=flat-square" alt="46 MCP tools"></a>
</p>

<a href="#快速开始"><b>快速开始</b></a> &nbsp;·&nbsp;
<a href="#核心能力">核心能力</a> &nbsp;·&nbsp;
<a href="#架构">架构</a> &nbsp;·&nbsp;
<a href="#mcp-工具46-个">MCP 工具</a> &nbsp;·&nbsp;
<a href="docs/manual.md">完整手册</a>

</div>

---

## 下载

**<a href="https://github.com/theSouthDev/Rvset/releases/latest">GitHub Releases</a>** &nbsp;·&nbsp; **<a href="dist/Rvset-0.7.0.apk">dist/Rvset-0.7.0.apk</a>**（仓库内直链，872 KB）

| 文件名 | 包名 | 版本 | SHA-256 |
|---|---|---|---|
| `Rvset-0.7.0.apk` | `com.rvset.hook` | 23 / 0.7.0 | `dd00e393d01fc7788f1e5532590989ce6cb3d03308a2f20954cb55163a5bc94e` |

APK 已用 apksigner 签名（v1 + v2）；完整性校验：

```bash
echo "dd00e393d01fc7788f1e5532590989ce6cb3d03308a2f20954cb55163a5bc94e  Rvset-0.7.0.apk" | sha256sum -c
```

> 0.7.0 起包名是 `com.rvset.hook`（新的应用 ID）：装完要在 LSPosed 里重新启用 Rvset、重新勾选作用域；旧包名的模块先卸载，避免重复注入。

---

## 这是什么

**Rvset** 是一个 LSPosed 模块，也是一个 **MCP 服务器**。

把它勾进目标 App 的作用域后，目标进程里会直接多出一个本机 MCP 端点：

```text
http://127.0.0.1:27042/mcp
```

Claude、Cursor 或者任何支持 MCP 的 Agent 连上来，就能在这个进程里 **列类、查方法、装 Hook、改返回值、读寄存器、点按钮** —— 不用 adb，不用 frida-server，不用把东西拖回电脑。

> 不需要 Rvset App 常驻后台。App 只负责选进程、导脚本、看状态；注入后的目标进程自己带着 MCP 服务跑。

---

## 核心能力

| 能力 | 说明 |
|---|---|
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/mcp.png" width="22" height="22" align="absmiddle" alt=""> **MCP 直连** | 每个注入进程自带 Streamable HTTP MCP：`initialize` / `tools/list` / `tools/call` / `ping`，兼容 4 个协议版本；也可走 stdio 桥或抽象 Unix socket |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/java.png" width="22" height="22" align="absmiddle" alt=""> **Java 逆向** | 枚举 APK 全部类名、列出方法/字段、导出类结构、读 APK 拆分与 SHA-256 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/reflect.png" width="22" height="22" align="absmiddle" alt=""> **反射调用** | 调用静态 / 实例方法、构造对象、读写静态与实例字段，对象以 `ref` 传递 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/hook.png" width="22" height="22" align="absmiddle" alt=""> **Java Hook** | Hook 任意方法和构造器：参数、`this`、返回值、异常、耗时、调用栈；支持 `override`、`set_args`、Rhino 脚本 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/native.png" width="22" height="22" align="absmiddle" alt=""> **原生插桩** | ARM64 Dobby 入口插桩，读写 `x0–x7`、读内存/字符串；追踪 8 个 libc 系统调用符号 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/rhino.png" width="22" height="22" align="absmiddle" alt=""> **Rhino JS** | enter / leave 两阶段脚本，可改参数、改返回值；脚本插件运行期热加载 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/plugin.png" width="22" height="22" align="absmiddle" alt=""> **运行期插件** | 每个脚本单独选目标进程，目标启动时自动加载，Rvset App 不需要挂在后台 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/ui.png" width="22" height="22" align="absmiddle" alt=""> **UI 自动化** | 在进程内操作 View 树：读界面、找控件、点击、输入、返回、启动页面，不依赖无障碍服务 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/events.png" width="22" height="22" align="absmiddle" alt=""> **事件流** | Hook / Native / 日志事件实时缓冲，轮询、SSE、WebSocket 三种消费方式 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/crash.png" width="22" height="22" align="absmiddle" alt=""> **崩溃诊断** | Java 未捕获异常堆栈、最近日志，以及系统历史退出原因：CRASH / ANR / SIGNALED / LOW_MEMORY 等 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/apk.png" width="22" height="22" align="absmiddle" alt=""> **APK 静态分析** | base / split APK 路径、大小、哈希，分块读取字节给外部反编译工具 |
| <img src="https://cdn.jsdelivr.net/gh/theSouthDev/Rvset@main/docs/icons/transport.png" width="22" height="22" align="absmiddle" alt=""> **双传输** | TCP `127.0.0.1:27042–27057`，或抽象 Unix socket `@rvset_<port>`（目标没有 INTERNET 权限也能用） |

> 上面这 12 个图标不是 emoji，也不是哪个图标库：`tools/make_readme_icons.py` 用 24×24 线条手绘、再光栅化成 48×48 PNG，源文件在 [`docs/icons/`](docs/icons/)。

---

## 架构

```text
MCP client (Claude / Cursor / ...)
        │  MCP Streamable HTTP  http://127.0.0.1:<port>/mcp
        │  （或 stdio: mcp_server.py → HTTP / Unix）
        ▼
┌─────────────────────── target app process ───────────────────────┐
│  RpcServer   /mcp  /rpc  /events/stream  /ws                     │
│  LocalRpcServer   @rvset_<port> (Unix socket)                    │
│  Dispatcher · RefStore · LogBuffer                               │
│  HookManager · JsHook (Rhino)          ← Java 层                 │
│  ClassRegistry                                                   │
│  NativeManager · DobbyInstrument (ARM64) ← 原生层                │
└──────────────────────────────────────────────────────────────────┘
        ▲
        │ libxposed getRemotePreferences("rvset_config")，1 秒轮询
Rvset UI（选进程 / 导脚本 / 看状态）
```

---

## 快速开始

**1. 安装 APK** — 需要一台 Android ARM64 设备，已安装 LSPosed（提供 libxposed API 102）。

**2. 在 LSPosed 里启用 Rvset**，作用域勾选你要调试的目标 App。

**3. 强行停止并重启目标 App** —— 让模块注入。

**4. 打开 Rvset**，在「注入」面板复制当前进程的 MCP 地址。

**5. 把 MCP 地址填进 Agent 的配置里**：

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

> 多进程 App 每个进程占一个端口，端口各不相同；UI 的「作用域进程」卡片里每个进程的 MCP 地址可一键复制。
> 目标没有 INTERNET 权限时，改用仓库里的零依赖 stdio 桥 `mcp/mcp_server.py`，它会在 TCP 和 Unix socket 之间自动选择。

然后让 Agent 调 `lsp_targets`、`lsp_find_classes`，开始干活。

---

## MCP 工具（46 个）

<details>
<summary><b>Java 层（25）</b></summary>

`lsp_targets` `lsp_attach` `lsp_info` `lsp_find_classes` `lsp_list_methods` `lsp_dump_class` `lsp_list_fields`
`lsp_hook`（`params` / `stack` / `override` / `set_args` / `script`） `lsp_unhook` `lsp_unhook_all` `lsp_list_hooks`
`lsp_events` `lsp_wait_events` `lsp_clear_events` `lsp_logs` `lsp_clear_logs`
`lsp_call_static` `lsp_call_instance` `lsp_new_instance` `lsp_get_static_field` `lsp_set_static_field`
`lsp_get_fields` `lsp_get_field` `lsp_set_field` `lsp_ref_info`

</details>

<details>
<summary><b>原生层（7）</b></summary>

`lsp_native_hook` `lsp_native_unhook` `lsp_native_hooks` `lsp_native_events` `lsp_native_clear_events` `lsp_native_trace` `lsp_native_info`

</details>

<details>
<summary><b>运行期插件（4）</b></summary>

`lsp_plugin_load` `lsp_plugin_unload` `lsp_plugin_unload_all` `lsp_plugin_list`

</details>

<details>
<summary><b>诊断与静态分析（3）</b></summary>

`lsp_crash_info` `lsp_apk_info` `lsp_apk_read`

</details>

<details>
<summary><b>UI 自动化（7）</b></summary>

`lsp_ui_state` `lsp_ui_tree` `lsp_ui_find` `lsp_ui_click` `lsp_ui_input` `lsp_ui_back` `lsp_ui_launch`

</details>

---

## 一个 Hook 长什么样

```js
// phase: "enter" | "leave"；结果与异常绑定为 result / exception
if (phase === "enter") {
  helper.log("sign(" + helper.argString(0) + ")");
  helper.setArg(0, "admin");
}
if (phase === "leave" && result === "denied") {
  helper.setResult("granted");
}
```

绑定：`phase, className, methodName, thisObj, args, result, exception, helper`。
`helper` 提供 `getArg(i)` `argString(i)` `argType(i)` `setArg(i,v)` `setResult(v)` `getResult()`
`getThrowable()` `returnType()` `ref(obj)` `deref(id)` `log(msg)` `threadName()`。

原生插桩（Dobby，ARM64）：

```text
lsp_native_hook(symbol="open", script="if (phase==='enter') helper.log(helper.readCString(0));")
lsp_native_events(since=0)
lsp_native_trace(enable=true)
```

---

## 界面

浅色 iOS 风格分组界面：#F2F2F7 背景、白色 16dp 圆角卡片、系统蓝 `#007AFF`。
顶部两枚胶囊「注入」「调试」可以开合切换；下方是实时状态、MCP 地址一键复制、作用域进程卡片，
以及 Hook / Native / 日志三路实时 feed。

---

## 文档与构建

| 想看什么 | 去哪 |
|---|---|
| 安装、端口、配置同步、RPC 方法、SSE/WS 接入 | [完整的 README 手册](docs/manual.md) |
| 46 个 MCP 工具的分组清单 | [README · MCP 工具](#mcp-工具46-个) |
| 怎么编译 APK 和原生库 | [手册 · 构建](docs/manual.md#构建) |
| 示例脚本 | [`recipes/`](recipes/) |

```bash
# 一条命令重建 APK（需要 JDK / aapt2 / android.jar，原生库需要 Zig + NDK sysroot）
bash tools/build_module.sh
# 跳过原生库重编
SKIP_NATIVE=1 bash tools/build_module.sh
```

---

## 已知限制

- **原生**：仅 ARM64；Dobby 入口插桩不捕获返回值；libc 追踪只覆盖 `open / openat / read / write / close / connect / dlopen / dlsym`。
- 原生 `.so` 从模块 APK 跨进程加载能否成功取决于设备的 linker / SELinux 策略；失败时 Java 功能不受影响。
- UI 依赖 `usesCleartextTraffic=true` 访问 `127.0.0.1`；回环端口默认无鉴权（可设 Token）。
- `override` / `set_args` 对 `<init>` 不生效（构造器只记录事件与脚本）。
- 设置通过 libxposed `getRemotePreferences` 每秒轮询同步；LSPosed 版本不支持远程 prefs 时按默认值运行。

完整列表见 [手册 · 已知限制](docs/manual.md#已知限制)。

---

## 许可

- 项目代码：**MIT**（[LICENSE](LICENSE)）
- `module/third_party/dobby`：Apache-2.0
- `module/libs/rhino-1.7.14.jar`：Mozilla Rhino，MPL-2.0
- libxposed API：Apache-2.0

详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
