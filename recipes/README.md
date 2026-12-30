# Rvset 功能脚本（运行期插件）

这些 `.js` 文件在**目标 App 进程内**运行，通过 Rvset 的 `rvset` API 安装 Hook、改 UI、去广告、改背景等，
不需要修改 Rvset 源码或重新打包 APK。

## 加载方式

- **MCP**（直连 `http://127.0.0.1:<port>/mcp` 或 stdio 桥）：
  `lsp_plugin_load(name="remove_ads", source="<JS 源码>", config={...})`，用 `lsp_plugin_list` / `lsp_plugin_unload` 管理。
- **Rvset 界面**：注入 → 功能脚本 → 导入 JS（文件保存到 Rvset 私有目录，自动发送到所有已注入进程）。
- 同名插件重载时会先自动卸载旧版本。

## `rvset` API

| 方法 | 说明 |
|---|---|
| `rvset.hook(cls, method, onEnter)` / `rvset.hook(cls, method, onEnter, onLeave)` | Hook 所有同名重载；`method="<init>"` 挂构造器；返回 hook id |
| `rvset.hookEx(cls, method, params, onEnter, onLeave)` | 指定参数类型数组（如 `["int","java.lang.String"]`） |
| `rvset.unhook(id)` | 取消某个 hook |
| `rvset.log(msg)` / `rvset.toast(msg)` | 写入 Rvset 日志 / 弹 Toast |
| `rvset.currentActivity()` | 当前 resumed 的 Activity（可能为 null） |
| `rvset.runOnUiThread(fn)` | 在主线程执行 JS 函数（改 View 用） |
| `rvset.findClasses(pattern)` | 在当前进程已加载类名里搜索 |
| `rvset.setBackgroundImage(base64[, mode, alpha, scrim, reveal, overlay])` / `rvset.clearBackground()` | 当前 App 背景图（overlay=-1 时 SurfaceView 自动 30% 叠加） |
| `rvset.packageName()` / `rvset.processName()` | 当前包/进程 |

回调 `ctx`：`phase()` `className()` `methodName()` `getArg(i)` `setArg(i,v)` `argString(i)` `argType(i)`
`getThis()` `getResult()` `setResult(v)` `getThrowable()` `returnType()` `log(msg)` `ref(obj)` `deref(id)` `threadName()`。

顶层可直接读取 `packageName`、`processName`、`config`（来自 `lsp_plugin_load` 的 `config` 参数）。
脚本还可以使用 Rhino 的 Java 互操作（`Packages.android...` 等）。

## 双岛开合底部栏（可选，纯 JS）

导入并加载 `recipes/dual_island_bar.js`：用 JS 直接构造 Android TextView/LinearLayout + TransitionManager，通过 rvset.hook 监听 View.onTouchEvent
绘制底部双岛；点一个展开变蓝、另一个收成圆形，再点合回等宽；`forward` 时把点击转发给原 App 底部栏的
对应比例位置（用于切页）。`recipes/clear_dual_island_bar.js` 负责移除该栏。不需要 Rvset 更新。
