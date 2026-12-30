package com.rvset.hook;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.LocalSocket;
import android.net.Uri;
import android.net.LocalSocketAddress;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.util.Base64;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileFilter;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rvset dashboard (iOS grouped style).
 *  - top: brand mark, large title, live status capsule
 *  - two capsules "注入" / "调试" that open and fold into each other
 *  - inject panel: service, endpoints, scoped processes, settings, MCP
 *  - debug panel: live Hook / Native / log feed
 */
public class MainActivity extends Activity {

    private static final String VERSION = "0.7.0";
    private static final String PREFS_NAME = "rvset_config";
    private static final int PORT_TRIES = 16;
    private static final int REQ_PICK_PLUGIN = 4202;

    private static final int BG = UiPalette.BG;
    private static final int CARD = UiPalette.CARD;
    private static final int LABEL = UiPalette.LABEL;
    private static final int LABEL2 = UiPalette.LABEL2;
    private static final int SECONDARY = UiPalette.SECONDARY;
    private static final int TERTIARY = UiPalette.TERTIARY;
    private static final int SEP = UiPalette.SEP;
    private static final int BLUE = UiPalette.BLUE;
    private static final int GREEN = UiPalette.GREEN;
    private static final int ORANGE = UiPalette.ORANGE;
    private static final int RED = UiPalette.RED;
    private static final int PURPLE = UiPalette.PURPLE;
    private static final int CYAN = UiPalette.CYAN;
    private static final int FILL = UiPalette.FILL;
    private static final int FILL2 = UiPalette.FILL2;
    private static final int WHITE = UiPalette.WHITE;

    private static final String MCP_CMD = "python3 mcp/mcp_server.py";
    private static final String MCP_STDIO_CONFIG = "{\n"
            + "  \"mcpServers\": {\n"
            + "    \"rvset\": {\n"
            + "      \"command\": \"python3\",\n"
            + "      \"args\": [\"/path/to/Rvset/mcp/mcp_server.py\"]\n"
            + "    }\n"
            + "  }\n"
            + "}";

    private SharedPreferences prefs;
    private FrameLayout root;
    private LinearLayout uiRoot;
    private SplashView splash;
    private DualIslandHeader islands;
    private FrameLayout panelHost;
    private ScrollView injectPanel;
    private ScrollView debugPanel;
    private LinearLayout restPanel;
    private int currentPanel = -2;

    private LinearLayout statusCapsule;
    private View statusDot;
    private TextView statusText;
    private LinearLayout targetCard;
    private TextView baseValue;
    private TextView unixValue;
    private InkSwitch serviceSwitch;
    private InkSwitch classSwitch;
    private InkSwitch nativeSwitch;
    private InkSwitch autoSwitch;
    private EditText portEdit;
    private EditText tokenEdit;

    private final Map<String, Bitmap> iconCache = new ConcurrentHashMap<>();
    private final Map<String, Long> iconAttempts = new ConcurrentHashMap<>();
    private File pluginDir;
    private TextView pluginCaption;
    private LinearLayout pluginListContainer;
    private final Set<String> pluginLoaded = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final Set<String> pluginSending = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final Map<String, Long> pluginAttempts = new ConcurrentHashMap<>();

    private View liveDot;
    private TextView liveText;
    private ObjectAnimator livePulse;
    private LinearLayout feedList;
    private int feedTab = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final LinkedList<Line> lines = new LinkedList<>();
    private final List<Ev> hookFeed = new ArrayList<>();
    private final List<Ev> nativeFeed = new ArrayList<>();
    private final Map<String, Long> logSince = new ConcurrentHashMap<>();
    private final Map<String, Long> hookSince = new ConcurrentHashMap<>();
    private final Map<String, Long> nativeSince = new ConcurrentHashMap<>();
    private final List<TargetInfo> lastTargets = new ArrayList<>();
    private volatile boolean foreground = false;
    private volatile boolean busy = false;

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        } catch (Throwable ignored) {
        }
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        ensureDefaults();
        writeRuntimePaths();
        initPluginDir();
        buildUi();
        bindPrefs();
        uiLog("Rvset " + VERSION + " 已就绪");
        startSplash();
    }

    private void ensureDefaults() {
        SharedPreferences.Editor ed = prefs.edit();
        if (!prefs.contains("enabled")) ed.putBoolean("enabled", true);
        if (!prefs.contains("port")) ed.putInt("port", 27042);
        if (!prefs.contains("token")) ed.putString("token", "");
        if (!prefs.contains("record_classes")) ed.putBoolean("record_classes", true);
        if (!prefs.contains("auto_refresh")) ed.putBoolean("auto_refresh", true);
        if (!prefs.contains("native_trace")) ed.putBoolean("native_trace", false);
        ed.commit();
    }

    private void makePrefsReadable() {
        try {
            File f = new File(getApplicationInfo().dataDir + "/shared_prefs/" + PREFS_NAME + ".xml");
            if (f.exists()) {
                f.setReadable(true, false);
            }
            File dir = f.getParentFile();
            if (dir != null) {
                dir.setExecutable(true, false);
                dir.setReadable(true, false);
                File data = dir.getParentFile();
                if (data != null) data.setExecutable(true, false);
            }
        } catch (Throwable ignored) {
        }
    }

    private void writeRuntimePaths() {
        try {
            ApplicationInfo ai = getApplicationInfo();
            SharedPreferences.Editor ed = prefs.edit();
            ed.putString("apk_path", ai.sourceDir);
            if (ai.nativeLibraryDir != null) ed.putString("native_lib_dir", ai.nativeLibraryDir);
            ed.commit();
        } catch (Throwable ignored) {
        }
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!foreground) return;
            if (prefs.getBoolean("auto_refresh", true)) refresh();
            handler.postDelayed(this, 1200);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onPause() {
        foreground = false;
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        foreground = false;
        handler.removeCallbacks(ticker);
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // UI skeleton
    // ------------------------------------------------------------------

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        uiRoot = new LinearLayout(this);
        uiRoot.setOrientation(LinearLayout.VERTICAL);
        root.addView(uiRoot, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        uiRoot.addView(buildMasthead());

        islands = new DualIslandHeader(this, "注入", Glyphs.Kind.INJECT, "调试", Glyphs.Kind.STREAM);
        islands.setListener(new DualIslandHeader.Listener() {
            @Override
            public void onOpened(int index) {
                showPanel(index);
            }

            @Override
            public void onClosed() {
                showPanel(-1);
            }
        });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(dp(16), dp(10), dp(16), dp(2));
        uiRoot.addView(islands, hlp);

        panelHost = new FrameLayout(this);
        LinearLayout.LayoutParams phlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        phlp.setMargins(dp(16), dp(6), dp(16), 0);
        uiRoot.addView(panelHost, phlp);

        injectPanel = buildInjectPanel();
        debugPanel = buildDebugPanel();
        restPanel = buildRestPanel();

        panelHost.addView(injectPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panelHost.addView(debugPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panelHost.addView(restPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        injectPanel.setVisibility(View.GONE);
        debugPanel.setVisibility(View.GONE);

        splash = new SplashView(this);
        root.addView(splash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    private void startSplash() {
        uiRoot.setAlpha(0f);
        uiRoot.setTranslationY(dp(10));
        splash.start(new Runnable() {
            @Override
            public void run() {
                if (splash == null) return;
                root.removeView(splash);
                splash = null;
                uiRoot.animate().alpha(1f).translationY(0f).setDuration(300).start();
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (islands != null && islands.activeIndex() == -1) islands.open(0);
                    }
                }, 220);
            }
        });
    }

    private View buildMasthead() {
        LinearLayout mast = row();
        mast.setPadding(dp(20), dp(14), dp(20), dp(2));

        BrandView brand = new BrandView(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(40), dp(40));
        blp.rightMargin = dp(10);
        mast.addView(brand, blp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("Rvset", 28f, LABEL, Typeface.BOLD);
        TextView sub = text("实时注入调试", 12.5f, SECONDARY, Typeface.NORMAL);
        titles.addView(title);
        titles.addView(sub);
        mast.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusCapsule = row();
        statusCapsule.setBackground(round(CARD, 999, 0, 0));
        statusCapsule.setElevation(dp(1));
        statusCapsule.setPadding(dp(10), dp(5), dp(10), dp(5));
        statusDot = dot(GREEN, 7);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        dlp.rightMargin = dp(6);
        statusCapsule.addView(statusDot, dlp);
        statusText = text("等待注入", 12f, LABEL2, Typeface.BOLD);
        statusCapsule.addView(statusText);
        mast.addView(statusCapsule);
        setStatus("等待注入", ORANGE);
        return mast;
    }

    // ------------------------------------------------------------------
    // Inject panel
    // ------------------------------------------------------------------

    private ScrollView buildInjectPanel() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, dp(28));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // SERVICE
        sectionHeader(content, "服务", null);
        LinearLayout serviceCard = addCard(content);
        LinearLayout srow = row();
        srow.setPadding(dp(14), dp(10), dp(14), dp(10));
        srow.addView(iconTile(Glyphs.Kind.POWER, BLUE, 30), tileLp(30, 10));
        LinearLayout sblock = new LinearLayout(this);
        sblock.setOrientation(LinearLayout.VERTICAL);
        sblock.addView(medium("注入服务", 15f, LABEL));
        sblock.addView(caption("关闭后停止记录事件与脚本，MCP 也发现不到", 12f, SECONDARY));
        srow.addView(sblock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        serviceSwitch = new InkSwitch(this);
        srow.addView(serviceSwitch);
        serviceCard.addView(srow);

        // CONNECTION
        sectionHeader(content, "连接", textButton("刷新", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                uiLog("手动刷新");
                refresh();
            }
        }));
        LinearLayout connCard = addCard(content);
        baseValue = connRow(connCard, "MCP 地址", "Streamable HTTP · 直接用 MCP 客户端连接",
                mcpUrl(prefs.getInt("port", 27042)), BLUE);
        addDivider(connCard, 16);
        unixValue = connRow(connCard, "Unix Socket", "无 INTERNET 权限时供 stdio 桥使用",
                unixDisplay(), LABEL2);
        addDivider(connCard, 16);
        connRow(connCard, "MCP stdio 桥", "仅支持 stdio 的客户端 · 在仓库目录运行",
                MCP_CMD, LABEL2);
        addDivider(connCard, 16);

        LinearLayout cfgRow = row();
        cfgRow.setPadding(dp(16), dp(11), dp(10), dp(11));
        LinearLayout cfgBlock = new LinearLayout(this);
        cfgBlock.setOrientation(LinearLayout.VERTICAL);
        cfgBlock.addView(medium("MCP 配置", 15f, LABEL));
        cfgBlock.addView(caption("mcpServers 示例 · HTTP 直连或 stdio 桥", 12f, SECONDARY));
        cfgRow.addView(cfgBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cfgRow.addView(textButton("HTTP", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy(mcpHttpConfig());
            }
        }));
        cfgRow.addView(textButton("stdio", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy(MCP_STDIO_CONFIG);
            }
        }));
        connCard.addView(cfgRow);

        // SCOPE TARGETS
        sectionHeader(content, "作用域进程", textButton("刷新", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                uiLog("手动扫描作用域进程");
                refresh();
            }
        }));
        captionBlock(content, "LSPosed 作用域内已被注入、正在运行的进程（实时更新）");
        targetCard = addCard(content);
        targetCard.addView(emptyTargets());

        // FEATURE SCRIPTS (built-in background + imported JS)
        sectionHeader(content, "功能脚本", null);
        LinearLayout pluginCard = addCard(content);
        LinearLayout plTop = row();
        plTop.setPadding(dp(14), dp(10), dp(14), dp(2));
        plTop.addView(iconTile(Glyphs.Kind.TERMINAL, PURPLE, 30), tileLp(30, 10));
        LinearLayout plBlock = new LinearLayout(this);
        plBlock.setOrientation(LinearLayout.VERTICAL);
        plBlock.addView(medium("JS 功能脚本", 15f, LABEL));
        pluginCaption = caption(pluginSummaryText(), 12f, SECONDARY);
        plBlock.addView(pluginCaption);
        plTop.addView(plBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pluginCard.addView(plTop);
        LinearLayout plActions = row();
        plActions.setGravity(Gravity.END);
        plActions.setPadding(dp(10), 0, dp(10), dp(2));
        plActions.addView(textButton("导入 JS", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickPlugin();
            }
        }));
        pluginCard.addView(plActions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        pluginListContainer = new LinearLayout(this);
        pluginListContainer.setOrientation(LinearLayout.VERTICAL);
        pluginCard.addView(pluginListContainer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView plNote = caption("脚本在目标进程运行（rvset API）；每个脚本单独选择要导入的进程。示例见仓库 recipes/。",
                11.5f, SECONDARY);
        plNote.setPadding(dp(14), dp(6), dp(14), dp(12));
        pluginCard.addView(plNote);
        updatePluginUi();

        // SETTINGS
        sectionHeader(content, "设置", null);
        LinearLayout setCard = addCard(content);

        LinearLayout portRow = row();
        portRow.setPadding(dp(14), dp(9), dp(12), dp(9));
        portRow.addView(iconTile(Glyphs.Kind.SLIDERS, BLUE, 30), tileLp(30, 10));
        LinearLayout portBlock = new LinearLayout(this);
        portBlock.setOrientation(LinearLayout.VERTICAL);
        portBlock.addView(medium("监听端口", 15f, LABEL));
        portBlock.addView(caption("新启动的进程生效", 12f, SECONDARY));
        portRow.addView(portBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        portEdit = field(String.valueOf(prefs.getInt("port", 27042)), "27042", InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams pelp = new LinearLayout.LayoutParams(dp(66),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        portRow.addView(portEdit, pelp);
        addGap(portRow, textButton("保存", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePort();
            }
        }), 0);
        setCard.addView(portRow);
        addDivider(setCard, 16);

        LinearLayout classRow = row();
        classRow.setPadding(dp(14), dp(9), dp(14), dp(9));
        classRow.addView(iconTile(Glyphs.Kind.CHIP, PURPLE, 30), tileLp(30, 10));
        LinearLayout classBlock = new LinearLayout(this);
        classBlock.setOrientation(LinearLayout.VERTICAL);
        classBlock.addView(medium("记录已加载类名", 15f, LABEL));
        classBlock.addView(caption("供 find_classes 使用", 12f, SECONDARY));
        classRow.addView(classBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        classSwitch = new InkSwitch(this);
        classRow.addView(classSwitch);
        setCard.addView(classRow);
        addDivider(setCard, 16);

        LinearLayout nativeRow = row();
        nativeRow.setPadding(dp(14), dp(9), dp(14), dp(9));
        nativeRow.addView(iconTile(Glyphs.Kind.STREAM, CYAN, 30), tileLp(30, 10));
        LinearLayout nativeBlock = new LinearLayout(this);
        nativeBlock.setOrientation(LinearLayout.VERTICAL);
        nativeBlock.addView(medium("原生 libc 追踪", 15f, LABEL));
        nativeBlock.addView(caption("Dobby · ARM64 · open/read/write/connect/dlopen…", 12f, SECONDARY));
        nativeRow.addView(nativeBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nativeSwitch = new InkSwitch(this);
        nativeRow.addView(nativeSwitch);
        setCard.addView(nativeRow);
        addDivider(setCard, 16);

        LinearLayout autoRow = row();
        autoRow.setPadding(dp(14), dp(9), dp(14), dp(9));
        autoRow.addView(iconTile(Glyphs.Kind.REFRESH, ORANGE, 30), tileLp(30, 10));
        LinearLayout autoBlock = new LinearLayout(this);
        autoBlock.setOrientation(LinearLayout.VERTICAL);
        autoBlock.addView(medium("自动刷新", 15f, LABEL));
        autoBlock.addView(caption("每 1.2 秒刷新进程、事件与日志", 12f, SECONDARY));
        autoRow.addView(autoBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autoSwitch = new InkSwitch(this);
        autoRow.addView(autoSwitch);
        setCard.addView(autoRow);
        addDivider(setCard, 16);

        LinearLayout tokenBox = new LinearLayout(this);
        tokenBox.setOrientation(LinearLayout.VERTICAL);
        tokenBox.setPadding(dp(14), dp(10), dp(14), dp(12));
        LinearLayout tokenTop = row();
        tokenTop.addView(iconTile(Glyphs.Kind.LOCK, ORANGE, 30), tileLp(30, 10));
        LinearLayout tokenBlock = new LinearLayout(this);
        tokenBlock.setOrientation(LinearLayout.VERTICAL);
        tokenBlock.addView(medium("RPC Token", 15f, LABEL));
        tokenBlock.addView(caption("MCP 侧设置 RVSET_TOKEN", 12f, SECONDARY));
        tokenTop.addView(tokenBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tokenBox.addView(tokenTop);
        LinearLayout tokenRow = row();
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        trlp.topMargin = dp(8);
        tokenRow.setLayoutParams(trlp);
        tokenEdit = field(prefs.getString("token", ""), "未设置",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        tokenRow.addView(tokenEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        addGap(tokenRow, textButton("保存", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveToken();
            }
        }), 4);
        tokenBox.addView(tokenRow);
        setCard.addView(tokenBox);

        return sv;
    }

    // ------------------------------------------------------------------
    // Debug panel (live feed)
    // ------------------------------------------------------------------

    private ScrollView buildDebugPanel() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, dp(28));
        sv.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout head = row();
        head.setPadding(dp(4), dp(14), dp(4), dp(8));
        head.addView(sectionTitle("实时调试"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        liveDot = dot(GREEN, 7);
        LinearLayout.LayoutParams ldlp = new LinearLayout.LayoutParams(dp(7), dp(7));
        ldlp.rightMargin = dp(5);
        head.addView(liveDot, ldlp);
        liveText = text("实时", 12f, GREEN, Typeface.BOLD);
        head.addView(liveText);
        addGap(head, textButton("清空", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearCurrent();
            }
        }), 10);
        content.addView(head);

        SegmentedControl segmented = new SegmentedControl(this, new String[]{"Hook", "Native", "日志"});
        segmented.setSelected(feedTab, false);
        segmented.setListener(new SegmentedControl.Listener() {
            @Override
            public void onChanged(int index) {
                feedTab = index;
                renderFeed();
            }
        });
        content.addView(segmented, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView note = caption("来自已注入进程的 Hook 事件 / 原生事件 / 模块日志", 12f, SECONDARY);
        note.setPadding(dp(4), dp(8), dp(4), dp(8));
        content.addView(note);

        LinearLayout feedCard = addCard(content);
        feedList = new LinearLayout(this);
        feedList.setOrientation(LinearLayout.VERTICAL);
        feedCard.addView(feedList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        renderFeed();
        return sv;
    }

    private LinearLayout buildRestPanel() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setGravity(Gravity.CENTER_HORIZONTAL);
        r.setPadding(dp(4), 0, dp(4), dp(50));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(round(CARD, 20, 0, 0));
        card.setElevation(dp(1));
        card.setPadding(dp(28), dp(28), dp(28), dp(28));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(34);
        card.setLayoutParams(clp);

        BrandView brand = new BrandView(this);
        card.addView(brand, new LinearLayout.LayoutParams(dp(64), dp(64)));

        TextView title = medium("实时注入调试", 20f, LABEL);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(16);
        card.addView(title, tlp);

        TextView hint = caption("点击上方「注入」或「调试」", 14f, SECONDARY);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(6);
        card.addView(hint, hlp);

        r.addView(card);
        return r;
    }

    // ------------------------------------------------------------------
    // Pref binding
    // ------------------------------------------------------------------

    private void bindPrefs() {
        serviceSwitch.setChecked(prefs.getBoolean("enabled", true));
        classSwitch.setChecked(prefs.getBoolean("record_classes", true));
        nativeSwitch.setChecked(prefs.getBoolean("native_trace", false));
        autoSwitch.setChecked(prefs.getBoolean("auto_refresh", true));

        serviceSwitch.setListener(new InkSwitch.Listener() {
            @Override
            public void onChanged(boolean v) {
                prefs.edit().putBoolean("enabled", v).commit();
                uiLog("注入服务 → " + (v ? "开" : "关") + "（约 1.5 秒跟随）");
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (foreground) refresh();
                    }
                }, 1600);
            }
        });
        classSwitch.setListener(new InkSwitch.Listener() {
            @Override
            public void onChanged(boolean v) {
                prefs.edit().putBoolean("record_classes", v).commit();
                uiLog("记录已加载类名 → " + (v ? "开" : "关"));
                refresh();
            }
        });
        nativeSwitch.setListener(new InkSwitch.Listener() {
            @Override
            public void onChanged(boolean v) {
                prefs.edit().putBoolean("native_trace", v).commit();
                uiLog("原生 libc 追踪 → " + (v ? "开" : "关") + "（Dobby，目标进程约 1.5 秒后生效）");
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (foreground) refresh();
                    }
                }, 1600);
            }
        });
        autoSwitch.setListener(new InkSwitch.Listener() {
            @Override
            public void onChanged(boolean v) {
                prefs.edit().putBoolean("auto_refresh", v).commit();
                uiLog("自动刷新 → " + (v ? "开" : "关"));
            }
        });
    }

    private void savePort() {
        int p = -1;
        try {
            p = Integer.parseInt(portEdit.getText().toString().trim());
        } catch (Throwable ignored) {
        }
        if (p < 1024 || p > 65000) {
            toast("端口需在 1024-65000");
            uiLog("端口无效");
            return;
        }
        prefs.edit().putInt("port", p).commit();
        portEdit.setText(String.valueOf(p));
        portEdit.clearFocus();
        baseValue.setText(mcpUrl(p));
        unixValue.setText(unixDisplay());
        logSince.clear();
        hookSince.clear();
        nativeSince.clear();
        uiLog("监听端口 → " + p + "（只对新启动的进程生效）");
        refresh();
    }

    private void saveToken() {
        String t = tokenEdit.getText().toString().trim();
        prefs.edit().putString("token", t).commit();
        tokenEdit.setText(t);
        tokenEdit.clearFocus();
        uiLog(t.isEmpty() ? "RPC Token 已清空" : "RPC Token 已更新（MCP 侧需 RVSET_TOKEN）");
        refresh();
    }

    private String unixDisplay() {
        int p = prefs.getInt("port", 27042);
        return "@rvset_" + p + " … +" + (PORT_TRIES - 1);
    }

    private void clearCurrent() {
        final String token = prefs.getString("token", "");
        final List<TargetInfo> targets = new ArrayList<>(lastTargets);
        final int tab = feedTab;
        if (tab == 0) hookFeed.clear();
        else if (tab == 1) nativeFeed.clear();
        else lines.clear();
        renderFeed();
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (TargetInfo t : targets) {
                    try {
                        if (tab == 0) {
                            JSONObject r = callTarget(t, "clear_events", new JSONObject(), token);
                            if (r != null) hookSince.put(t.key, r.optLong("lastEventId", 0L));
                            else hookSince.remove(t.key);
                        } else if (tab == 1) {
                            JSONObject r = callTarget(t, "native_clear_events", new JSONObject(), token);
                            if (r != null) nativeSince.put(t.key, r.optLong("lastEventId", 0L));
                            else nativeSince.remove(t.key);
                        } else {
                            JSONObject r = callTarget(t, "clear_logs", new JSONObject(), token);
                            if (r != null) logSince.put(t.key, r.optLong("lastLogId", 0L));
                            else logSince.remove(t.key);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "rvset-ui-clear").start();
    }

    // ------------------------------------------------------------------
    // Panel transitions
    // ------------------------------------------------------------------

    private View panelFor(int index) {
        if (index == 0) return injectPanel;
        if (index == 1) return debugPanel;
        return restPanel;
    }

    private void showPanel(final int index) {
        if (index == currentPanel) return;
        currentPanel = index;
        final View target = panelFor(index);
        View[] all = {injectPanel, debugPanel, restPanel};
        for (final View v : all) {
            v.animate().cancel();
            if (v == target) {
                v.setVisibility(View.VISIBLE);
                v.setAlpha(0f);
                v.setTranslationY(dp(12));
                v.animate().alpha(1f).translationY(0f).setDuration(260)
                        .setStartDelay(40).start();
            } else if (v.getVisibility() == View.VISIBLE) {
                v.animate().alpha(0f).translationY(dp(6)).setDuration(140)
                        .withEndAction(new Runnable() {
                            @Override
                            public void run() {
                                if (panelFor(currentPanel) != v) v.setVisibility(View.GONE);
                            }
                        }).start();
            }
        }
        if (index == 1) renderFeed();
    }

    // ------------------------------------------------------------------
    // Background refresh
    // ------------------------------------------------------------------

    private void refresh() {
        if (busy) return;
        busy = true;
        final int base = prefs.getInt("port", 27042);
        final String token = prefs.getString("token", "");
        final boolean localEnabled = prefs.getBoolean("enabled", true);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<TargetInfo> out = new ArrayList<>();
                final List<LogRec> logs = new ArrayList<>();
                final List<Ev> hooks = new ArrayList<>();
                final List<Ev> natives = new ArrayList<>();
                try {
                    LinkedHashMap<String, TargetInfo> found = new LinkedHashMap<>();
                    for (int i = 0; i < PORT_TRIES; i++) {
                        int p = base + i;
                        JSONObject hi = httpPing(p, token);
                        if (hi != null) {
                            TargetInfo t = fromInfo(hi);
                            t.hasTcp = true;
                            t.tcpPort = p;
                            t.transport = "http";
                            found.put(t.key, t);
                        }
                        String uname = "rvset_" + p;
                        JSONObject ui = unixCall(uname, "ping", null, token, 260);
                        if (ui != null) {
                            TargetInfo u = fromInfo(ui);
                            TargetInfo ex = found.get(u.key);
                            if (ex != null) {
                                ex.hasUnix = true;
                                ex.unixName = uname;
                            } else {
                                u.hasUnix = true;
                                u.unixName = uname;
                                u.hasTcp = false;
                                u.tcpPort = -1;
                                u.transport = "unix";
                                found.put(u.key, u);
                            }
                        }
                    }
                    out.addAll(found.values());
                    try {
                        JSONObject cfg = new JSONObject();
                        cfg.put("enabled", prefs.getBoolean("enabled", true));
                        cfg.put("record_classes", prefs.getBoolean("record_classes", true));
                        cfg.put("native_trace", prefs.getBoolean("native_trace", false));
                        cfg.put("token", prefs.getString("token", ""));
                        cfg.put("port", prefs.getInt("port", 27042));
                        cfg.put("apk_path", prefs.getString("apk_path", ""));
                        cfg.put("native_lib_dir", prefs.getString("native_lib_dir", ""));
                        for (TargetInfo t : out) {
                            try {
                                callTarget(t, "update_config", cfg, token);
                            } catch (Throwable ignored) {
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    for (TargetInfo t : out) {
                        Bitmap cached = iconCache.get(t.pkg);
                        if (cached != null) {
                            t.icon = cached;
                            continue;
                        }
                        if (!versionAtLeast(t.version, "0.4.4")) continue;
                        Long last = iconAttempts.get(t.pkg);
                        long now = System.currentTimeMillis();
                        if (last != null && now - last < 12000L) continue;
                        iconAttempts.put(t.pkg, now);
                        try {
                            JSONObject ai = callTarget(t, "app_info", new JSONObject(), token);
                            if (ai != null) {
                                t.appName = ai.optString("appName", t.appName);
                                String b64 = ai.optString("icon", "");
                                if (!b64.isEmpty()) {
                                    byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                                    if (bmp != null) {
                                        t.icon = bmp;
                                        iconCache.put(t.pkg, bmp);
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    for (TargetInfo t : out) {
                        if (!t.enabled) continue;
                        try {
                            // logs
                            JSONObject lp = new JSONObject();
                            long lsince = logSince.containsKey(t.key) ? logSince.get(t.key) : 0L;
                            lp.put("since", lsince);
                            lp.put("limit", 400);
                            JSONObject lr = callTarget(t, "logs", lp, token);
                            if (lr != null) {
                                JSONArray arr = lr.optJSONArray("logs");
                                if (arr != null) {
                                    for (int i = 0; i < arr.length(); i++) {
                                        JSONObject o = arr.getJSONObject(i);
                                        LogRec r = new LogRec();
                                        r.time = o.optLong("time", System.currentTimeMillis());
                                        r.level = o.optString("level", "I");
                                        r.tag = o.optString("tag", "");
                                        r.msg = o.optString("msg", "");
                                        r.src = shortPkg(t.pkg);
                                        logs.add(r);
                                    }
                                }
                                logSince.put(t.key, lr.optLong("last", lsince));
                            }
                        } catch (Throwable ignored) {
                        }
                        try {
                            // hook events
                            JSONObject hp = new JSONObject();
                            long hsince = hookSince.containsKey(t.key) ? hookSince.get(t.key) : 0L;
                            hp.put("since", hsince);
                            hp.put("limit", 200);
                            JSONObject hr = callTarget(t, "events", hp, token);
                            if (hr != null) {
                                JSONArray arr = hr.optJSONArray("events");
                                if (arr != null) {
                                    for (int i = 0; i < arr.length(); i++) {
                                        JSONObject o = arr.getJSONObject(i);
                                        Ev e = new Ev();
                                        e.src = shortPkg(t.pkg);
                                        e.json = o;
                                        e.time = o.optLong("time", System.currentTimeMillis());
                                        hooks.add(e);
                                    }
                                }
                                hookSince.put(t.key, hr.optLong("last", hsince));
                            }
                        } catch (Throwable ignored) {
                        }
                        try {
                            // native events
                            JSONObject np = new JSONObject();
                            long nsince = nativeSince.containsKey(t.key) ? nativeSince.get(t.key) : 0L;
                            np.put("since", nsince);
                            np.put("limit", 200);
                            JSONObject nr = callTarget(t, "native_events", np, token);
                            if (nr != null) {
                                JSONArray arr = nr.optJSONArray("events");
                                if (arr != null) {
                                    for (int i = 0; i < arr.length(); i++) {
                                        JSONObject o = arr.getJSONObject(i);
                                        Ev e = new Ev();
                                        e.src = shortPkg(t.pkg);
                                        e.json = o;
                                        e.time = o.optLong("time", System.currentTimeMillis());
                                        natives.add(e);
                                    }
                                }
                                nativeSince.put(t.key, nr.optLong("last", nsince));
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        if (!foreground) return;
                        applyRefresh(localEnabled, out, logs, hooks, natives);
                    }
                });
            }
        }, "rvset-ui-scan").start();
    }

    private void applyRefresh(boolean localEnabled, List<TargetInfo> targets, List<LogRec> logs,
                              List<Ev> hooks, List<Ev> natives) {
        lastTargets.clear();
        lastTargets.addAll(targets);
        rebuildTargets(targets);

        int active = 0;
        for (TargetInfo t : targets) if (t.enabled) active++;

        if (!localEnabled) {
            setStatus("已关闭", RED);
            setLive("已关闭", RED);
        } else if (targets.isEmpty()) {
            setStatus("等待注入", ORANGE);
            setLive("待机", SECONDARY);
        } else if (active > 0) {
            setStatus("运行中 · " + active, GREEN);
            setLive("实时", GREEN);
        } else {
            setStatus("同步中", ORANGE);
            setLive("同步", ORANGE);
        }

        if (!logs.isEmpty()) {
            for (LogRec r : logs) {
                Line l = new Line();
                l.time = r.time;
                l.level = r.level;
                l.tag = r.tag;
                l.msg = r.msg;
                l.src = r.src;
                l.ui = false;
                lines.add(l);
            }
            while (lines.size() > 400) lines.removeFirst();
        }
        if (!hooks.isEmpty()) {
            hookFeed.addAll(hooks);
            while (hookFeed.size() > 80) hookFeed.remove(0);
        }
        if (!natives.isEmpty()) {
            nativeFeed.addAll(natives);
            while (nativeFeed.size() > 80) nativeFeed.remove(0);
        }
        boolean changed = (!logs.isEmpty() && feedTab == 2)
                || (!hooks.isEmpty() && feedTab == 0)
                || (!natives.isEmpty() && feedTab == 1);
        if (currentPanel == 1 && changed) renderFeed();
        maybeSendPlugins(targets);
    }

    // ------------------------------------------------------------------
    // Process rows
    // ------------------------------------------------------------------

    private void rebuildTargets(List<TargetInfo> targets) {
        targetCard.removeAllViews();
        if (targets.isEmpty()) {
            targetCard.addView(emptyTargets());
            return;
        }
        for (int i = 0; i < targets.size(); i++) {
            targetCard.addView(processRow(targets.get(i)));
            if (i < targets.size() - 1) addDivider(targetCard, 16);
        }
    }

    private View appIconView(Bitmap bmp) {
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(round(FILL, 9, 0, 0));
        tile.setClipToOutline(true);
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bmp);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            GlyphView g = new GlyphView(this, Glyphs.Kind.TARGET, BLUE);
            FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(dp(18), dp(18));
            glp.gravity = Gravity.CENTER;
            tile.addView(g, glp);
        }
        return tile;
    }

    private View emptyTargets() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(22), dp(20), dp(22));
        GlyphView g = new GlyphView(this, Glyphs.Kind.TARGET, TERTIARY);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(32), dp(32));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(g, glp);
        TextView t = medium("未发现已注入进程", 15f, LABEL2);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        box.addView(t, tlp);
        TextView b = caption("在 LSPosed 中启用 Rvset 并勾选目标 App，然后重新启动目标 App。", 12.5f, SECONDARY);
        b.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(4);
        box.addView(b, blp);
        return box;
    }

    private View processRow(final TargetInfo t) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(11), dp(10), dp(11));

        LinearLayout top = row();
        top.addView(appIconView(t.icon), tileLp(34, 10));
        LinearLayout nameBlock = new LinearLayout(this);
        nameBlock.setOrientation(LinearLayout.VERTICAL);
        nameBlock.addView(medium(t.appName != null && !t.appName.isEmpty() ? t.appName : t.pkg,
                15f, LABEL));
        nameBlock.addView(caption(t.pkg, 12f, SECONDARY));
        top.addView(nameBlock, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(chip(t.enabled ? "已注入" : "已暂停", t.enabled ? GREEN : ORANGE));
        addGap(top, circleButton(Glyphs.Kind.COPY, BLUE, FILL, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (t.hasTcp) copy(mcpUrl(t.tcpPort));
                else if (t.unixName != null) copy(t.unixName);
            }
        }), 6);
        row.addView(top);

        TextView meta = caption("pid " + t.pid + " · " + t.proc, 12.5f, SECONDARY);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(4);
        mlp.leftMargin = dp(0);
        row.addView(meta, mlp);

        if (t.hasTcp) {
            TextView ep = mono("MCP " + mcpUrl(t.tcpPort), 12.5f, LABEL2);
            ep.setTextIsSelectable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(3);
            row.addView(ep, lp);
        }
        if (t.hasUnix && t.unixName != null) {
            TextView ep = mono("unix @" + t.unixName, 12.5f, LABEL2);
            ep.setTextIsSelectable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            row.addView(ep, lp);
        }

        TextView counters = caption("Hook " + t.hooks + " · 事件 " + t.events + " · 类 " + t.classes
                + (t.nativeLoaded ? " · 原生已加载" : " · 原生未加载")
                + (t.hasTcp ? "" : " · 需 stdio 桥"), 11.5f, SECONDARY);
        LinearLayout.LayoutParams cplp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cplp.topMargin = dp(4);
        row.addView(counters, cplp);
        return row;
    }

    private void setStatus(String value, int color) {
        if (statusText == null) return;
        statusText.setText(value);
        statusDot.setBackground(oval(color));
    }

    private void setLive(String value, int color) {
        if (liveText == null) return;
        liveText.setText(value);
        liveText.setTextColor(color);
        liveDot.setBackground(oval(color));
        if ("实时".equals(value)) startPulse();
        else stopPulse();
    }

    private void startPulse() {
        if (livePulse == null) {
            livePulse = ObjectAnimator.ofFloat(liveDot, "alpha", 1f, 0.3f);
            livePulse.setDuration(750);
            livePulse.setRepeatMode(ValueAnimator.REVERSE);
            livePulse.setRepeatCount(ValueAnimator.INFINITE);
        }
        if (!livePulse.isStarted()) livePulse.start();
    }

    private void stopPulse() {
        if (livePulse != null) {
            livePulse.cancel();
            livePulse.end();
        }
        if (liveDot != null) liveDot.setAlpha(1f);
    }

    // ------------------------------------------------------------------
    // Feed rendering
    // ------------------------------------------------------------------

    private void uiLog(String msg) {
        Line l = new Line();
        l.time = System.currentTimeMillis();
        l.level = "I";
        l.tag = "UI";
        l.msg = msg;
        l.src = "Rvset";
        l.ui = true;
        lines.add(l);
        while (lines.size() > 400) lines.removeFirst();
        if (feedTab == 2 && currentPanel == 1) renderFeed();
    }

    private void renderFeed() {
        if (feedList == null) return;
        feedList.removeAllViews();
        List<View> rows = new ArrayList<>();
        if (feedTab == 0) {
            List<Ev> copy = new ArrayList<>(hookFeed);
            Collections.sort(copy, new Comparator<Ev>() {
                @Override
                public int compare(Ev a, Ev b) {
                    return Long.compare(b.time, a.time);
                }
            });
            for (int i = 0; i < copy.size() && rows.size() < 80; i++) rows.add(hookRow(copy.get(i)));
        } else if (feedTab == 1) {
            List<Ev> copy = new ArrayList<>(nativeFeed);
            Collections.sort(copy, new Comparator<Ev>() {
                @Override
                public int compare(Ev a, Ev b) {
                    return Long.compare(b.time, a.time);
                }
            });
            for (int i = 0; i < copy.size() && rows.size() < 80; i++) rows.add(nativeRow(copy.get(i)));
        } else {
            for (int i = lines.size() - 1; i >= 0 && rows.size() < 140; i--) {
                rows.add(logRow(lines.get(i)));
            }
        }
        if (rows.isEmpty()) {
            feedList.addView(feedEmpty());
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            feedList.addView(rows.get(i));
            if (i < rows.size() - 1) addDivider(feedList, 16);
        }
    }

    private View feedEmpty() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(22), dp(26), dp(22), dp(26));
        GlyphView g = new GlyphView(this, Glyphs.Kind.STREAM, TERTIARY);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(34), dp(34));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(g, glp);
        TextView t = medium("还没有调试事件", 15f, LABEL2);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        box.addView(t, tlp);
        TextView b = caption("先在 MCP 挂 Hook 或开启 libc 追踪，再操作目标 App。", 12.5f, SECONDARY);
        b.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(4);
        box.addView(b, blp);
        return box;
    }

    private View hookRow(Ev e) {
        JSONObject o = e.json;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));

        LinearLayout top = row();
        top.addView(medium(shortName(o.optString("class", "?")) + "." + o.optString("method", "?"),
                        14f, LABEL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(caption(timeFmt.format(new Date(o.optLong("time", e.time))), 11f, SECONDARY));
        row.addView(top);

        String args = formatArgs(o.optJSONArray("args"));
        TextView argLine = mono("(" + args + ")", 12f, LABEL2);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(3);
        row.addView(argLine, alp);

        if (o.has("throw")) {
            TextView th = mono("抛出 " + firstLine(o.optString("throw")), 12f, RED);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            row.addView(th, lp);
        } else {
            JSONObject r = o.optJSONObject("result");
            String rv = r == null ? "null" : r.optString("value", "null");
            TextView rl = mono("→ " + cap(rv, 130), 12f, LABEL2);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            row.addView(rl, lp);
        }

        StringBuilder meta = new StringBuilder();
        meta.append(e.src).append(" · #").append(o.optLong("hook", 0));
        if (o.has("plugin")) meta.append(" · ").append(o.optString("plugin"));
        meta.append(" · ").append(o.optString("thread", "?"));
        long dur = o.optLong("durationNs", 0L);
        if (dur > 0) meta.append(" · ").append(dur / 1000L).append("µs");
        if (o.has("scriptError")) meta.append(" · 脚本: ").append(firstLine(o.optString("scriptError")));
        TextView metaView = caption(meta.toString(), 11f, o.has("scriptError") ? RED : SECONDARY);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(2);
        row.addView(metaView, mlp);
        return row;
    }

    private View nativeRow(Ev e) {
        JSONObject o = e.json;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));

        LinearLayout top = row();
        top.addView(medium(o.optString("symbol", "?"), 14f, LABEL),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(caption(timeFmt.format(new Date(o.optLong("time", e.time))), 11f, SECONDARY));
        row.addView(top);

        String detail = o.optString("call", "");
        if (detail.isEmpty()) {
            JSONArray xs = o.optJSONArray("x");
            StringBuilder sb = new StringBuilder();
            if (xs != null) {
                for (int i = 0; i < xs.length() && i < 4; i++) {
                    if (i > 0) sb.append("  ");
                    sb.append("x").append(i).append("=").append(xs.optString(i));
                }
            }
            detail = sb.toString();
        }
        TextView line = mono(detail, 12f, LABEL2);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(3);
        row.addView(line, lp);

        StringBuilder meta = new StringBuilder();
        meta.append(e.src).append(" · 入口");
        if (o.optBoolean("trace", false)) meta.append(" · libc");
        if (o.has("scriptError")) meta.append(" · 脚本: ").append(firstLine(o.optString("scriptError")));
        TextView mv = caption(meta.toString(), 11f, o.has("scriptError") ? RED : SECONDARY);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(2);
        row.addView(mv, mlp);
        return row;
    }

    private View logRow(Line l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(8), dp(14), dp(9));

        LinearLayout top = row();
        top.addView(caption(timeFmt.format(new Date(l.time)), 11f, SECONDARY));
        if (l.src != null && !l.src.isEmpty()) {
            TextView s = caption("  " + l.src, 11f, SECONDARY);
            top.addView(s);
        }
        top.addView(new View(this),
                new LinearLayout.LayoutParams(0, dp(1), 1f));
        String tag = l.ui ? "界面" : l.tag;
        int tc = tagColor(l.ui ? "UI" : l.tag);
        TextView chip = text(tag, 11f, tc, Typeface.BOLD);
        chip.setBackground(round((tc & 0x00FFFFFF) | 0x1F000000, 6, 0, 0));
        chip.setPadding(dp(6), dp(2), dp(6), dp(2));
        top.addView(chip);
        row.addView(top);

        int color = "E".equals(l.level) ? RED : "W".equals(l.level) ? ORANGE : LABEL2;
        TextView msg = text(l.msg, 13f, color, Typeface.NORMAL);
        msg.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(3);
        row.addView(msg, mlp);
        return row;
    }

    private static int tagColor(String tag) {
        if (tag == null) return SECONDARY;
        if ("Script".equals(tag) || "NativeScript".equals(tag)) return PURPLE;
        if ("Hook".equals(tag)) return BLUE;
        if ("Native".equals(tag)) return CYAN;
        if ("RPC".equals(tag)) return ORANGE;
        if ("Config".equals(tag)) return GREEN;
        if ("Entry".equals(tag)) return CYAN;
        if ("UI".equals(tag)) return GREEN;
        return SECONDARY;
    }

    private static String formatArgs(JSONArray args) {
        if (args == null || args.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.length(); i++) {
            JSONObject a = args.optJSONObject(i);
            if (a == null) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(a.optString("value", "?"));
            if (sb.length() > 140) break;
        }
        return cap(sb.toString(), 150);
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        int i = s.indexOf('\n');
        return cap(i >= 0 ? s.substring(0, i) : s, 120);
    }

    private static String cap(String s, int max) {
        if (s == null) return "null";
        s = s.replace('\n', ' ');
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String shortName(String cn) {
        if (cn == null) return "?";
        int i = cn.lastIndexOf('.');
        String s = i >= 0 ? cn.substring(i + 1) : cn;
        return s.length() > 28 ? s.substring(0, 28) : s;
    }

    private static String shortPkg(String pkg) {
        if (pkg == null) return "?";
        int i = pkg.lastIndexOf('.');
        String s = i >= 0 ? pkg.substring(i + 1) : pkg;
        return s.length() > 10 ? s.substring(0, 10) : s;
    }

    // ------------------------------------------------------------------
    // HTTP / Unix transport
    // ------------------------------------------------------------------

    private JSONObject httpPing(int port, String token) {
        JSONObject resp = httpJson("GET", "http://127.0.0.1:" + port + "/ping", null, token, 250, 700);
        if (resp != null && resp.optBoolean("ok", false)) return resp.optJSONObject("result");
        return null;
    }

    private JSONObject httpRpc(int port, String token, String method, JSONObject params) {
        try {
            JSONObject req = new JSONObject();
            req.put("method", method);
            req.put("params", params == null ? new JSONObject() : params);
            JSONObject resp = httpJson("POST", "http://127.0.0.1:" + port + "/rpc",
                    req.toString(), token, 300, 1500);
            if (resp != null && resp.optBoolean("ok", false)) return resp.optJSONObject("result");
        } catch (Throwable ignored) {
        }
        return null;
    }

    private JSONObject unixCall(String name, String method, JSONObject params, String token,
                                int timeoutMs) {
        LocalSocket s = new LocalSocket();
        try {
            s.setSoTimeout(timeoutMs);
            s.connect(new LocalSocketAddress(name, LocalSocketAddress.Namespace.ABSTRACT));
            JSONObject req = new JSONObject();
            req.put("method", method);
            req.put("params", params == null ? new JSONObject() : params);
            if (token != null && !token.isEmpty()) req.put("token", token);
            OutputStream out = s.getOutputStream();
            out.write((req.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\n') break;
                bos.write(c);
                if (bos.size() > 2 * 1024 * 1024) break;
            }
            if (bos.size() == 0) return null;
            JSONObject resp = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            if (resp.optBoolean("ok", false)) return resp.optJSONObject("result");
        } catch (Throwable ignored) {
        } finally {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private JSONObject callTarget(TargetInfo t, String method, JSONObject params, String token) {
        if ("http".equals(t.transport) && t.tcpPort > 0) {
            return httpRpc(t.tcpPort, token, method, params);
        }
        if (t.unixName != null && !t.unixName.isEmpty()) {
            return unixCall(t.unixName, method, params, token, 1500);
        }
        return null;
    }

    private static JSONObject httpJson(String method, String urlStr, String body, String token,
                                       int connectMs, int readMs) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestMethod(method);
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("X-Rvset-Token", token);
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                conn.getOutputStream().write(bytes);
                conn.getOutputStream().flush();
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            if (in == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean versionAtLeast(String v, String min) {
        if (v == null || v.isEmpty()) return false;
        String[] a = v.split("\\.");
        String[] b = min.split("\\.");
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = 0;
            int y = 0;
            try {
                if (i < a.length) x = Integer.parseInt(a[i].replaceAll("[^0-9].*$", ""));
            } catch (Throwable ignored) {
            }
            try {
                if (i < b.length) y = Integer.parseInt(b[i]);
            } catch (Throwable ignored) {
            }
            if (x != y) return x > y;
        }
        return true;
    }

    private TargetInfo fromInfo(JSONObject info) {
        TargetInfo t = new TargetInfo();
        t.pkg = info.optString("package", "?");
        t.appName = info.optString("appName", t.pkg);
        t.proc = info.optString("process", t.pkg);
        t.pid = info.optInt("pid", 0);
        t.version = info.optString("version", "");
        t.enabled = info.optBoolean("enabled", true);
        t.hooks = info.optInt("hooks", 0);
        t.events = info.optInt("events", 0);
        t.classes = info.optInt("classCount", 0);
        t.nativeLoaded = info.optBoolean("nativeLoaded", false);
        t.tcpPort = -1;
        t.hasTcp = false;
        Object u = info.opt("unix");
        if (u instanceof String && !((String) u).isEmpty() && !"null".equals(u)) {
            t.unixName = (String) u;
            t.hasUnix = true;
        } else {
            t.hasUnix = false;
        }
        t.transport = "http";
        t.key = t.pid + "|" + t.proc + "|" + t.pkg;
        return t;
    }

    // ------------------------------------------------------------------
    // iOS-style building blocks
    // ------------------------------------------------------------------

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(CharSequence s, float sp, int color, int style) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", style));
        t.setLineSpacing(0, 1.16f);
        return t;
    }

    private TextView medium(CharSequence s, float sp, int color) {
        TextView t = text(s, sp, color, Typeface.NORMAL);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private TextView mono(CharSequence s, float sp, int color) {
        TextView t = text(s, sp, color, Typeface.NORMAL);
        t.setTypeface(Typeface.create("monospace", Typeface.NORMAL));
        return t;
    }

    private TextView caption(String s, float sp, int color) {
        return text(s, sp, color, Typeface.NORMAL);
    }

    private TextView sectionTitle(String s) {
        TextView t = text(s, 13f, LABEL2, Typeface.BOLD);
        return t;
    }

    private View sectionHeader(LinearLayout parent, String title, View trailing) {
        LinearLayout r = row();
        r.setPadding(dp(4), dp(14), dp(4), dp(7));
        r.addView(sectionTitle(title),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (trailing != null) r.addView(trailing);
        parent.addView(r);
        return r;
    }

    private void captionBlock(LinearLayout parent, String s) {
        TextView t = caption(s, 12f, SECONDARY);
        t.setPadding(dp(4), 0, dp(4), dp(7));
        parent.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout addCard(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD, 16, 0, 0));
        card.setElevation(dp(1.2f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        card.setLayoutParams(lp);
        parent.addView(card);
        return card;
    }

    private void addDivider(LinearLayout parent, int insetLeftDp) {
        View v = new View(this);
        v.setBackgroundColor(SEP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(0.5f)));
        lp.leftMargin = dp(insetLeftDp);
        parent.addView(v, lp);
    }

    private LinearLayout.LayoutParams tileLp(int sizeDp, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(rightMarginDp);
        return lp;
    }

    private FrameLayout iconTile(Glyphs.Kind kind, int color, int sizeDp) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(round(color, 8, 0, 0));
        GlyphView g = new GlyphView(this, kind, WHITE);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(dp(17), dp(17));
        glp.gravity = Gravity.CENTER;
        f.addView(g, glp);
        return f;
    }

    private FrameLayout circleButton(Glyphs.Kind kind, int iconColor, int bgColor,
                                     View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(round(bgColor, 999, 0, 0));
        f.setClickable(true);
        f.setFocusable(true);
        press(f);
        f.setOnClickListener(l);
        GlyphView g = new GlyphView(this, kind, iconColor);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(dp(16), dp(16));
        glp.gravity = Gravity.CENTER;
        f.addView(g, glp);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(32), dp(32)));
        return f;
    }

    private TextView textButton(String label, int color, View.OnClickListener l) {
        TextView t = text(label, 15f, color, Typeface.NORMAL);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(dp(8), dp(6), dp(8), dp(6));
        t.setClickable(true);
        t.setFocusable(true);
        press(t);
        t.setOnClickListener(l);
        return t;
    }

    private TextView chip(String label, int color) {
        TextView t = text(label, 11f, color, Typeface.BOLD);
        t.setBackground(round((color & 0x00FFFFFF) | 0x1F000000, 999, 0, 0));
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        return t;
    }

    private View dot(int color, int sizeDp) {
        View v = new View(this);
        v.setBackground(oval(color));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        v.setLayoutParams(lp);
        return v;
    }

    private GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private GradientDrawable round(int fill, float radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }

    private void addGap(LinearLayout parent, View v, int gapDp) {
        ViewGroup.LayoutParams existing = v.getLayoutParams();
        LinearLayout.LayoutParams lp;
        if (existing instanceof LinearLayout.LayoutParams) {
            lp = new LinearLayout.LayoutParams((LinearLayout.LayoutParams) existing);
        } else {
            lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        lp.leftMargin = lp.leftMargin + dp(gapDp);
        parent.addView(v, lp);
    }

    private void press(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) view.setAlpha(0.55f);
                else if (e.getAction() == MotionEvent.ACTION_UP
                        || e.getAction() == MotionEvent.ACTION_CANCEL) view.setAlpha(1f);
                return false;
            }
        });
    }

    private EditText field(String value, String hint, int inputType) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hint);
        e.setTextSize(14);
        e.setTextColor(LABEL);
        e.setHintTextColor(TERTIARY);
        e.setTypeface(Typeface.create("monospace", Typeface.NORMAL));
        e.setBackground(round(FILL, 10, 0, 0));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        return e;
    }

    private String mcpUrl(int port) {
        return "http://127.0.0.1:" + port + "/mcp";
    }

    private String mcpHttpConfig() {
        int p = prefs.getInt("port", 27042);
        return "{\n"
                + "  \"mcpServers\": {\n"
                + "    \"rvset\": {\n"
                + "      \"type\": \"http\",\n"
                + "      \"url\": \"" + mcpUrl(p) + "\"\n"
                + "    }\n"
                + "  }\n"
                + "}";
    }

    private TextView connRow(LinearLayout card, String title, String subtitle,
                             final String value, int valueColor) {
        LinearLayout r = row();
        r.setPadding(dp(16), dp(11), dp(10), dp(11));
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(medium(title, 15f, LABEL));
        block.addView(caption(subtitle, 12f, SECONDARY));
        TextView tv = mono(value, 12.5f, valueColor);
        tv.setSingleLine(true);
        tv.setTextIsSelectable(true);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = dp(3);
        block.addView(tv, vlp);
        r.addView(block, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        addGap(r, circleButton(Glyphs.Kind.COPY, BLUE, FILL, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy(value);
            }
        }), 8);
        card.addView(r);
        return tv;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_PLUGIN && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    importPluginFile(uri);
                }
            }, "rvset-plugin-read").start();
        }
    }

    // ------------------------------------------------------------------
    // Feature scripts (per-target selection)
    // ------------------------------------------------------------------

    private void initPluginDir() {
        pluginDir = new File(getFilesDir(), "plugins");
        if (!pluginDir.exists()) pluginDir.mkdirs();
    }

    private File[] pluginFiles() {
        if (pluginDir == null) return new File[0];
        File[] fs = pluginDir.listFiles(new FileFilter() {
            @Override
            public boolean accept(File f) {
                return f.isFile() && f.getName().endsWith(".js") && f.length() <= 512 * 1024;
            }
        });
        if (fs == null) return new File[0];
        Arrays.sort(fs, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return fs;
    }

    private String targetIdentity(TargetInfo t) {
        if (t.proc == null || t.proc.isEmpty() || t.proc.equals(t.pkg)) return t.pkg;
        return t.pkg + "/" + t.proc;
    }

    private String pluginNameFor(String scriptId) {
        if (scriptId != null && scriptId.startsWith("file:")) return scriptId.substring(5);
        return scriptId;
    }

    private Set<String> selectedTargets(String scriptId) {
        Set<String> set = new LinkedHashSet<>();
        String raw = prefs.getString("targets:" + scriptId, "");
        if (raw != null && !raw.isEmpty()) {
            for (String p : raw.split(",")) {
                if (!p.isEmpty()) set.add(p);
            }
        }
        return set;
    }

    private void saveTargets(String scriptId, Set<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        prefs.edit().putString("targets:" + scriptId, sb.toString()).apply();
    }

    private String scriptSelectionSummary(String scriptId) {
        int selected = selectedTargets(scriptId).size();
        if (selected == 0) return "未选择进程";
        int loaded = 0;
        String suffix = ":" + scriptId;
        for (String k : pluginLoaded) {
            if (k.endsWith(suffix)) loaded++;
        }
        return "已选 " + selected + " 个进程" + (loaded > 0 ? " · 已加载 " + loaded + " 处" : "");
    }

    private String pluginSummaryText() {
        int n = pluginFiles().length;
        return (n == 0 ? "未导入脚本" : "共 " + n + " 个脚本") + " · 已加载 " + pluginLoaded.size() + " 处";
    }

    private void writePluginBundle() {
        try {
            JSONArray arr = new JSONArray();
            for (File f : pluginFiles()) {
                String id = "file:" + f.getName();
                JSONObject o = new JSONObject();
                o.put("id", id);
                o.put("name", f.getName());
                try {
                    o.put("source", readScriptText(f));
                } catch (Throwable ignored) {
                    continue;
                }
                JSONArray targets = new JSONArray();
                for (String s : selectedTargets(id)) targets.put(s);
                o.put("targets", targets);
                arr.put(o);
            }
            JSONObject bundle = new JSONObject();
            bundle.put("plugins", arr);
            String json = bundle.toString();
            if (!json.equals(prefs.getString("plugin_bundle", ""))) {
                prefs.edit().putString("plugin_bundle", json).commit();
            }
        } catch (Throwable ignored) {
        }
    }

    private void updatePluginUi() {
        writePluginBundle();
        if (pluginCaption != null) pluginCaption.setText(pluginSummaryText());
        rebuildPluginRows();
    }

    private void rebuildPluginRows() {
        if (pluginListContainer == null) return;
        pluginListContainer.removeAllViews();
        File[] fs = pluginFiles();
        if (fs.length == 0) {
            TextView empty = caption("还没有脚本。导入 .js 文件后，再为它选择要加载的进程；背景图等功能也由 JS 脚本提供。",
                    11.5f, SECONDARY);
            empty.setPadding(dp(14), dp(4), dp(14), dp(4));
            pluginListContainer.addView(empty);
            return;
        }
        for (File f : fs) {
            String id = "file:" + f.getName();
            String summary = "JS · " + Math.max(1, f.length() / 1024) + " KB · " + scriptSelectionSummary(id);
            addScriptRow(id, f.getName(), summary);
        }
    }

    private void addScriptRow(final String scriptId, String displayName, String summary) {
        LinearLayout r = row();
        r.setPadding(dp(14), dp(7), dp(8), dp(7));
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(medium(displayName, 14.5f, LABEL));
        block.addView(caption(summary, 11.5f, SECONDARY));
        Set<String> sel = selectedTargets(scriptId);
        if (!sel.isEmpty()) {
            LinearLayout iconRow = row();
            iconRow.setPadding(0, dp(3), 0, 0);
            int shown = 0;
            for (TargetInfo t : lastTargets) {
                if (!sel.contains(targetIdentity(t))) continue;
                iconRow.addView(appIconView(t.icon), tileLp(20, 4));
                if (++shown >= 4) break;
            }
            if (shown > 0) block.addView(iconRow);
        }
        r.addView(block, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(textButton("进程", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseTargets(scriptId, displayName, true);
            }
        }));
        r.addView(textButton("移除", RED, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                removeScript(scriptId);
            }
        }));
        pluginListContainer.addView(r);
    }

    private void chooseTargets(final String scriptId, final String scriptName, final boolean defaultAllIfUnset) {
        final LinkedHashMap<String, TargetInfo> map = new LinkedHashMap<>();
        for (TargetInfo t : lastTargets) {
            if (!t.enabled) continue;
            String id = targetIdentity(t);
            if (!map.containsKey(id)) map.put(id, t);
        }
        if (map.isEmpty()) {
            toast("没有可用的已注入进程");
            return;
        }
        final List<String> ids = new ArrayList<>(map.keySet());
        boolean hasSaved = prefs.contains("targets:" + scriptId);
        Set<String> saved = selectedTargets(scriptId);
        final boolean[] checked = new boolean[ids.size()];
        for (int i = 0; i < ids.size(); i++) {
            checked[i] = hasSaved ? saved.contains(ids.get(i)) : defaultAllIfUnset;
        }

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(round(WHITE, 22, 0, 0));
        root.setPadding(dp(18), dp(18), dp(18), dp(12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(4), 0, dp(4), dp(8));
        TextView title = medium(scriptName, 16.5f, LABEL);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        header.addView(title);
        header.addView(caption("选择要加载的进程", 12f, SECONDARY));
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        int listH = Math.min(dp(360), Math.max(dp(64), ids.size() * dp(60) + dp(2)));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listH));

        for (int i = 0; i < ids.size(); i++) {
            final int idx = i;
            TargetInfo t = map.get(ids.get(i));
            final LinearLayout row = row();
            row.setPadding(dp(6), dp(8), dp(2), dp(8));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(appIconView(t.icon), tileLp(38, 12));
            LinearLayout block = new LinearLayout(this);
            block.setOrientation(LinearLayout.VERTICAL);
            String nm = t.appName != null && !t.appName.isEmpty() ? t.appName : shortPkg(t.pkg);
            TextView name = medium(nm, 15f, LABEL);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            block.addView(name);
            String sub = t.pkg;
            if (t.proc != null && !t.proc.equals(t.pkg)) sub += " / " + t.proc;
            sub += " · pid " + t.pid;
            TextView subView = caption(sub, 11.5f, SECONDARY);
            subView.setSingleLine(true);
            subView.setEllipsize(TextUtils.TruncateAt.END);
            block.addView(subView);
            row.addView(block, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final InkSwitch sw = new InkSwitch(this);
            sw.setChecked(checked[i]);
            sw.setListener(new InkSwitch.Listener() {
                @Override
                public void onChanged(boolean v) {
                    checked[idx] = v;
                }
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(51), dp(31));
            slp.leftMargin = dp(8);
            row.addView(sw, slp);
            row.setClickable(true);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    checked[idx] = !checked[idx];
                    sw.setChecked(checked[idx], true);
                }
            });
            list.addView(row);
            if (i < ids.size() - 1) {
                View sep = new View(this);
                sep.setBackgroundColor(0xFFE5E5EA);
                LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                sepLp.leftMargin = dp(56);
                list.addView(sep, sepLp);
            }
        }

        LinearLayout footer = row();
        footer.setGravity(Gravity.END);
        footer.setPadding(0, dp(8), dp(2), 0);
        TextView cancel = textButton("取消", BLUE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        cancel.setPadding(dp(16), dp(8), dp(16), dp(8));
        footer.addView(cancel);
        TextView ok = new TextView(this);
        ok.setText("确定");
        ok.setTextSize(14f);
        ok.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ok.setTextColor(WHITE);
        ok.setGravity(Gravity.CENTER);
        ok.setPadding(dp(20), dp(8), dp(20), dp(8));
        ok.setBackground(round(BLUE, 999, 0, 0));
        ok.setClickable(true);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Set<String> oldSel = selectedTargets(scriptId);
                Set<String> newSel = new LinkedHashSet<>();
                for (int i = 0; i < ids.size(); i++) {
                    if (checked[i]) newSel.add(ids.get(i));
                }
                saveTargets(scriptId, newSel);
                for (TargetInfo t : new ArrayList<>(lastTargets)) {
                    String id = targetIdentity(t);
                    if (oldSel.contains(id) && !newSel.contains(id)) {
                        unloadScriptFromTarget(t, scriptId);
                    }
                }
                updatePluginUi();
                uiLog(scriptName + " 目标进程: " + (newSel.isEmpty() ? "未选择" : newSel.size() + " 个"));
                dialog.dismiss();
                refresh();
            }
        });
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        okLp.leftMargin = dp(8);
        footer.addView(ok, okLp);
        root.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(root);
        Window dw = dialog.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawable(new ColorDrawable(0x00000000));
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.9f);
            dw.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
            dw.setGravity(Gravity.CENTER);
            WindowManager.LayoutParams lp = dw.getAttributes();
            lp.dimAmount = 0.45f;
            dw.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dw.setAttributes(lp);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
    }

    private void clearScriptRuntimeKeys(String scriptId) {
        String suffix = ":" + scriptId;
        for (String k : new ArrayList<>(pluginLoaded)) {
            if (k.endsWith(suffix)) pluginLoaded.remove(k);
        }
        for (String k : new ArrayList<>(pluginSending)) {
            if (k.endsWith(suffix)) pluginSending.remove(k);
        }
        for (String k : new ArrayList<>(pluginAttempts.keySet())) {
            if (k.endsWith(suffix)) pluginAttempts.remove(k);
        }
    }

    private void clearTargetLoaded(TargetInfo t, String scriptId) {
        String key = t.key + ":" + scriptId;
        pluginLoaded.remove(key);
        pluginSending.remove(key);
        pluginAttempts.remove(key);
    }

    private void unloadScriptFromTarget(final TargetInfo t, final String scriptId) {
        clearTargetLoaded(t, scriptId);
        final String pname = pluginNameFor(scriptId);
        final String token = prefs.getString("token", "");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONObject p = new JSONObject();
                    p.put("name", pname);
                    callTarget(t, "plugin_unload", p, token);
                } catch (Throwable ignored) {
                }
            }
        }, "rvset-plugin-unload").start();
    }

    private void removeScript(final String scriptId) {
        final String name = pluginNameFor(scriptId);
        Set<String> sel = selectedTargets(scriptId);
        for (TargetInfo t : new ArrayList<>(lastTargets)) {
            if (sel.contains(targetIdentity(t)) || pluginLoaded.contains(t.key + ":" + scriptId)) {
                unloadScriptFromTarget(t, scriptId);
            }
        }
        clearScriptRuntimeKeys(scriptId);
        if (pluginDir != null) {
            File f = new File(pluginDir, name);
            if (f.exists()) f.delete();
        }
        prefs.edit().remove("targets:" + scriptId).apply();
        updatePluginUi();
        uiLog("已移除脚本 " + name);
        refresh();
    }

    private void pickPlugin() {
        try {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(intent, "选择 JS 功能脚本"), REQ_PICK_PLUGIN);
        } catch (Throwable t) {
            toast("无法打开文件选择器");
            uiLog("选择脚本失败: " + t);
        }
    }

    private void importPluginFile(Uri uri) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new IllegalStateException("无法打开文件");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 512 * 1024) throw new IllegalStateException("脚本超过 512KB");
                bos.write(buf, 0, n);
            }
            in.close();
            String source = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            String name = uri.getLastPathSegment();
            if (name == null) name = "plugin-" + System.currentTimeMillis() + ".js";
            int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf(':'));
            if (slash >= 0) name = name.substring(slash + 1);
            name = name.replaceAll("[^A-Za-z0-9._-]", "_");
            if (name.isEmpty()) name = "plugin-" + System.currentTimeMillis() + ".js";
            if (!name.endsWith(".js")) name = name + ".js";
            if (name.length() > 64) name = name.substring(0, 61) + ".js";
            initPluginDir();
            File target = new File(pluginDir, name);
            FileOutputStream fos = new FileOutputStream(target);
            fos.write(source.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.close();
            final String fname = name;
            final int fsize = source.length();
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    String scriptId = "file:" + fname;
                    clearScriptRuntimeKeys(scriptId);
                    updatePluginUi();
                    uiLog("已导入脚本 " + fname + " · " + Math.max(1, fsize / 1024) + " KB");
                    chooseTargets(scriptId, fname, true);
                    refresh();
                }
            });
        } catch (Throwable t) {
            final String msg = String.valueOf(t.getMessage() != null ? t.getMessage() : t);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    toast("脚本导入失败");
                    uiLog("脚本导入失败: " + msg);
                }
            });
        }
    }

    private String readScriptText(File f) throws Exception {
        int len = (int) f.length();
        if (len > 512 * 1024) throw new IllegalStateException("script too large");
        byte[] buf = new byte[len];
        FileInputStream in = new FileInputStream(f);
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) break;
            off += n;
        }
        in.close();
        return new String(buf, 0, off, StandardCharsets.UTF_8);
    }

    private static final class ScriptSpec {
        String id;
        String pluginName;
        String source;
    }

    private void maybeSendPlugins(List<TargetInfo> targets) {
        final List<ScriptSpec> specs = new ArrayList<>();
        for (File f : pluginFiles()) {
            try {
                ScriptSpec sp = new ScriptSpec();
                sp.id = "file:" + f.getName();
                sp.pluginName = f.getName();
                sp.source = readScriptText(f);
                specs.add(sp);
            } catch (Throwable ignored) {
            }
        }
        if (specs.isEmpty()) return;
        final String token = prefs.getString("token", "");
        long now = System.currentTimeMillis();
        for (final TargetInfo t : targets) {
            if (!t.enabled) continue;
            final String identity = targetIdentity(t);
            for (final ScriptSpec spec : specs) {
                if (!selectedTargets(spec.id).contains(identity)) continue;
                final String key = t.key + ":" + spec.id;
                if (pluginLoaded.contains(key) || pluginSending.contains(key)) continue;
                Long last = pluginAttempts.get(key);
                if (last != null && now - last < 8000L) continue;
                pluginAttempts.put(key, now);
                pluginSending.add(key);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        JSONObject res = null;
                        try {
                            JSONObject p = new JSONObject();
                            p.put("name", spec.pluginName);
                            p.put("source", spec.source);
                            res = callTarget(t, "plugin_load", p, token);
                        } catch (Throwable ignored) {
                        }
                        final boolean ok = res != null;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                pluginSending.remove(key);
                                if (ok) {
                                    pluginLoaded.add(key);
                                    updatePluginUi();
                                    uiLog("脚本已加载: " + shortPkg(t.pkg) + " · " + spec.pluginName);
                                } else {
                                    uiLog("脚本加载失败: " + shortPkg(t.pkg) + " · " + spec.pluginName);
                                }
                            }
                        });
                    }
                }, "rvset-plugin").start();
            }
        }
    }

    private void copy(String value) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("rvset", value));
                toast("已复制");
            }
        } catch (Throwable t) {
            toast("复制失败");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------
    // Data holders
    // ------------------------------------------------------------------

    private static final class TargetInfo {
        String key;
        String transport;
        String pkg;
        String appName;
        Bitmap icon;
        String proc;
        String version;
        String unixName;
        int pid;
        int tcpPort = -1;
        boolean enabled;
        boolean hasTcp;
        boolean hasUnix;
        int hooks;
        int events;
        int classes;
        boolean nativeLoaded;
    }

    private static final class LogRec {
        String src;
        long time;
        String level;
        String tag;
        String msg;
    }

    private static final class Line {
        long time;
        String level;
        String tag;
        String msg;
        String src;
        boolean ui;
    }

    private static final class Ev {
        String src;
        JSONObject json;
        long time;
    }
}
