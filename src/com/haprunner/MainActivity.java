package com.haprunner;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.content.Intent;
import android.os.Process;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 通用 HAP 运行器（Android 侧宿主）
 *
 * 用法：点「选择 HAP 文件」→ 文件管理器里选任意 .hap → 自动解析并解包成 ArkUI-X 目录结构
 *       → 点「运行」交给 ArkUI-X 运行时拉起 ArkTS 页面（运行时缺失时给出精确缺失项）。
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
    private static final int REQ_TREE = 1002;
    private static final int REQ_STORAGE = 1003;
    private static final String LOG = "HAPRUNNER";
    private static final String PREFS = "hap_runner";

    /** 市场清单（阿里云 ECS 59.110.105.227:8081）：更新公告正文取本应用条目 notes */
    private static final String MARKET_MANIFEST_URL = "http://59.110.105.227:8081/updater/manifest.json";
    /** 市场清单拉取：连接超时（毫秒） */
    private static final int MARKET_CONNECT_TIMEOUT_MS = 3000;
    /** 市场清单拉取：读取超时（毫秒） */
    private static final int MARKET_READ_TIMEOUT_MS = 5000;
    /** 已同意用户协议时记录的本机 versionCode；高于此值的新版本会再次提示 */
    private static final String KEY_AGREEMENT_VC = "agreement_accepted_vc";
    /** 已读更新公告时记录的本机 versionCode；高于此值的新版本会再次提示 */
    private static final String KEY_NOTICE_VC = "notice_accepted_vc";
    /** 联网取公告失败 / 清单无 notes 时的兜底文案 */
    private static final String FALLBACK_NOTICE = "欢迎使用 HAP 运行器。本次更新优化了界面与交互细节，"
            + "完善了 HAP 解析、导入与运行流程，修复了已知问题。如在使用中遇到问题，可在「更多」中反馈。";
    /** 首次启动协议弹窗正文（用户协议与隐私政策概要） */
    private static final String AGREEMENT_BODY = "欢迎使用 HAP 运行器。使用本服务前，请了解我们对你个人信息的处理方式：\n\n"
            + "· 仅读取你手动选择或扫描到的 .hap 文件，复制到本机私有目录后解析运行；\n"
            + "· 本应用不上传任何文件，也不收集使用统计；运行起来的应用自行联网，属其自身行为；\n"
            + "· 崩溃、运行与操作记录仅保存在本机，只有你主动导出时才经系统分享面板交给你选择的应用；\n"
            + "· 存储读取用于扫描和读取 .hap，前台服务与唤醒用于运行期间保活，均可在系统设置随时撤销。\n\n"
            + "点击「同意」即表示你已阅读并接受上述用户协议与隐私政策概要。";

    // 主题色板（深浅两套，由设置页切换后重建页面生效）
    private String bg, card, txt, sub, accent, warn, ok, pillBg, pillFg;
    /** 权限警示 Banner 配色（背景 / 边框 / 前景文字） */
    private String bannerBg, bannerBorder, bannerFg;
    /** 扫描结果（待处理项）卡片背景 / 边框 */
    private String foundBg, foundBorder;
    /** 设置/列表分割线颜色 */
    private String lineColor;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout listBox;
    private ScrollView homeScroll;
    private LinearLayout foundBox;
    private TextView statusView;
    private TextView scanStatus;
    private HapStore store;
    private PkgMeta meta;
    private HapScanner scanner;
    private AlertDialog settingsDialog;
    private AlertDialog agreementDialog;
    private AlertDialog noticeDialog;

    // 自更新（设置页 →「应用更新」）状态机：0 空闲 / 1 检查中 / 2 已发现 / 3 下载中 / 4 已下载
    private AlertDialog updateDialog;
    private TextView updateStatus;
    private TextView updateAction;
    private android.widget.ProgressBar updateBar;
    private int updateStage;
    private UpdateChecker.Info updatePending;
    private File installPendingApk;
    private final java.util.concurrent.atomic.AtomicBoolean updateCancel =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 抽屉搜索关键词（小写），空串表示不过滤 */
    private String filter = "";

    /** 分类筛选：all / ok / bad */
    private String category = "all";

    /** 排序方式：version / name / time / size */
    private String sortMode = "version";

    /** 当前在 :host 进程里跑的应用（用于卡片"运行中"标记） */
    private String runningName = "";
    private String runningBundle = "";
    private long runningAt = 0L;

    private LinearLayout chipsBox;
    private EditText searchBox;
    /** 顶部「所有文件访问权限」警示条：授权状态变化时可整体重建/移除 */
    private LinearLayout permissionBanner;
    /** 根布局，供权限警示条按授权状态动态插入/移除 */
    private LinearLayout rootBox;
    /** 上次回到前台时是否可扫描整机，用于检测权限由否→是并自动重扫 */
    private boolean lastCanScan;
    /** 扫描结果分区是否处于收起态；收起只隐藏卡片列表，标题栏保留并可再展开 */
    private boolean scanCollapsed;
    /** 最近一次扫描到的待处理包，供收起/展开切换时重渲染，不必重新扫盘 */
    private final List<HapScanner.HapRef> lastFoundRefs = new ArrayList<>();
    /** 扫描防重入：连点刷新/扫描只跑一个扫描线程，避免叠加重复扫盘 */
    private final java.util.concurrent.atomic.AtomicBoolean scanning =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 当前版本卡片容器（抽屉里"该用哪一份"的显式出口） */
    private LinearLayout curBox;
    /** 宽屏双栏右侧详情面板（窄屏不创建，详情走弹窗） */
    private LinearLayout detailPanel;
    /** 宽屏下当前在右栏选中的包 */
    private HapPackage selectedPkg;
    /** 抽屉目录变化标记：FileObserver 只当信号，不做业务判断 */
    private volatile boolean dirty;
    /** 只有前台可见时才响应变化，后台只置脏标记 */
    private boolean resumed;
    /** refresh 幂等锁，防下载回调 / FileObserver / onResume 三处同时重入 */
    private final java.util.concurrent.atomic.AtomicBoolean refreshing =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** 解析缓存：路径 -> (size, mtime, 结果)，抽屉里堆多份大包时避免重复算 SHA-256 */
    private final java.util.concurrent.ConcurrentHashMap<String, Cached> parseCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 当前版本（预检通过里 versionCode 最大、同版本取最新写入的那份） */
    private HapPackage currentPkg;
    private FileObserver hapsObserver;
    private Runnable pendingRefresh;

    private static class Cached {
        final long size;
        final long mtime;
        final HapPackage pkg;

        Cached(long size, long mtime, HapPackage pkg) {
            this.size = size;
            this.mtime = mtime;
            this.pkg = pkg;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyThemePalette();
        RuntimeManager.init(getFilesDir());
        RuntimeManager.setRepoBase(getSharedPreferences(PREFS, MODE_PRIVATE).getString("repo_base", ""));
        store = new HapStore(this);
        meta = new PkgMeta(this);
        scanner = new HapScanner(this);

        FrameLayout shell = new FrameLayout(this);
        shell.setBackgroundColor(Color.parseColor(bg));

        ScrollView scroll = new ScrollView(this);
        homeScroll = scroll;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(28));
        rootBox = root;
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -2));
        shell.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("我的应用", 24, txt, true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(iconBtn(isDarkTheme() ? ICON_SUN : ICON_MOON, "明暗模式", () -> toggleTheme()));
        header.addView(iconBtn(ICON_WEB, "打开官网", () -> openOfficialSite()));
        header.addView(iconBtn(ICON_SEARCH, "搜索应用", () -> toggleSearch()));
        header.addView(iconBtn(ICON_REFRESH, "刷新状态与列表", this::manualRefresh));
        header.addView(iconBtn(ICON_MORE, "更多", () -> showMoreMenu()));
        root.addView(header);

        // 真机实测：Android 11+ 不给「所有文件访问权限」时，Download 里的 .hap 一个都扫不到，
        // 但界面上原本没有任何说明，用户会以为扫描坏了。做成带警示图标的全局 Banner，右侧直接去授权。
        renderPermissionBanner();

        // 搜索框：默认收起，点标题栏放大镜展开
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("搜索：包名 / 应用名 / 版本");
        search.setTextSize(13);
        search.setHintTextColor(Color.parseColor(sub));
        search.setTextColor(Color.parseColor(txt));
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(Color.parseColor(pillBg));
        sb.setCornerRadius(dp(14));
        search.setBackground(sb);
        search.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = dp(12);
        slp.bottomMargin = dp(4);
        search.setVisibility(View.GONE);
        root.addView(search, slp);
        searchBox = search;
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
            public void onTextChanged(CharSequence s, int st, int b, int c) { }
            public void afterTextChanged(android.text.Editable e) {
                String v = e == null ? "" : e.toString().trim().toLowerCase();
                if (!v.equals(filter)) {
                    filter = v;
                    refresh();
                }
            }
        });

        // 分类 chips
        chipsBox = new LinearLayout(this);
        chipsBox.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = dp(10);
        clp.bottomMargin = dp(6);
        root.addView(chipsBox, clp);
        renderChips();

        statusView = text(runtimeLine(), 11, RuntimeProbe.isReady() ? ok : warn, false);
        statusView.setPadding(dp(4), dp(2), dp(2), dp(10));
        root.addView(statusView);

        scanStatus = text("", 11, sub, false);
        scanStatus.setPadding(dp(2), 0, dp(2), dp(8));
        root.addView(scanStatus);

        // 我的应用列表在前，扫描结果在后：真机上扫描结果会顶到首屏，把用户的卡片挤到看不见
        // 宽屏（≥600dp）左列表 + 右详情双栏；窄屏单栏，详情走弹窗
        LinearLayout contentRow = new LinearLayout(this);
        contentRow.setOrientation(LinearLayout.HORIZONTAL);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.addView(listBox, new LinearLayout.LayoutParams(-1, -2));
        contentRow.addView(leftCol, new LinearLayout.LayoutParams(0, -2, 1f));
        if (isWideScreen()) {
            detailPanel = new LinearLayout(this);
            detailPanel.setOrientation(LinearLayout.VERTICAL);
            detailPanel.setPadding(dp(12), 0, 0, 0);
            contentRow.addView(detailPanel, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(contentRow, new LinearLayout.LayoutParams(-1, -2));

        foundBox = new LinearLayout(this);
        foundBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(foundBox, new LinearLayout.LayoutParams(-1, -2));

        // 右下角悬浮按钮（FAB）：高频操作是导入/扫描与运行，不再用通栏大按钮抢占视觉权重
        TextView create = text("＋ 导入应用", 15, bg, true);
        GradientDrawable cb = new GradientDrawable();
        cb.setColor(Color.parseColor(accent));
        cb.setCornerRadius(dp(18));
        create.setBackground(cb);
        create.setGravity(Gravity.CENTER);
        create.setPadding(dp(20), dp(13), dp(20), dp(13));
        create.setContentDescription("导入应用");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            create.setTooltipText("导入 .hap 应用包");
        }
        create.setOnClickListener(v -> openPicker());
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, -2);
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.rightMargin = dp(16);
        flp.bottomMargin = dp(16);
        shell.addView(create, flp);

        setContentView(shell);
        sortMode = getSharedPreferences(PREFS, MODE_PRIVATE).getString("sort_mode", "version");
        lastCanScan = HapScanner.canScanAll(this);
        installCrashLogger();
        opLog("启动", "应用启动 " + selfVersionName() + "(" + selfVersionCode() + ")");
        startHapsWatcher();
        refresh();
        ui.postDelayed(statusTicker, 1200);
        handleViewIntent(getIntent());
        ui.postDelayed(this::showAgreementNotice, 700);

        if (HapScanner.canScanAll(this)) {
            ui.postDelayed(this::startScan, 300);
        }
    }

    // ------------------------------------------------------------- 自动扫描

    private void openTreePicker() {
        opLog("导入", "选择文件夹");
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE);
        } catch (Exception e) {
            Toast.makeText(this, "没有目录选择器：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 按当前授权状态重建/移除顶部权限警示条；从系统设置授权回来或点刷新时调用 */
    private void renderPermissionBanner() {
        if (rootBox == null) {
            return;
        }
        if (permissionBanner != null) {
            rootBox.removeView(permissionBanner);
            permissionBanner = null;
        }
        boolean need = Build.VERSION.SDK_INT >= 30 && !HapScanner.canScanAll(this);
        if (!need) {
            return;
        }
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bgb = new GradientDrawable();
        bgb.setColor(Color.parseColor(bannerBg));
        bgb.setCornerRadius(dp(12));
        bgb.setStroke(dp(1), Color.parseColor(bannerBorder));
        bar.setBackground(bgb);
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));
        TextView warnIcon = text("⚠", 15, bannerFg, true);
        warnIcon.setPadding(0, 0, dp(10), 0);
        bar.addView(warnIcon);
        TextView t = text("未开启「所有文件访问权限」，只能看到已导入的包；开启后可扫描整机 .hap", 12, bannerFg, false);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView go = text("去授权", 12, bg, true);
        GradientDrawable gob = new GradientDrawable();
        gob.setColor(Color.parseColor(bannerFg));
        gob.setCornerRadius(dp(14));
        go.setBackground(gob);
        go.setPadding(dp(12), dp(6), dp(12), dp(6));
        go.setOnClickListener(v -> requestAllFilesAccess());
        bar.addView(go);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = dp(10);
        rootBox.addView(bar, 1);
        permissionBanner = bar;
    }

    /** 标题栏刷新按钮：重探权限/环境状态、刷新已导入列表并重新扫描本机 */
    private void manualRefresh() {
        opLog("刷新", "手动刷新状态与列表");
        renderPermissionBanner();
        if (statusView != null) {
            statusView.setText(runtimeLine());
            statusView.setTextColor(Color.parseColor(RuntimeProbe.isReady() ? ok : warn));
        }
        refresh();
        // 未授权整机时也扫可访问的部分目录；startScan 内部有防重入与未授权提示
        startScan();
        Toast.makeText(this, "已刷新，正在扫描本机", Toast.LENGTH_SHORT).show();
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            opLog("权限", "跳转「所有文件访问权限」设置页");
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable t) {
                Toast.makeText(this, "请在系统设置中授予完整存储权限", Toast.LENGTH_LONG).show();
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            opLog("权限", "申请存储读取权限");
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            opLog("权限", granted ? "存储读取权限已授予" : "存储读取权限被拒绝");
            lastCanScan = HapScanner.canScanAll(this);
            renderPermissionBanner();
            if (statusView != null) {
                statusView.setText(runtimeLine());
                statusView.setTextColor(Color.parseColor(RuntimeProbe.isReady() ? ok : warn));
            }
            startScan();
        }
    }

    private void startScan() {
        startScan(false);
    }

    private void startScan(boolean deep) {
        opLog("扫描", deep ? "深度扫描本机目录" : "扫描本机目录");
        if (scanner != null) {
            scanner.setDeepScan(deep);
        }
        if (scanStatus == null) {
            return;
        }
        if (!scanning.compareAndSet(false, true)) {
            scanStatus.setText("正在扫描…");
            return;
        }
        if (!HapScanner.canScanAll(this)) {
            scanStatus.setText("未授予完整存储权限，只扫描了部分目录");
        } else {
            scanStatus.setText("扫描中…");
        }
        new Thread(() -> {
            try {
                List<HapScanner.HapRef> refs = scanner.scan(new HapScanner.Listener() {
                    @Override
                    public void onProgress(String msg) {
                        ui.post(() -> {
                            if (scanStatus != null) {
                                scanStatus.setText(msg);
                            }
                        });
                    }

                    @Override
                    public void onFound(List<HapScanner.HapRef> r) {
                        ui.post(() -> renderFound(r));
                    }

                    @Override
                    public void onPartial(List<HapScanner.HapRef> r, String msg) {
                        ui.post(() -> {
                            if (scanStatus != null) {
                                scanStatus.setText(msg);
                            }
                            if (r != null && !r.isEmpty()) {
                                renderFound(r);
                            }
                        });
                    }
                });
                Log.i(LOG, "scan found " + refs.size());
                for (HapScanner.HapRef r : refs) {
                    Log.i(LOG, "scan: " + r.path + "  " + r.size + "B");
                }
            } catch (Throwable t) {
                Log.e(LOG, "scan failed", t);
                ui.post(() -> {
                    if (scanStatus != null) {
                        scanStatus.setText("扫描中断：" + t.getMessage());
                    }
                });
            } finally {
                scanning.set(false);
            }
        }).start();
    }

    private void renderFound(List<HapScanner.HapRef> refs) {
        if (foundBox == null) {
            return;
        }
        lastFoundRefs.clear();
        if (refs == null) {
            refs = new ArrayList<>();
        }
        lastFoundRefs.addAll(refs);
        foundBox.removeAllViews();
        // 去重：同一文件可能同时被目录遍历与 MediaStore 命中。先按绝对路径/URI 归一，
        // 再对已落地文件按指纹去重；指纹相同视为同一份包，只保留第一条，避免两张一模一样的卡片。
        List<HapScanner.HapRef> dedup = new ArrayList<>();
        Set<String> seenPath = new HashSet<>();
        Set<String> seenSha = new HashSet<>();
        int dupSkipped = 0;
        for (HapScanner.HapRef r : refs) {
            String pkey = r.path != null ? r.path : "uri:" + r.uri;
            if (!seenPath.add(pkey)) {
                dupSkipped++;
                continue;
            }
            if (r.file != null && r.file.exists()) {
                String sha = shortShaOf(r.file);
                if (sha != null && !sha.isEmpty()) {
                    if (!seenSha.add(sha)) {
                        dupSkipped++;
                        continue;
                    }
                }
            }
            dedup.add(r);
        }
        scanStatus.setText("扫描到 " + dedup.size() + " 个应用包" + (dupSkipped > 0 ? "（已合并 " + dupSkipped + " 个重复）" : ""));
        if (dedup.isEmpty()) {
            LinearLayout empty = card();
            empty.addView(text("没有找到 .hap 文件", 13, txt, true));
            empty.addView(text(Build.VERSION.SDK_INT >= 30 && !HapScanner.canScanAll(this)
                    ? "这台机器还没给「所有文件访问权限」，扫不到 Download 里的 .hap；点上方「去授权」后重新扫描"
                    : "可点「选择文件夹」，或先授予存储权限后重新扫描", 11, sub, false));
            foundBox.addView(empty);
            return;
        }
        // 我的应用在上、扫描结果在下，这里给扫描结果一个明确的分区标题，并允许收起/展开
        LinearLayout title = new LinearLayout(this);
        title.setOrientation(LinearLayout.HORIZONTAL);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(0, dp(14), 0, dp(2));
        title.addView(text("扫描结果（" + dedup.size() + "）", 13, sub, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView fold = text(scanCollapsed ? "展开" : "收起", 12, accent, true);
        fold.setPadding(dp(10), dp(4), dp(2), dp(4));
        fold.setOnClickListener(v -> {
            scanCollapsed = !scanCollapsed;
            renderFound(lastFoundRefs);
        });
        title.addView(fold);
        foundBox.addView(title);
        if (scanCollapsed) {
            foundBox.addView(text("已收起扫描结果，点右侧「展开」查看待处理包", 11, sub, false));
            return;
        }
        int limit = Math.min(dedup.size(), 50);
        for (int i = 0; i < limit; i++) {
            foundBox.addView(foundRow(dedup.get(i)));
        }
        if (dedup.size() > limit) {
            foundBox.addView(text("只显示前 50 个，共 " + dedup.size() + " 个", 11, sub, false));
        }
    }

    /** 取文件前 64KB 算短指纹，避免对大包做全量 SHA；取不到返回空串 */
    private String shortShaOf(File f) {
        java.io.RandomAccessFile raf = null;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            raf = new java.io.RandomAccessFile(f, "r");
            byte[] buf = new byte[8192];
            long remain = Math.min(raf.length(), 65536);
            long read = 0;
            while (read < remain) {
                int n = raf.read(buf, 0, (int) Math.min(buf.length, remain - read));
                if (n < 0) break;
                md.update(buf, 0, n);
                read += n;
            }
            return android.util.Base64.encodeToString(md.digest(), android.util.Base64.NO_WRAP)
                    .replace('/', ' ').replace('+', ' ').trim();
        } catch (Throwable t) {
            return "";
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (Throwable ignored) { }
            }
        }
    }

    /** 取整包 SHA-256 前 12 位作短指纹，用于拦截回执展示 */
    private static String shortFingerprint(String sha) {
        if (sha == null || sha.isEmpty()) return "-";
        return sha.length() >= 12 ? sha.substring(0, 12) : sha;
    }

    private LinearLayout foundRow(HapScanner.HapRef ref) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        // 扫描结果是待处理项：虚线边框 + 更暗背景，与已导入卡片明确区分
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(foundBg));
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), Color.parseColor(foundBorder));
        box.setBackground(g);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        box.setLayoutParams(lp);

        // 尝试解析包内可读名 / 包名 / 版本；解析失败则回退文件名
        String label = null;
        String bundle = null;
        String ver = null;
        try {
            HapPackage parsed = ref.file != null ? HapPackage.parse(ref.file) : null;
            if (parsed != null) {
                label = parsed.appLabel;
                bundle = parsed.bundleName;
                ver = parsed.versionLabel();
            }
        } catch (Throwable ignored) {
        }
        if (label == null || label.isEmpty()) {
            String fn = ref.name;
            int dot = fn.lastIndexOf('.');
            label = dot > 0 ? fn.substring(0, dot) : fn;
        }
        box.addView(singleLine(text(label, 15, txt, true)));
        String subLine = (bundle != null && !"-".equals(bundle)) ? bundle : shortPath(ref.path);
        if (ver != null && !"-".equals(ver)) {
            subLine = subLine.isEmpty() ? ver : subLine + " · " + ver;
        }
        subLine = subLine + "  ·  " + (ref.size / 1024) + " KB";
        box.addView(singleLine(text(subLine, 11, sub, false)));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);
        TextView run = pill("运行", accent);
        run.setOnClickListener(v -> importRef(ref, true));
        TextView imp = pill("加入列表", pillBg, txt);
        imp.setOnClickListener(v -> importRef(ref, false));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-2, -2);
        lp1.rightMargin = dp(8);
        actions.addView(run, lp1);
        actions.addView(imp, new LinearLayout.LayoutParams(-2, -2));
        box.addView(actions);
        return box;
    }

    /** 长路径只留末两级目录，避免撑爆卡片 */
    private String shortPath(String path) {
        if (path == null) {
            return "";
        }
        String p = path.replace('\\', '/');
        int slash = p.lastIndexOf('/');
        if (slash <= 0) {
            return p;
        }
        int prev = p.lastIndexOf('/', slash - 1);
        return prev >= 0 ? "…" + p.substring(prev + 1) : p.substring(slash + 1);
    }

    private void importRef(HapScanner.HapRef ref) {
        importRef(ref, false);
    }

    private void importRef(HapScanner.HapRef ref, boolean thenRun) {
        Toast.makeText(this, "正在导入…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File local = ref.file != null ? store.importFile(ref.file) : store.importUri(ref.uri);
                HapPackage pkg = HapPackage.parse(local);
                FingerprintLedger.register(this, pkg);
                unpack(pkg);
                Verdict iv = pkg.computeVerdict();
                Log.i(LOG, "scan-import " + local.getName() + " bundle=" + pkg.bundleName
                        + " module=" + pkg.moduleName + " ability=" + pkg.primaryAbility()
                        + " verdict=" + iv.code + " " + iv.summary);
                ui.post(() -> {
                    opLog("导入", "导入 " + local.getName() + " · " + pkg.bundleName);
                    Toast.makeText(this, "已加入列表", Toast.LENGTH_SHORT).show();
                    refresh();
                    // 导入后把首屏拉回「我的应用」，否则用户看不到刚加进来的卡片
                    if (homeScroll != null) {
                        ui.postDelayed(() -> homeScroll.smoothScrollTo(0, 0), 400);
                    }
                    if (thenRun) {
                        tryRun(pkg);
                    }
                });
            } catch (Exception e) {
                Log.e(LOG, "scan-import failed", e);
                opLog("导入", "导入失败：" + e.getMessage());
                ui.post(() -> Toast.makeText(this, "导入失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleViewIntent(intent);
    }

    /** 支持从文件管理器「打开方式」/「分享」直接把 .hap 送进来 */
    private void handleViewIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        // 桌面快捷方式：按 storageKey 直接回到宿主并自动拉起对应包
        String scKey = intent.getStringExtra("shortcut_key");
        if (scKey != null && !scKey.isEmpty()) {
            launchByShortcut(scKey);
            return;
        }
        Uri uri = intent.getData();
        if (uri == null) {
            return;
        }
        // 输入校验：只接受 content/file 本地引用，拒绝 http/mailto 等其他 scheme；
        // file 直链还需文件名以 .hap 结尾，避免被诱导导入任意本地文件。
        String scheme = uri.getScheme();
        boolean schemeOk = "content".equals(scheme) || "file".equals(scheme);
        String seg = uri.getLastPathSegment();
        boolean typeOk = !"file".equals(scheme) || seg == null
                || seg.toLowerCase().endsWith(EnginePaths.HAP_EXT);
        if (!schemeOk || !typeOk) {
            Log.w(LOG, "view-intent 拒绝非 HAP 输入: scheme=" + scheme + " seg=" + seg);
            Toast.makeText(this, "仅支持导入 .hap 包", Toast.LENGTH_SHORT).show();
            return;
        }
        final Uri u = uri;
        Toast.makeText(this, "正在导入…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File local = store.importUri(u);
                HapPackage pkg = HapPackage.parse(local);
                unpack(pkg);
                Log.i(LOG, "view-intent imported " + local.getName() + " bundle=" + pkg.bundleName
                        + " module=" + pkg.moduleName + " ability=" + pkg.primaryAbility());
                opLog("导入", "外部打开方式导入 " + local.getName() + " · " + pkg.bundleName);
                ui.post(this::refresh);
            } catch (Exception e) {
                Log.e(LOG, "view-intent import failed", e);
                opLog("导入", "外部导入失败：" + e.getMessage());
            }
        }).start();
    }

    /** 快捷方式落点：按 storageKey 在已导入包中查找并自动拉起；找不到则提示并刷新列表。 */
    private void launchByShortcut(String key) {
        new Thread(() -> {
            HapPackage found = null;
            for (File f : store.list()) {
                try {
                    HapPackage p = parseCached(f);
                    if (key.equals(p.storageKey())) {
                        found = p;
                        break;
                    }
                } catch (Throwable ignored) {
                }
            }
            HapPackage pkg = found;
            ui.post(() -> {
                if (pkg == null) {
                    Toast.makeText(this, "未找到对应应用，可能已被删除", Toast.LENGTH_SHORT).show();
                    refresh();
                    return;
                }
                tryRun(pkg);
            });
        }).start();
    }

    @Override
    public void onBackPressed() {
        // 搜索框展开时，返回键先收起搜索，而不是直接退出
        if (searchBox != null && searchBox.getVisibility() == View.VISIBLE) {
            searchBox.setText("");
            searchBox.setVisibility(View.GONE);
            filter = "";
            refresh();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("结束 HAP 运行器")
                .setMessage("退出后会停止正在运行的应用，确定结束吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("结束", (d, w) -> finish())
                .show();
    }

    /**
     * 协议弹窗（首次安装 / 升级后首次启动）：套协议模板双按钮。
     * 已同意过当前及更高版本则直接进入更新公告判断；「同意」进入并记录，「不同意并退出」退出应用。
     */
    private void showAgreementNotice() {
        if (isFinishing()) return;
        final int localVc = selfVersionCode();
        long agreed = getSharedPreferences(PREFS, MODE_PRIVATE).getLong(KEY_AGREEMENT_VC, 0);
        if (agreed >= localVc) {
            showUpdateNotice(false);
            return;
        }
        renderAgreementNotice();
    }

    /** 协议模板白卡片：标题 + 滚动协议正文 + 绿色「同意」+「不同意并退出」 */
    private void renderAgreementNotice() {
        try {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(20), dp(22), dp(20), dp(20));
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Color.parseColor("#ffffff"));
            cardBg.setCornerRadius(dp(18));
            card.setBackground(cardBg);

            TextView title = text("用户协议和隐私政策概要", 18, "#16171c", true);
            title.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
            tp.bottomMargin = dp(14);
            card.addView(title, tp);

            ScrollView sv = new ScrollView(this);
            TextView body = text(AGREEMENT_BODY, 14, "#333333", false);
            body.setLineSpacing(dp(2), 1.2f);
            sv.addView(body, new ViewGroup.LayoutParams(-1, -2));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.bottomMargin = dp(18);
            card.addView(sv, bp);

            TextView agree = text("同意", 16, "#ffffff", true);
            agree.setGravity(Gravity.CENTER);
            GradientDrawable agreeBg = new GradientDrawable();
            agreeBg.setColor(Color.parseColor("#2e9e4f"));
            agreeBg.setCornerRadius(dp(24));
            agree.setBackground(agreeBg);
            agree.setPadding(dp(20), dp(13), dp(20), dp(13));
            agree.setOnClickListener(v -> {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putLong(KEY_AGREEMENT_VC, selfVersionCode()).apply();
                opLog("协议", "同意用户协议与隐私政策");
                if (agreementDialog != null && agreementDialog.isShowing()) agreementDialog.dismiss();
                showUpdateNotice(false);
            });
            card.addView(agree, new LinearLayout.LayoutParams(-1, -2));

            TextView refuse = text("不同意并退出", 15, "#16171c", false);
            refuse.setGravity(Gravity.CENTER);
            refuse.setPadding(dp(20), dp(12), dp(20), dp(6));
            refuse.setOnClickListener(v -> {
                opLog("协议", "不同意并退出应用");
                exitApp();
            });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.topMargin = dp(8);
            card.addView(refuse, rp);

            agreementDialog = new AlertDialog.Builder(this)
                    .setView(card)
                    .setCancelable(false)
                    .create();
            agreementDialog.setCanceledOnTouchOutside(false);
            agreementDialog.setOnKeyListener((d, keyCode, e) -> {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK) { exitApp(); return true; }
                return false;
            });
            agreementDialog.show();
        } catch (Throwable ignored) {
            // 协议弹窗失败不影响正常使用
        }
    }

    /**
     * 更新公告弹窗：正文联网取市场清单本应用条目 notes，单按钮「知道了」。
     *
     * @param manual 设置页手动查看：不写已读标记。
     */
    private void showUpdateNotice(boolean manual) {
        if (isFinishing()) return;
        final int localVc = selfVersionCode();
        if (!manual) {
            long read = getSharedPreferences(PREFS, MODE_PRIVATE).getLong(KEY_NOTICE_VC, 0);
            if (read >= localVc) return;
        }
        new Thread(() -> {
            String notes = fetchMarketNotes();
            if (notes == null || notes.trim().isEmpty()) notes = FALLBACK_NOTICE;
            final String body = notes.trim();
            ui.post(() -> {
                if (!isFinishing()) renderUpdateNotice(body, manual);
            });
        }).start();
    }

    /** 后台拉市场清单，匹配本包名条目取 notes；失败 / 无条目返回空串 */
    private String fetchMarketNotes() {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(MARKET_MANIFEST_URL).openConnection();
            c.setConnectTimeout(MARKET_CONNECT_TIMEOUT_MS);
            c.setReadTimeout(MARKET_READ_TIMEOUT_MS);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "HapRunner-Notice/1");
            int code = c.getResponseCode();
            if (code != 200) return "";
            String body = readAllText(c.getInputStream());
            if (body == null || body.trim().isEmpty()) return "";
            String t = body.trim();
            org.json.JSONArray arr;
            if (t.startsWith("[")) {
                arr = new org.json.JSONArray(t);
            } else {
                org.json.JSONObject root = new org.json.JSONObject(t);
                arr = root.optJSONArray("apps");
                if (arr == null) arr = root.optJSONArray("items");
            }
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject it = arr.optJSONObject(i);
                    if (it == null) continue;
                    if (getPackageName().equals(it.optString("packageName", ""))) {
                        return it.optString("notes", it.optString("body", ""));
                    }
                }
            }
            return "";
        } catch (Throwable e) {
            Log.w(LOG, "拉取更新公告失败: " + e);
            return "";
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private String readAllText(InputStream in) throws java.io.IOException {
        try (InputStream s = in) {
            byte[] buf = new byte[4096];
            StringBuilder sb = new StringBuilder();
            int n;
            while ((n = s.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
            return sb.toString();
        }
    }

    /** 更新公告白卡片：标题 + 滚动正文 + 单按钮「知道了」 */
    private void renderUpdateNotice(String notes, boolean manual) {
        try {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(20), dp(22), dp(20), dp(20));
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Color.parseColor("#ffffff"));
            cardBg.setCornerRadius(dp(18));
            card.setBackground(cardBg);

            TextView title = text("更新公告", 18, "#16171c", true);
            title.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
            tp.bottomMargin = dp(14);
            card.addView(title, tp);

            ScrollView sv = new ScrollView(this);
            TextView body = text(notes, 14, "#333333", false);
            body.setLineSpacing(dp(2), 1.2f);
            sv.addView(body, new ViewGroup.LayoutParams(-1, -2));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.bottomMargin = dp(18);
            card.addView(sv, bp);

            TextView ok = text(manual ? "关闭" : "知道了", 16, "#ffffff", true);
            ok.setGravity(Gravity.CENTER);
            GradientDrawable okBg = new GradientDrawable();
            okBg.setColor(Color.parseColor("#2e9e4f"));
            okBg.setCornerRadius(dp(24));
            ok.setBackground(okBg);
            ok.setPadding(dp(20), dp(13), dp(20), dp(13));
            ok.setOnClickListener(v -> {
                if (!manual) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putLong(KEY_NOTICE_VC, selfVersionCode()).apply();
                    opLog("公告", "已读更新公告");
                } else {
                    opLog("公告", "手动查看更新公告");
                }
                if (noticeDialog != null && noticeDialog.isShowing()) noticeDialog.dismiss();
            });
            card.addView(ok, new LinearLayout.LayoutParams(-1, -2));

            noticeDialog = new AlertDialog.Builder(this)
                    .setView(card)
                    .create();
            noticeDialog.setCanceledOnTouchOutside(false);
            noticeDialog.show();
        } catch (Throwable ignored) {
            // 公告失败不影响正常使用
        }
    }

    /** 退出应用：结束当前 Activity 并结束进程 */
    private void exitApp() {
        try { finish(); } catch (Throwable ignored) {}
        Process.killProcess(Process.myPid());
        System.exit(0);
    }

    /** 操作日志写入包装：仅本机私有目录，不联网、不上传。 */
    private void opLog(String tag, String msg) {
        OpLog.record(this, tag, msg);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // 从系统设置授权页回来时权限状态可能已变：重探一次，同步警示条与状态行
        boolean nowCan = HapScanner.canScanAll(this);
        renderPermissionBanner();
        if (statusView != null) {
            statusView.setText(runtimeLine());
            statusView.setTextColor(Color.parseColor(RuntimeProbe.isReady() ? ok : warn));
        }
        // 权限由否→是：刚授权成功，自动补一次整机扫描并刷新列表
        if (nowCan && !lastCanScan) {
            startScan();
        }
        lastCanScan = nowCan;
        // 后台期间抽屉被写入（自动下载或外部投放），或授权状态变化后，回到前台补一次刷新
        if (!isFinishing()) {
            dirty = false;
            refresh();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
    }

    @Override
    protected void onDestroy() {
        if (hapsObserver != null) {
            try {
                hapsObserver.stopWatching();
            } catch (Throwable ignored) {
            }
            hapsObserver = null;
        }
        if (pendingRefresh != null) {
            ui.removeCallbacks(pendingRefresh);
            pendingRefresh = null;
        }
        ui.removeCallbacks(statusTicker);
        super.onDestroy();
    }

    /** 每 3 秒刷新一次"运行中"状态 */
    private final Runnable statusTicker = new Runnable() {
        @Override
        public void run() {
            refreshRunningLine();
            ui.postDelayed(this, 3000);
        }
    };

    private String runtimeLine() {
        if (!RuntimeProbe.isReady()) {
            return "运行环境：未就绪，只能查看和解包";
        }
        // 真机验证：未授权存储权限时仍能运行已导入的包，但扫不到整机文件，需明确告知。
        // 判定口径与 HapScanner.canScanAll 保持一致：11+ 看「所有文件访问」，10- 看读取权限。
        if (!HapScanner.canScanAll(this)) {
            return "环境已就绪；未授权整机存储权限，只能运行已导入的包，点右上角刷新或 ⋮ → 存储权限 可开启扫描";
        }
        return "运行环境：已就绪，可以打开应用";
    }

    // ------------------------------------------------------------- 首页顶部 / 分类 / 菜单

    private static final int ICON_SUN = 0, ICON_MOON = 1, ICON_WEB = 2, ICON_SEARCH = 3, ICON_MORE = 4, ICON_REFRESH = 5;

    /** 自绘单色图标：不用 emoji，避免彩色字形和整体配色打架 */
    private class GlyphView extends View {
        private final int kind;
        private final int color;

        GlyphView(int kind, int color) {
            super(MainActivity.this);
            this.kind = kind;
            this.color = color;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float r = Math.min(w, h) / 2f - dp(8);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(color);
            p.setStrokeWidth(dp(1.7f));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            switch (kind) {
                case ICON_SUN:
                    c.drawCircle(cx, cy, r * 0.48f, p);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI / 4 * i;
                        float sx = (float) (cx + Math.cos(a) * r * 0.70f);
                        float sy = (float) (cy + Math.sin(a) * r * 0.70f);
                        float ex = (float) (cx + Math.cos(a) * r * 0.98f);
                        float ey = (float) (cy + Math.sin(a) * r * 0.98f);
                        c.drawLine(sx, sy, ex, ey, p);
                    }
                    break;
                case ICON_MOON: {
                    Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
                    fill.setColor(color);
                    c.drawCircle(cx, cy, r * 0.82f, fill);
                    fill.setColor(Color.parseColor(bg));
                    c.drawCircle(cx + r * 0.45f, cy - r * 0.30f, r * 0.72f, fill);
                    break;
                }
                case ICON_WEB:
                    c.drawCircle(cx, cy, r * 0.85f, p);
                    c.drawOval(new RectF(cx - r * 0.38f, cy - r * 0.85f, cx + r * 0.38f, cy + r * 0.85f), p);
                    c.drawLine(cx - r * 0.85f, cy, cx + r * 0.85f, cy, p);
                    break;
                case ICON_SEARCH:
                    c.drawCircle(cx - r * 0.12f, cy - r * 0.12f, r * 0.56f, p);
                    c.drawLine(cx + r * 0.28f, cy + r * 0.28f, cx + r * 0.82f, cy + r * 0.82f, p);
                    break;
                case ICON_REFRESH: {
                    // 标准循环刷新：上下两段弧 + 两端实心箭头，顺时针为正方向
                    Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
                    fill.setColor(color);
                    fill.setStyle(Paint.Style.FILL);
                    float rr = r * 0.92f;
                    RectF ring = new RectF(cx - rr, cy - rr, cx + rr, cy + rr);
                    // 上弧：左下(200°) 经顶部到右下(340°)，顺时针
                    c.drawArc(ring, 200, 140, false, p);
                    // 下弧：右下(20°) 经底部到左下(160°)，顺时针
                    c.drawArc(ring, 20, 140, false, p);
                    drawArrowHead(c, cx, cy, rr, 340, fill);
                    drawArrowHead(c, cx, cy, rr, 160, fill);
                    break;
                }
                default: {
                    Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
                    fill.setColor(color);
                    float dot = dp(1.9f);
                    c.drawCircle(cx, cy - r * 0.52f, dot, fill);
                    c.drawCircle(cx, cy, dot, fill);
                    c.drawCircle(cx, cy + r * 0.52f, dot, fill);
                    break;
                }
            }
        }

        /** 在圆周 θ 端点画实心三角箭头，指向顺时针切线方向（θ：0° 右、90° 下，顺时针） */
        private void drawArrowHead(Canvas c, float cx, float cy, float rr,
                                   float thetaDeg, Paint fill) {
            double th = Math.toRadians(thetaDeg);
            float px = (float) (cx + rr * Math.cos(th));
            float py = (float) (cy + rr * Math.sin(th));
            float tx = (float) (-Math.sin(th));
            float ty = (float) (Math.cos(th));
            float nx = (float) Math.cos(th);
            float ny = (float) Math.sin(th);
            float L = dp(5.5f);
            float W = dp(3.4f);
            Path ap = new Path();
            ap.moveTo(px + tx * L, py + ty * L);
            ap.lineTo(px - tx * L * 0.5f + nx * W, py - ty * L * 0.5f + ny * W);
            ap.lineTo(px - tx * L * 0.5f - nx * W, py - ty * L * 0.5f - ny * W);
            ap.close();
            c.drawPath(ap, fill);
        }
    }

    /** 标题栏图标按钮：自绘单色 + 无障碍描述 + 长按提示 */
    private View iconBtn(int kind, String label, Runnable action) {
        GlyphView v = new GlyphView(kind, Color.parseColor(txt));
        v.setContentDescription(label);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.setTooltipText(label);
        }
        v.setOnClickListener(x -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
        lp.leftMargin = dp(2);
        v.setLayoutParams(lp);
        return v;
    }

    /** 统一单行 + 结尾省略，避免长文件名把卡片撑成不同高度 */
    private TextView singleLine(TextView tv) {
        tv.setSingleLine(true);
        tv.setMaxLines(1);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return tv;
    }

    private void toggleSearch() {
        if (searchBox == null) {
            return;
        }
        if (searchBox.getVisibility() == View.GONE) {
            searchBox.setVisibility(View.VISIBLE);
            searchBox.requestFocus();
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) {
                im.showSoftInput(searchBox, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }
        } else {
            searchBox.setText("");
            searchBox.setVisibility(View.GONE);
        }
    }

    /** 分类 chip：选中态反转配色 */
    private TextView chipView(String label, String key) {
        boolean active = key.equals(category);
        TextView t = text(label, 14, active ? bg : txt, false);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(active ? txt : pillBg));
        g.setCornerRadius(dp(18));
        t.setBackground(g);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            if (key.isEmpty()) {
                openPicker();
                return;
            }
            category = key;
            renderChips();
            refresh();
        });
        return t;
    }

    private void renderChips() {
        if (chipsBox == null) {
            return;
        }
        chipsBox.removeAllViews();
        chipsBox.addView(chipView("全部", "all"));
        chipsBox.addView(chipView("可运行", "ok"));
        chipsBox.addView(chipView("异常", "bad"));
        // 与分类胶囊同形，避免纯文本按钮视觉割裂
        TextView add = chipView("＋ 添加", "");
        add.setOnClickListener(v -> openPicker());
        chipsBox.addView(add);
    }

    private void showMoreMenu() {
        String[] items = {"设备与环境", "排序方式", "扫描本机", "深度扫描", "选择文件夹", "存储权限",
                "存储与缓存", "操作日志", "导出运行日志", "停止运行", "检查更新", "设置", "关于本运行器"};
        new AlertDialog.Builder(this)
                .setTitle("更多")
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0: showDeviceDialog(); break;
                        case 1: showSortMenu(); break;
                        case 2: startScan(); break;
                        case 3: startScan(true); break;
                        case 4: openTreePicker(); break;
                        case 5: requestAllFilesAccess(); break;
                        case 6: showStorageDialog(); break;
                        case 7: showOpLogDialog(); break;
                        case 8: exportLogs(); break;
                        case 9: stopRunning(); break;
                        case 10: showUpdateDialog(); break;
                        case 11: showSettings(); break;
                        default: showAbout(); break;
                    }
                })
                .show();
    }

    private void showSortMenu() {
        final String[] keys = {"version", "name", "time", "size", "recent"};
        String[] labels = {"按版本（新→旧）", "按名称（A→Z）", "按时间（新→旧）", "按体积（大→小）", "按最近运行"};
        int checked = 0;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i].equals(sortMode)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("排序方式")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    sortMode = keys[which];
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString("sort_mode", sortMode).apply();
                    d.dismiss();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showDeviceDialog() {
        String msg = android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + "\nAndroid " + android.os.Build.VERSION.RELEASE
                + "（API " + android.os.Build.VERSION.SDK_INT + "）"
                + "\n\n" + runtimeLine();
        new AlertDialog.Builder(this).setTitle("设备与环境").setMessage(msg)
                .setPositiveButton("关闭", null).show();
    }

    private void showStorageDialog() {
        new Thread(() -> {
            long haps = 0;
            int count = 0;
            for (File f : store.list()) {
                if (f.getName().toLowerCase().endsWith(".tmp")) {
                    continue;
                }
                haps += f.length();
                count++;
            }
            long cache = dirSize(extRoot());
            final String msg = "抽屉：" + count + " 个包 · " + mb(haps)
                    + "\n解包缓存：" + mb(cache);
            ui.post(() -> {
                if (isFinishing()) {
                    return;
                }
                new AlertDialog.Builder(this)
                        .setTitle("存储与缓存")
                        .setMessage(msg)
                        .setPositiveButton("清理缓存", (d, w) -> cleanCache())
                        .setNegativeButton("关闭", null)
                        .show();
            });
        }, "storage-dialog").start();
    }

    // ------------------------------------------------------------- 运行状态 / 日志导出

    /** :host 进程是否存在（存在即代表有 HAP 在前台容器里运行） */
    private ActivityManager.RunningAppProcessInfo hostProc() {
        String hostName = getPackageName() + ":host";
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) {
            return null;
        }
        java.util.List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        if (procs == null) {
            return null;
        }
        for (ActivityManager.RunningAppProcessInfo p : procs) {
            if (hostName.equals(p.processName)) {
                return p;
            }
        }
        return null;
    }

    private long hostPssKb(int pid) {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return 0L;
            }
            android.os.Debug.MemoryInfo[] infos = am.getProcessMemoryInfo(new int[]{pid});
            if (infos != null && infos.length > 0) {
                return infos[0].getTotalPss();
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    /** 每 3 秒刷新顶部运行状态；进程消失时清掉标记并重绘列表 */
    private void refreshRunningLine() {
        if (statusView == null || isFinishing()) {
            return;
        }
        ActivityManager.RunningAppProcessInfo p = hostProc();
        boolean runningNow = p != null;
        if (runningNow) {
            long pss = hostPssKb(p.pid);
            StringBuilder sb = new StringBuilder("运行中：");
            sb.append(runningName.isEmpty() ? "HAP 应用" : runningName);
            if (runningAt > 0) {
                long sec = (System.currentTimeMillis() - runningAt) / 1000;
                sb.append(" · 已运行 ").append(sec < 60 ? (sec + " 秒") : (sec / 60 + " 分钟"));
            }
            if (pss > 0) {
                sb.append(" · 内存 ").append(pss / 1024).append(" MB");
            }
            statusView.setText(sb.toString());
            statusView.setTextColor(Color.parseColor(ok));
        } else {
            if (!runningName.isEmpty() || runningAt > 0) {
                runningName = "";
                runningBundle = "";
                runningAt = 0L;
                refresh();
            }
            statusView.setText(runtimeLine());
            statusView.setTextColor(Color.parseColor(RuntimeProbe.isReady() ? ok : warn));
        }
    }

    private void stopRunning() {
        opLog("运行", "停止运行 " + (runningName.isEmpty() ? "" : runningName));
        killHostProcess();
        runningName = "";
        runningBundle = "";
        runningAt = 0L;
        Toast.makeText(this, "已停止运行", Toast.LENGTH_SHORT).show();
        refreshRunningLine();
        refresh();
    }

    /** 全局崩溃捕获：写进 files/logs，供导出日志时一并带走 */
    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                File dir = new File(getFilesDir(), "logs");
                if (!dir.exists()) {
                    dir.mkdirs();
                }
                String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                        .format(new java.util.Date());
                File f = new File(dir, "crash-" + stamp + ".txt");
                try (java.io.PrintWriter w = new java.io.PrintWriter(new java.io.FileWriter(f, true), true)) {
                    w.println("time=" + stamp);
                    w.println("thread=" + t.getName());
                    w.println("running=" + runningBundle + " / " + runningName);
                    e.printStackTrace(w);
                }
            } catch (Throwable ignored) {
            }
            if (prev != null) {
                prev.uncaughtException(t, e);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    /** 操作日志弹窗：本机最近记录，新→旧；可清空。仅本机，不联网。 */
    private void showOpLogDialog() {
        List<OpLog.Entry> all = OpLog.list(this);
        String msg;
        if (all.isEmpty()) {
            msg = "暂无操作记录。";
        } else {
            StringBuilder sb = new StringBuilder();
            for (OpLog.Entry e : all) {
                sb.append(e.timeLabel()).append("  [").append(e.tag).append("]  ").append(e.msg).append('\n');
            }
            msg = sb.toString().trim();
        }
        new AlertDialog.Builder(this)
                .setTitle("操作日志（本机最近 " + all.size() + " 条）")
                .setMessage(msg)
                .setNeutralButton("复制", (dlg, w) -> {
                    if (all.isEmpty()) {
                        Toast.makeText(this, "暂无操作记录可复制", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String body = "=== HAP 运行器操作日志 " + selfVersionName() + "(" + selfVersionCode()
                            + ") ===\n" + OpLog.toText(this);
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("操作日志", body));
                    Toast.makeText(this, "日志已复制到剪贴板", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("清空", (dlg, w) -> {
                    OpLog.clear(this);
                    opLog("设置", "清空操作日志");
                    showOpLogDialog();
                })
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 导出运行日志：设备信息 + 崩栈 + 应用列表 + logcat 片段，生成 txt 后分享 */
    private void exportLogs() {
        Toast.makeText(this, "正在收集日志…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                    .format(new java.util.Date());
            sb.append("=== HAP 运行器日志 ").append(stamp).append(" ===\n");
            sb.append("版本：").append(selfVersionName()).append(" (").append(selfVersionCode()).append(")\n");
            sb.append("设备：").append(android.os.Build.MANUFACTURER).append(' ')
              .append(android.os.Build.MODEL).append(" / Android ")
              .append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
            sb.append("运行时：").append(RuntimeProbe.isReady() ? "就绪" : "未就绪")
              .append(" / v").append(RuntimeManager.BUNDLED_VERSION).append('\n');
            sb.append("当前运行：").append(runningBundle.isEmpty() ? "无" : runningBundle + " · " + runningName).append('\n');
            ActivityManager.RunningAppProcessInfo p = hostProc();
            if (p != null) {
                sb.append(":host pid=").append(p.pid).append(" pss=").append(hostPssKb(p.pid)).append(" KB\n");
            }
            sb.append("\n=== 抽屉应用 ===\n");
            for (File f : store.list()) {
                if (f.getName().toLowerCase().endsWith(".tmp")) {
                    continue;
                }
                sb.append("- ").append(f.getName()).append("  ").append(f.length() / 1024).append(" KB\n");
            }
            sb.append("\n=== 最近操作记录 ===\n");
            sb.append(OpLog.toText(this));
            sb.append("\n=== 最近崩溃 ===\n");
            File logDir = new File(getFilesDir(), "logs");
            File[] crashes = logDir.listFiles((d, n) -> n.endsWith(".txt"));
            if (crashes != null && crashes.length > 0) {
                java.util.Arrays.sort(crashes, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                for (int i = 0; i < Math.min(3, crashes.length); i++) {
                    sb.append("--- ").append(crashes[i].getName()).append(" ---\n");
                    sb.append(readSmall(crashes[i], 32 * 1024)).append('\n');
                }
            } else {
                sb.append("（无）\n");
            }
            sb.append("\n=== logcat（最近 300 行，可能受系统权限限制） ===\n");
            sb.append(execLogcat());
            try {
                File outDir = new File(getExternalFilesDir(null), "logs");
                if (!outDir.exists()) {
                    outDir.mkdirs();
                }
                File out = new File(outDir, "haprunner-log-" + stamp + ".txt");
                try (java.io.FileWriter fw = new java.io.FileWriter(out)) {
                    fw.write(sb.toString());
                }
                ui.post(() -> shareFile(out));
            } catch (Throwable e) {
                ui.post(() -> Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "log-export").start();
    }

    private String readSmall(File f, int limit) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[Math.min(limit, (int) Math.min(f.length(), Integer.MAX_VALUE))];
            int n = in.read(buf);
            return new String(buf, 0, Math.max(n, 0), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "(读取失败：" + t.getMessage() + ")";
        }
    }

    private String execLogcat() {
        try {
            java.lang.Process p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-t", "300", "-v", "time"});
            StringBuilder sb = new StringBuilder();
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()))) {
                String line;
                int count = 0;
                while ((line = r.readLine()) != null && count < 300) {
                    sb.append(line).append('\n');
                    count++;
                }
            } finally {
                p.destroy();
            }
            return sb.length() == 0 ? "（logcat 无输出，通常因为 Android 10+ 不允许普通应用读取全量日志）\n" : sb.toString();
        } catch (Throwable t) {
            return "（logcat 不可用：" + t.getMessage() + "）\n";
        }
    }

    private void shareFile(File f) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_STREAM, ApkProvider.uriFor(f));
            send.putExtra(Intent.EXTRA_SUBJECT, "HAP 运行器日志");
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "导出运行日志"));
        } catch (Throwable t) {
            new AlertDialog.Builder(this).setTitle("日志已生成")
                    .setMessage(f.getAbsolutePath())
                    .setPositiveButton("知道了", null).show();
        }
    }

    // ------------------------------------------------------------- 设置 / 主题 / 关于

    private void applyThemePalette() {
        if (isDark(resolveTheme())) {
            bg = "#0d0d10"; card = "#1e1e24"; txt = "#ffffff"; sub = "#a3a3ab";
            // 深色模式状态色降饱和度，避免高饱和粉/绿/黄长时间阅读刺眼
            accent = "#c97a96"; warn = "#c9a25a"; ok = "#74bd85";
            pillBg = "#2a2a32"; pillFg = "#ffffff";
            bannerBg = "#2e2718"; bannerBorder = "#5c4d22"; bannerFg = "#d9bd7e";
            foundBg = "#19191f"; foundBorder = "#3a3a44";
            lineColor = "#2c2c34";
        } else {
            bg = "#f2f3f7"; card = "#ffffff"; txt = "#16171c"; sub = "#5b5d66";
            accent = "#c94f76"; warn = "#b97a00"; ok = "#2e9e4f";
            pillBg = "#e6e8ee"; pillFg = "#16171c";
            bannerBg = "#fff4dd"; bannerBorder = "#e8c46a"; bannerFg = "#7a5300";
            foundBg = "#f7f8fb"; foundBorder = "#c9ccd6";
            lineColor = "#e2e4ea";
        }
    }

    /** 主题取值：auto（跟随系统）/ light / dark */
    private String resolveTheme() {
        String t = getSharedPreferences(PREFS, MODE_PRIVATE).getString("theme", "auto");
        return "light".equals(t) || "dark".equals(t) ? t : "auto";
    }

    private boolean isDark(String theme) {
        if ("light".equals(theme)) return false;
        if ("dark".equals(theme)) return true;
        int mode = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return mode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private boolean isDarkTheme() {
        return isDark(resolveTheme());
    }

    private String themeLabel() {
        String t = resolveTheme();
        if ("light".equals(t)) return "浅色";
        if ("dark".equals(t)) return "深色";
        return "跟随系统（当前" + (isDarkTheme() ? "深色" : "浅色") + "）";
    }

    private void toggleTheme() {
        String cur = resolveTheme();
        String next = "auto".equals(cur) ? "light" : ("light".equals(cur) ? "dark" : "auto");
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("theme", next).apply();
        opLog("设置", "切换明暗模式：" + next);
        if (settingsDialog != null) { settingsDialog.dismiss(); settingsDialog = null; }
        recreate();
    }

    private void showSettings() {
        List<String> cached = RuntimeManager.cachedVersions();
        String rt = "运行时 " + RuntimeManager.BUNDLED_VERSION
                + " · 缓存：" + (cached.isEmpty() ? "无" : String.join("、", cached))
                + " · 源：" + (RuntimeManager.getRepoBase().isEmpty() ? "未配置" : "已填写");

        if (settingsDialog != null) { settingsDialog.dismiss(); settingsDialog = null; }
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(6));
        scroll.addView(box, new ViewGroup.LayoutParams(-1, -2));
        box.addView(text(rt, 12, sub, false));

        LinearLayout themeRow = settingsRow("明暗模式", themeLabel());
        bindSettingsRow(themeRow, this::toggleTheme);
        box.addView(themeRow);

        LinearLayout updateRow = settingsRow("应用更新", UpdateChecker.localName(this)
                + " (" + UpdateChecker.localCode(this) + ")");
        bindSettingsRow(updateRow, () -> {
            if (settingsDialog != null) { settingsDialog.dismiss(); settingsDialog = null; }
            showUpdateDialog();
        });
        box.addView(updateRow);

        LinearLayout repoRow = settingsRow("下载源地址");
        bindSettingsRow(repoRow, this::editRepoBase);
        box.addView(repoRow);

        LinearLayout verdictRow = settingsRow("判定码说明");
        bindSettingsRow(verdictRow, this::showVerdictHelp);
        box.addView(verdictRow);

        LinearLayout healthRow = settingsRow("引擎健康自检");
        bindSettingsRow(healthRow, this::showHealthCheck);
        box.addView(healthRow);

        LinearLayout noticeRow = settingsRow("更新公告");
        bindSettingsRow(noticeRow, () -> showUpdateNotice(true));
        box.addView(noticeRow);

        LinearLayout aboutRow = settingsRow("关于本运行器");
        bindSettingsRow(aboutRow, this::showAbout);
        box.addView(aboutRow);

        LinearLayout privacyRow = settingsRow("隐私与权限说明");
        bindSettingsRow(privacyRow, this::showPrivacy);
        box.addView(privacyRow);

        settingsDialog = new AlertDialog.Builder(this)
                .setTitle("设置")
                .setView(scroll)
                .setPositiveButton("关闭", null).show();
        settingsDialog.setOnDismissListener(d -> { if (settingsDialog == d) settingsDialog = null; });
    }

    /** 标准设置列表项：左侧标题（+可选副标题），右侧箭头，细分割线分隔，不再用大块圆角按钮 */
    private LinearLayout settingsRow(String label) {
        return settingsRow(label, null);
    }

    private LinearLayout settingsRow(String label, String subLabel) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(14), dp(4), dp(14));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.addView(text(label, 15, txt, false));
        if (subLabel != null && !subLabel.isEmpty()) {
            TextView st = text(subLabel, 11, sub, false);
            st.setPadding(0, dp(2), 0, 0);
            textCol.addView(st);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView arrow = text("›", 20, sub, false);
        arrow.setPadding(dp(8), 0, dp(4), 0);
        row.addView(arrow);

        // 底部分割线
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor(lineColor));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, dp(1));
        row.setTag("row");
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.addView(row);
        wrapper.addView(divider, dlp);
        wrapper.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return wrapper;
    }

    /** 给设置行的可点击内层挂监听（wrapper 内第一个子 View） */
    private void bindSettingsRow(LinearLayout wrapper, Runnable action) {
        View row = wrapper.getChildAt(0);
        row.setOnClickListener(v -> action.run());
    }

    private void editRepoBase() {
        final EditText input = new EditText(this);
        input.setText(RuntimeManager.getRepoBase());
        input.setHint("https://example.com/runtime-repo");
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        new AlertDialog.Builder(this)
                .setTitle("下载源地址")
                .setView(input)
                .setMessage("约定产物：<地址>/runtimes/<版本>.zip")
                .setPositiveButton("保存", (d, w) -> {
                    String base = input.getText().toString().trim();
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("repo_base", base).apply();
                    RuntimeManager.setRepoBase(base);
                    Toast.makeText(this, "下载源已保存", Toast.LENGTH_SHORT).show();
                    showSettings();
                })
                .setNegativeButton("取消", null).show();
    }

    // ------------------------------------------------------------- 应用自更新

    private void showUpdateDialog() {
        opLog("更新", "检查应用更新");
        if (updateDialog != null) { updateDialog.dismiss(); updateDialog = null; }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(12), dp(18), dp(6));

        box.addView(text("当前版本 " + UpdateChecker.localName(this)
                + "  (" + UpdateChecker.localCode(this) + ")", 16, txt, true));

        updateStatus = text("点「检查更新」并行检查 "
                + UpdateChecker.sources(this).size() + " 个源，只有这个功能会联网", 12, sub, false);
        updateStatus.setPadding(0, dp(10), 0, dp(10));
        box.addView(updateStatus);

        updateBar = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        updateBar.setMax(100);
        updateBar.setVisibility(View.GONE);
        try {
            updateBar.setProgressTintList(
                    android.content.res.ColorStateList.valueOf(Color.parseColor(accent)));
            updateBar.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(Color.parseColor(pillBg)));
        } catch (Throwable ignored) {
        }
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(6));
        blp.bottomMargin = dp(10);
        box.addView(updateBar, blp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        updateAction = pill("检查更新", accent);
        updateAction.setPadding(dp(20), dp(10), dp(20), dp(10));
        updateAction.setOnClickListener(v -> onUpdateAction());
        actions.addView(updateAction, new LinearLayout.LayoutParams(-2, -2));

        TextView src = pill("换源", pillBg);
        src.setPadding(dp(14), dp(10), dp(14), dp(10));
        src.setOnClickListener(v -> editUpdateSource());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = dp(10);
        actions.addView(src, slp);
        box.addView(actions);

        String custom = UpdateChecker.getCustomSource(this);
        TextView hint = text("源：" + (custom.isEmpty()
                ? "自建服务器 / GitHub / Gitee / 局域网（共 "
                + UpdateChecker.sources(this).size() + " 个，可换源）" : custom), 10, sub, false);
        hint.setPadding(0, dp(8), 0, 0);
        box.addView(hint);

        updateStage = 0;
        updatePending = null;
        installPendingApk = null;

        updateDialog = new AlertDialog.Builder(this)
                .setView(box)
                .setPositiveButton("关闭", null)
                .show();
        updateDialog.setOnDismissListener(d -> { if (updateDialog == d) updateDialog = null; });
    }

    private void onUpdateAction() {
        if (updateStage == 1) return;
        if (updateStage == 3) {
            updateCancel.set(true);
            updateAction.setEnabled(false);
            updateAction.setText("正在停止…");
            return;
        }
        if (updateStage == 2) { startUpdateDownload(); return; }
        if (updateStage == 4) {
            if (installPendingApk == null) { startUpdateCheck(); return; }
            boolean ok = UpdateChecker.install(this, installPendingApk);
            if (!ok) {
                updateStatus.setText("缺少「安装未知应用」权限，已打开设置页；授权后回来再点「安装」");
            }
            return;
        }
        startUpdateCheck();
    }

    private void startUpdateCheck() {
        if (updateStage == 1 || updateStage == 3) return;
        updateStage = 1;
        updateAction.setEnabled(false);
        updateAction.setText("检查中…");
        int n = UpdateChecker.sources(this).size();
        updateStatus.setText("并行检查 " + n + " 个源（整体最多等 9 秒）…");

        final List<String> tried = new ArrayList<>();
        final StringBuilder log = new StringBuilder();
        final java.util.concurrent.atomic.AtomicBoolean done =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final long t0 = System.currentTimeMillis();
        new Thread(() -> {
            final UpdateChecker.Info info = UpdateChecker.fetch(MainActivity.this, tried,
                    (label, note, cost) -> ui.post(() -> {
                        if (updateDialog == null || done.get()) return;
                        if (log.length() > 0) log.append('\n');
                        log.append("· ").append(label).append(' ').append(note)
                                .append("  (").append(cost).append("ms)");
                        updateStatus.setText(log.toString());
                    }));
            ui.post(() -> {
                if (updateDialog == null) return;
                done.set(true);
                updateAction.setEnabled(true);
                long ms = System.currentTimeMillis() - t0;
                String detail = log.length() == 0 ? "" : "\n检查明细：\n" + log;
                if (info != null && info.timedOut > 0) detail += "\n· 另有 " + info.timedOut + " 个源超时未回";
                detail += "\n耗时 " + ms + "ms";
                if (info == null) {
                    updateStage = 0;
                    updateAction.setText("重新检查");
                    updateStatus.setText("所有源都没取到清单，也没找到上次成功的记录。可在「换源」里填自己的地址。"
                            + detail);
                    return;
                }
                long local = UpdateChecker.localCode(MainActivity.this);
                if (info.code <= local) {
                    updateStage = 0;
                    updateAction.setText("已是最新");
                    updateStatus.setText("远端 " + info.describe() + "，不比当前 " + local
                            + " 新。\n源：" + info.source
                            + (info.fromCache ? "\n（网络不通，显示上次检查结果）" : "")
                            + detail);
                    return;
                }
                updatePending = info;
                updateStage = 2;
                updateAction.setText("下载并安装");
                updateStatus.setText("发现新版本 " + info.describe()
                        + (info.size > 0 ? "  ·  " + (info.size / 1024 / 1024) + " MB" : "")
                        + (info.fromCache ? "\n（网络不通，以下载地址为上次记录，可能需要重试）" : "")
                        + "\n" + (info.notes == null || info.notes.isEmpty() ? info.url : info.notes)
                        + detail);
            });
        }, "update-check").start();
    }

    private void startUpdateDownload() {
        if (updatePending == null) return;
        updateStage = 3;
        updateCancel.set(false);
        updateAction.setEnabled(true);
        updateAction.setText("取消");
        updateBar.setVisibility(View.VISIBLE);
        updateBar.setProgress(0);
        updateStatus.setText("准备下载 …");

        new Thread(() -> {
            try {
                final File apk = UpdateChecker.download(MainActivity.this, updatePending,
                        new UpdateChecker.Progress() {
                            @Override
                            public void onProgress(int percent, long done, long total) {
                                ui.post(() -> {
                                    if (percent >= 0) updateBar.setProgress(percent);
                                    updateStatus.setText("下载中 "
                                            + (percent >= 0 ? percent + "%  " : "")
                                            + (done / 1024 / 1024) + " MB"
                                            + (total > 0 ? " / " + (total / 1024 / 1024) + " MB" : ""));
                                });
                            }

                            @Override
                            public void onText(String t) {
                                ui.post(() -> updateStatus.setText(t));
                            }
                        },
                        () -> updateCancel.get());
                ui.post(() -> {
                    updateStage = 4;
                    installPendingApk = apk;
                    updateAction.setEnabled(true);
                    updateAction.setText("安装");
                    updateBar.setProgress(100);
                    updateStatus.setText("已下载并校验通过：" + apk.getName()
                            + "\n点「安装」交给系统安装器");
                });
            } catch (Exception e) {
                ui.post(() -> {
                    boolean cancelled = updateCancel.get();
                    updateStage = cancelled ? 2 : 0;
                    updateAction.setEnabled(true);
                    updateAction.setText(cancelled ? "继续下载" : "重新检查");
                    updateStatus.setText(cancelled
                            ? "已取消，已下载的部分保留，可续传"
                            : "下载失败：" + e.getMessage());
                });
            }
        }, "update-download").start();
    }

    private void editUpdateSource() {
        final EditText input = new EditText(this);
        input.setText(UpdateChecker.getCustomSource(this));
        input.setHint("https://gitee.com/<用户>/<仓库>/raw/master/latest.json");
        input.setPadding(dp(16), dp(10), dp(16), dp(10));
        new AlertDialog.Builder(this)
                .setTitle("自定义更新源")
                .setMessage("留空则只用内置 Gitee 源。填任意返回清单 JSON 的地址都可以，局域网 HTTP 也行。")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    UpdateChecker.setCustomSource(this, input.getText().toString());
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                    if (updateStatus != null) updateStatus.setText("源已更新，点「检查更新」试试");
                })
                .setNeutralButton("测试该源", (d, w) -> {
                    String u = input.getText().toString().trim();
                    if (u.isEmpty()) u = UpdateChecker.BUILTIN_SOURCES[0];
                    final String url = u;
                    Toast.makeText(this, "正在测试 " + url, Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        String msg;
                        long t0 = System.currentTimeMillis();
                        try {
                            UpdateChecker.Info i = UpdateChecker.fetchOne(url);
                            msg = (i == null ? "能连通，但清单里没有可用版本" : "可用：" + i.describe());
                        } catch (Throwable e) {
                            msg = "失败：" + e;
                        }
                        msg = msg + "（" + (System.currentTimeMillis() - t0) + "ms）";
                        final String out = msg;
                        ui.post(() -> {
                            if (updateStatus != null) updateStatus.setText("测试 " + url + "\n" + out);
                            Toast.makeText(this, out, Toast.LENGTH_LONG).show();
                        });
                    }, "update-test").start();
                })
                .setNegativeButton("取消", null).show();
    }

    /** 最小隐私与权限说明：本应用读什么、不做什么、怎么删 */
    private void showPrivacy() {
        String body = "读取什么\n"
                + "· 你手动选择或扫描到的 .hap 文件（应用会复制一份到自己目录再解析运行）\n"
                + "· 应用自己的解包缓存与日志目录\n"
                + "· 运行中的应用的进程信息（PID、PSS 内存、运行时长），仅用于首页状态显示\n\n"
                + "不做什么\n"
                + "· 本应用不上传任何文件，也不收集使用统计\n"
                + "· 运行起来的应用如果自己联网，那是它自己的行为，与本运行器无关\n\n"
                + "日志\n"
                + "· 崩溃、运行与操作记录只写在本机（files/logs、files/oplog.json、外部私有目录 logs）\n"
                + "· 只有你主动点「导出运行日志」时，才会通过系统分享面板交给你选择的应用\n\n"
                + "权限说明\n"
                + "· 存储读取：扫描和读取 .hap（Android 11+ 扫整机还需「所有文件访问权限」，可随时在系统设置撤销）\n"
                + "· 前台服务与唤醒：运行 .hap 期间保持宿主进程存活\n\n"
                + "怎么删\n"
                + "· 单个包：卡片 ⋮ → 删除，会同时删掉它的解包缓存\n"
                + "· 全部数据：系统设置 → 应用 → HAP 运行器 → 清除数据";
        new AlertDialog.Builder(this).setTitle("隐私与权限说明").setMessage(body)
                .setPositiveButton("知道了", null).show();
    }

    /** 判定码自查说明：等级/人话/建议均取自 Verdict 单一真相源，UI 不另写文案 */
    /** 引擎健康自检结果项：通过 / 缺失 / 未知 三态，配色与说明一并带出 */
    private static final class HealthItem {
        final String name;
        final String state; // ok / warn / fail
        final String note;

        HealthItem(String name, String state, String note) {
            this.name = name;
            this.state = state;
            this.note = note;
        }
    }

    /** 引擎健康自检：逐项探测引擎 .so / 适配层 / 宿主 Activity / 框架资源 / 内置运行时版本 */
    private void showHealthCheck() {
        List<HealthItem> items = new ArrayList<>();

        boolean engine = RuntimeProbe.hasEngine();
        items.add(new HealthItem("渲染引擎原生库", engine ? "ok" : "fail",
                engine ? "libarkui_android.so 已加载" : "引擎 .so 缺失或加载失败，无法渲染页面"));

        boolean adapter = RuntimeProbe.hasAdapter();
        items.add(new HealthItem("Java 适配层（adapter.jar）", adapter ? "ok" : "fail",
                adapter ? "StageApplication / StageActivity 类已编入" : "适配层类缺失，无法挂载 Ability"));

        boolean host = RuntimeProbe.hasHost();
        items.add(new HealthItem("宿主页面 Activity", host ? "ok" : "fail",
                host ? "HapHostActivity 可挂载" : "宿主 Activity 类缺失，无法拉起页面"));

        String resState;
        boolean res = systemresPresent();
        if (res) {
            resState = "ok";
        } else {
            resState = "fail";
        }
        items.add(new HealthItem("框架资源 systemres", resState,
                res ? "ArkUI 框架资源已就位" : "框架资源目录缺失或为空，页面可能缺样式"));

        boolean runtime = RuntimeManager.isAvailable(RuntimeManager.BUNDLED_VERSION);
        items.add(new HealthItem("内置运行时版本", runtime ? "ok" : "warn",
                runtime ? "内置版本 " + RuntimeManager.BUNDLED_VERSION + " 可用"
                        : "内置运行时版本未就绪，新编译的 HAP 可能需联网下载对应运行时"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        for (HealthItem it : items) {
            box.addView(healthRow(it));
            box.addView(space(8));
        }

        StringBuilder report = new StringBuilder();
        report.append("HAP 运行器 自检报告\n");
        report.append("版本：").append(selfVersionName()).append(" (").append(selfVersionCode()).append(")\n");
        report.append("时间：").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                java.util.Locale.US).format(new java.util.Date())).append("\n\n");
        for (HealthItem it : items) {
            String mark = "ok".equals(it.state) ? "[通过]" : ("warn".equals(it.state) ? "[注意]" : "[缺失]");
            report.append(mark).append(" ").append(it.name).append(" — ").append(it.note).append("\n");
        }

        ScrollView sv = new ScrollView(this);
        sv.addView(box, new ViewGroup.LayoutParams(-1, -2));
        new AlertDialog.Builder(this).setTitle("引擎健康自检")
                .setView(sv)
                .setPositiveButton("复制自检报告", (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("HAP 自检报告", report.toString()));
                    Toast.makeText(this, "自检报告已复制", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 自检单行：三色状态点 + 名称 + 一句解释 */
    private LinearLayout healthRow(HealthItem it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        String color;
        if ("ok".equals(it.state)) {
            color = ok;
        } else if ("warn".equals(it.state)) {
            color = warn;
        } else {
            color = "#c94f4f";
        }
        dg.setColor(Color.parseColor(color));
        dot.setBackground(dg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
        dlp.rightMargin = dp(10);
        row.addView(dot, dlp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(it.name, 14, txt, true));
        col.addView(text(it.note, 12, sub, false));
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        return row;
    }

    /** 框架资源 systemres 是否随包就位（assets/arkui-x/systemres 非空） */
    private boolean systemresPresent() {
        try {
            String[] kids = getAssets().list("arkui-x/systemres");
            return kids != null && kids.length > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private void showVerdictHelp() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(10));
        scroll.addView(box, new ViewGroup.LayoutParams(-1, -2));

        box.addView(text("每个 HAP 都会得到一个判定码。按结论分组，点条目展开详细建议。", 12, sub, false));
        box.addView(space(10));

        // 分组：通过 / 仅可查看 / 明确不支持 / 待验证
        String[][] groups = {
                {Verdict.LEVEL_RUNNABLE, "通过"},
                {Verdict.LEVEL_VIEW_ONLY, "仅可查看/解包"},
                {Verdict.LEVEL_UNSUPPORTED, "明确不支持"},
                {Verdict.LEVEL_UNKNOWN, "待验证"}
        };
        for (String[] g : groups) {
            List<Verdict> items = new ArrayList<>();
            for (String code : Verdict.ALL_CODES) {
                Verdict v = Verdict.byCode(code, null);
                if (g[0].equals(v.level)) {
                    items.add(v);
                }
            }
            if (items.isEmpty()) {
                continue;
            }
            TextView groupTitle = text(g[1] + "（" + items.size() + "）", 13, levelHex(g[0]), true);
            groupTitle.setPadding(0, dp(12), 0, dp(6));
            box.addView(groupTitle);
            for (Verdict v : items) {
                box.addView(verdictAccordion(v));
            }
        }

        new AlertDialog.Builder(this)
                .setTitle("判定码说明")
                .setView(scroll)
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 判定码折叠条目：默认只显示状态码 + 一句话，点击展开详细说明与建议 */
    private LinearLayout verdictAccordion(Verdict v) {
        LinearLayout cardView = new LinearLayout(this);
        cardView.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(card));
        bg.setCornerRadius(dp(12));
        cardView.setBackground(bg);
        cardView.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView codeTv = text(v.code, 13, txt, true);
        codeTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        head.addView(codeTv);
        TextView levelTv = text("  · " + v.level, 11, levelHex(v.level), false);
        head.addView(levelTv);
        TextView arrow = text("  ▸", 13, sub, false);
        head.addView(arrow);
        head.setOnClickListener(null);
        cardView.addView(head);

        TextView summary = text(v.summary, 13, txt, false);
        summary.setPadding(0, dp(6), 0, 0);
        cardView.addView(summary);

        // 详细区默认隐藏
        LinearLayout detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setVisibility(View.GONE);
        detail.addView(space(6));
        detail.addView(text("这意味着什么：" + v.detail, 12, sub, false));
        detail.addView(space(4));
        detail.addView(text("你该怎么办：" + v.advice, 12, sub, false));
        cardView.addView(detail);

        head.setOnClickListener(x -> {
            boolean open = detail.getVisibility() != View.VISIBLE;
            detail.setVisibility(open ? View.VISIBLE : View.GONE);
            arrow.setText(open ? "  ▾" : "  ▸");
        });

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(8);
        cardView.setLayoutParams(cp);
        return cardView;
    }

    private String levelHex(String level) {
        if (Verdict.LEVEL_RUNNABLE.equals(level)) return ok;
        if (Verdict.LEVEL_VIEW_ONLY.equals(level)) return warn;
        if (Verdict.LEVEL_UNKNOWN.equals(level)) return sub;
        return accent;
    }

    private View space(int dp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(dp)));
        return v;
    }

    private void showAbout() {
        List<String> cached = RuntimeManager.cachedVersions();
        String rt = "运行时信息：内置版本 " + RuntimeManager.BUNDLED_VERSION
                + "；已下载缓存：" + (cached.isEmpty() ? "无" : String.join("、", cached))
                + "；下载源：" + (RuntimeManager.getRepoBase().isEmpty() ? "未配置（可在设置中填写）" : RuntimeManager.getRepoBase())
                + "。运行时按 HAP 编译版本按需下载，同版本复用缓存。\n\n";
        String about = "出品工作室：云客工作室（个人学习项目，非商业发布）\n\n"
                + rt
                + "应用类型：Android 侧通用 HarmonyOS（.hap）运行器 / 宿主，负责选择、扫描、解析、解包，"
                + "并经 ArkUI-X 运行时渲染 ArkTS 页面；不专属于任何单个应用。\n\n"
                + "关联项目：heimayun-music-self（示例 HarmonyOS 音乐应用）；blackmusic（本地内置客户端）；"
                + "housemusic（配套数据版本仓）。\n\n"
                + "构建方：本机命令行工具链 Android SDK 35 / JDK 21 / aapt2 / d8 / apksigner；"
                + "宿主包名 com.haprunner，版本 " + selfVersionName() + "（versionCode " + selfVersionCode() + "），单 arm64-v8a。\n\n"
                + "开源借鉴：ArkUI-X 跨平台框架与 OpenHarmony 系统组件（开放原子开源项目，Apache-2.0 协议）、"
                + "方舟 Panda 字节码虚拟机及官方示例工程；选择 / 扫描 / 解析 / 解包 / 隔离 / 判定等壳层代码为本项目自研。\n\n"
                + "反馈问题时请附上：应用版本号、HAP 判定码（见「判定码说明」）、导出的运行日志，"
                + "以及设备型号与系统版本，便于定位。\n\n"
                + "说明：本项目为个人学习用途，与 HarmonyOS / OpenHarmony 官方无关；运行时与引擎版权归原项目所有。";

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(10));

        box.addView(text(about, 12, txt, false));
        box.addView(space(12));

        // 官网链接行：长 URL 省略号截断，点击跳转，旁附复制按钮
        box.addView(text("官网", 12, sub, false));
        LinearLayout linkRow = new LinearLayout(this);
        linkRow.setOrientation(LinearLayout.HORIZONTAL);
        linkRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView siteLink = singleLine(text(SITE_URL, 13, accent, true));
        siteLink.setOnClickListener(v -> openOfficialSite());
        linkRow.addView(siteLink, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView copyLink = pill("复制链接", pillBg, txt);
        copyLink.setOnClickListener(v -> {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("官网", SITE_URL));
            Toast.makeText(this, "链接已复制", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.leftMargin = dp(10);
        linkRow.addView(copyLink, clp);
        box.addView(linkRow);

        box.addView(space(8));
        // 来源仓库链接
        box.addView(text("来源仓库", 12, sub, false));
        TextView repoLink = singleLine(text(REPO_URL, 13, accent, true));
        repoLink.setOnClickListener(v -> openUrl(REPO_URL));
        box.addView(repoLink);

        scroll.addView(box, new ViewGroup.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("关于")
                .setView(scroll)
                .setNegativeButton("访问官网", (d, w) -> openOfficialSite())
                .setPositiveButton("关闭", null)
                .show();
    }

    static final String REPO_URL = "https://github.com/180lisilence/hap-runner-HarmonyOS";

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "没有可打开链接的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 官网地址：自建 8083 站点，与更新收件箱同一台服务器 */
    static final String SITE_URL = "http://206.187.214.190:8083/site/";

    private String selfVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "未知";
        }
    }

    @SuppressWarnings("deprecation")
    private int selfVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /** 用系统浏览器打开官网；没有浏览器时把地址直接显示出来，避免点了没反应 */
    private void openOfficialSite() {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(SITE_URL));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            new AlertDialog.Builder(this)
                    .setTitle("未找到浏览器")
                    .setMessage(SITE_URL)
                    .setPositiveButton("知道了", null)
                    .show();
        }
    }

    /** 后台下载所选 HAP 所需版本的运行时；成功后刷新列表并自动重试拉起 */
    private void downloadRuntime(HapPackage pkg) {
        final String ver = pkg.requiredRuntimeVersion();
        Toast.makeText(this, "开始下载运行时 v" + ver + "…", Toast.LENGTH_SHORT).show();
        RuntimeManager.download(ver, new RuntimeManager.Callback() {
            @Override
            public void onProgress(int pct) {
                Log.i(LOG, "runtime download " + ver + " progress " + pct + "%");
            }

            @Override
            public void onSuccess(String v) {
                ui.post(() -> {
                    Toast.makeText(MainActivity.this, "运行时 v" + v + " 已就绪", Toast.LENGTH_SHORT).show();
                    refresh();
                    tryRun(pkg);
                });
            }

            @Override
            public void onFailure(String v, String err) {
                ui.post(() -> Toast.makeText(MainActivity.this, "运行时下载失败：" + err,
                        Toast.LENGTH_LONG).show());
            }
        });
    }

    private void openPicker() {
        opLog("导入", "打开文件选择器");
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/octet-stream", "application/zip", "application/x-zip-compressed", "*/*"});
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的文件选择器：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_TREE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(tree,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                scanner.addTree(tree);
                Toast.makeText(this, "已授权目录，开始扫描", Toast.LENGTH_SHORT).show();
                startScan();
            }
            return;
        }
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        final Uri u = uri;
        Toast.makeText(this, "正在导入…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File local = store.importUri(u);
                HapPackage pkg = HapPackage.parse(local);
                File unpacked = unpack(pkg);
                Log.i(LOG, "imported " + local.getName() + " bundle=" + pkg.bundleName
                        + " module=" + pkg.moduleName + " ability=" + pkg.primaryAbility()
                        + " minApi=" + pkg.minApi + " abc=" + pkg.abcInfo
                        + " unpacked=" + (unpacked != null ? unpacked.getAbsolutePath() : "null"));
                ui.post(() -> {
                    opLog("导入", "选择文件导入 " + local.getName() + " · " + pkg.bundleName);
                    Toast.makeText(this, "已加入列表", Toast.LENGTH_SHORT).show();
                    refresh();
                });
            } catch (Exception e) {
                Log.e(LOG, "import failed", e);
                opLog("导入", "选择文件导入失败：" + e.getMessage());
                ui.post(() -> Toast.makeText(this, "导入失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    // ------------------------------------------------------------------ UI

    private void buildDeviceCard(LinearLayout root) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(card));
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(14);
        root.addView(box, lp);

        box.addView(text("本机", 13, sub, false));
        box.addView(text(android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + "  ·  Android " + android.os.Build.VERSION.RELEASE, 12, txt, false));
    }

    /** 存储与缓存：抽屉包体积、解包缓存体积，一键清缓存 */
    private void buildStorageCard(LinearLayout root) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(card));
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(14);
        root.addView(box, lp);

        TextView title = text("存储与缓存", 13, sub, false);
        box.addView(title);
        final TextView line = text("统计中…", 12, txt, false);
        line.setPadding(0, dp(4), 0, dp(8));
        box.addView(line);
        TextView clean = pill("清理解包缓存", pillBg, pillFg);
        clean.setGravity(Gravity.CENTER);
        clean.setOnClickListener(v -> cleanCache());
        box.addView(clean, new LinearLayout.LayoutParams(-1, -2));

        new Thread(() -> {
            long haps = 0;
            int count = 0;
            for (File f : store.list()) {
                if (f.getName().toLowerCase().endsWith(".tmp")) {
                    continue;
                }
                haps += f.length();
                count++;
            }
            long cache = dirSize(extRoot());
            final String s = "抽屉 " + count + " 个包 · " + mb(haps)
                    + "\n解包缓存 " + mb(cache);
            ui.post(() -> {
                if (!isFinishing()) {
                    line.setText(s);
                }
            });
        }, "storage-stat").start();
    }

    /** 解包缓存根目录：files/arkui-x/ext，每个包一个 key 子目录 */
    private File extRoot() {
        return new File(new File(getFilesDir(), EnginePaths.ROOT), EnginePaths.EXT);
    }

    private void cleanCache() {
        new AlertDialog.Builder(this)
                .setTitle("清理解包缓存")
                .setMessage("只删解包出来的临时目录，抽屉里的 .hap 原包不受影响；下次运行会自动重新解包。")
                .setPositiveButton("清理", (d, w) -> new Thread(() -> {
                    File root = extRoot();
                    long before = dirSize(root);
                    File[] kids = root.listFiles();
                    if (kids != null) {
                        for (File f : kids) {
                            try {
                                deleteTree(f);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    final long freed = before - dirSize(root);
                    opLog("缓存", "清理解包缓存，释放 " + mb(freed));
                    ui.post(() -> {
                        if (isFinishing()) {
                            return;
                        }
                        Toast.makeText(this, "已释放 " + mb(freed), Toast.LENGTH_SHORT).show();
                        recreate();
                    });
                }, "cache-clean").start())
                .setNegativeButton("取消", null)
                .show();
    }

    private long dirSize(File dir) {
        if (dir == null || !dir.exists()) {
            return 0L;
        }
        if (dir.isFile()) {
            return dir.length();
        }
        long total = 0L;
        File[] kids = dir.listFiles();
        if (kids == null) {
            return 0L;
        }
        for (File k : kids) {
            total += dirSize(k);
        }
        return total;
    }

    private String mb(long bytes) {
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private void refresh() {
        if (listBox == null || isFinishing()) {
            return;
        }
        if (!refreshing.compareAndSet(false, true)) {
            dirty = true;
            return;
        }
        List<File> files = new ArrayList<>();
        try {
            for (File f : store.list()) {
                // 半成品永不入列表：下载器在 files/tmp 里拼包，rename 成功才进抽屉
                if (f.getName().toLowerCase().endsWith(".tmp")) {
                    continue;
                }
                files.add(f);
            }
        } catch (Throwable t) {
            Log.e(LOG, "store.list failed", t);
            listBox.removeAllViews();
            LinearLayout err = card();
            err.setPadding(dp(18), dp(20), dp(18), dp(20));
            err.addView(text("读取应用目录失败", 15, txt, true));
            err.addView(text(t.getClass().getSimpleName() + "：" + t.getMessage() + "（点这里重试）", 12, sub, false));
            err.setOnClickListener(v -> refresh());
            listBox.addView(err);
            refreshing.set(false);
            return;
        }
        listBox.removeAllViews();
        if (files.isEmpty()) {
            LinearLayout empty = card();
            empty.setPadding(dp(18), dp(26), dp(18), dp(26));
            empty.addView(text("还没有应用", 18, txt, true));
            empty.addView(text(Build.VERSION.SDK_INT >= 30 && !HapScanner.canScanAll(this)
                    ? "点右下角「＋ 导入应用」选一个 .hap；想自动扫描整机，先点上方「去授权」授予所有文件访问权限"
                    : "点右下角「＋ 导入应用」选择一个 .hap；或用右上角 ⋮ 里的「扫描本机」自动导入",
                    12, sub, false));
            listBox.addView(empty);
            currentPkg = null;
            renderCurrent();
            refreshing.set(false);
            return;
        }
        listBox.addView(text("读取中…", 12, sub, false));

        new Thread(() -> {
            List<HapPackage> list = new ArrayList<>();
            Set<String> keepKeys = new HashSet<>();
            for (File f : files) {
                try {
                    HapPackage pkg = parseCached(f);
                    list.add(pkg);
                    keepKeys.add(pkg.storageKey());
                } catch (Throwable ignored) {
                }
            }
            // 当前版本 = 预检通过的里面 versionCode 最大的那份；同版本取最后写入的。
            // 预检不过的包仍在列表里可见（灰色），但不参与"当前版本"竞争。
            HapPackage best = null;
            for (HapPackage p : list) {
                if (!p.computeVerdict().isRunnable()) {
                    continue;
                }
                if (best == null
                        || p.versionCode > best.versionCode
                        || (p.versionCode == best.versionCode
                            && p.file.lastModified() > best.file.lastModified())) {
                    best = p;
                }
            }
            final HapPackage bestFinal = best;
            ui.post(() -> {
                if (isFinishing() || listBox == null) {
                    refreshing.set(false);
                    return;
                }
                try {
                    renderList(list, bestFinal);
                    pruneExtDirs(keepKeys);
                    meta.prune(keepKeys);
                    FingerprintLedger.prune(this, keepKeys);
                } catch (Throwable t) {
                    // 真机出现过「导入成功但列表空白」：单点异常不能把整块列表吞掉
                    Log.e(LOG, "renderList failed: " + list.size(), t);
                    listBox.removeAllViews();
                    LinearLayout err = card();
                    err.setPadding(dp(18), dp(20), dp(18), dp(20));
                    err.addView(text("应用列表渲染失败", 15, txt, true));
                    err.addView(text(t.getClass().getSimpleName() + "：" + t.getMessage()
                            + "（已导入 " + list.size() + " 个包，点这里重试）", 12, sub, false));
                    err.setOnClickListener(v -> refresh());
                    listBox.addView(err);
                } finally {
                    refreshing.set(false);
                    if (dirty) {
                        dirty = false;
                        refresh();
                    }
                }
            });
        }).start();
    }

    /** 本次渲染时 :host 进程是否存活，用于卡片"运行中"标记 */
    private boolean hostAlive = false;

    private void renderList(List<HapPackage> list, HapPackage best) {
        listBox.removeAllViews();
        currentPkg = best;
        hostAlive = hostProc() != null;
        List<HapPackage> others = new ArrayList<>();
        for (HapPackage p : list) {
            if (best != null && p.file != null && best.file != null
                    && p.file.getAbsolutePath().equals(best.file.getAbsolutePath())) {
                continue;
            }
            others.add(p);
        }
        others.sort(new java.util.Comparator<HapPackage>() {
            @Override
            public int compare(HapPackage a, HapPackage b) {
                if ("name".equals(sortMode)) {
                    String na = a.name == null ? "" : a.name.toLowerCase();
                    String nb = b.name == null ? "" : b.name.toLowerCase();
                    return na.compareTo(nb);
                }
                if ("size".equals(sortMode)) {
                    return Long.compare(b.size, a.size);
                }
                if ("time".equals(sortMode)) {
                    return Long.compare(b.file.lastModified(), a.file.lastModified());
                }
                if ("recent".equals(sortMode)) {
                    long ra = meta.lastRunAt(a.storageKey());
                    long rb = meta.lastRunAt(b.storageKey());
                    if (ra == 0 && rb == 0) {
                        return Long.compare(b.file.lastModified(), a.file.lastModified());
                    }
                    if (ra == 0) {
                        return 1;
                    }
                    if (rb == 0) {
                        return -1;
                    }
                    return Long.compare(rb, ra);
                }
                int c = Integer.compare(b.versionCode, a.versionCode);
                if (c != 0) {
                    return c;
                }
                return Long.compare(b.file.lastModified(), a.file.lastModified());
            }
        });
        // 分类与搜索都要过筛：只判 filter.length()>0 会让「可运行/异常」chip 变成摆设
        if (filter.length() > 0 || !"all".equals(category)) {
            List<HapPackage> hit = new ArrayList<>();
            for (HapPackage p : others) {
                if (matches(p)) {
                    hit.add(p);
                }
            }
            others = hit;
            if (best != null && !matches(best)) {
                best = null;
            }
        }
        if (best != null) {
            try {
                listBox.addView(row(best, best.computeVerdict(), true));
            } catch (Throwable t) {
                Log.e(LOG, "render current card failed: " + best.name, t);
            }
        }
        for (HapPackage p : others) {
            try {
                listBox.addView(row(p, p.computeVerdict(), false));
            } catch (Throwable t) {
                // 单个坏包不能连带其它卡片一起消失
                Log.e(LOG, "render card failed: " + p.name, t);
            }
        }
        if (best == null && others.isEmpty()) {
            LinearLayout empty = card();
            if (filter.length() > 0) {
                empty.addView(text("没有匹配的应用", 14, txt, true));
                empty.addView(text("换个关键词试试，清空输入可恢复全部", 12, sub, false));
            } else {
                empty.addView(text("还没有应用", 14, txt, true));
                empty.addView(text("点右下角「＋ 导入应用」选择应用包，或先扫描本机", 12, sub, false));
            }
            listBox.addView(empty);
        }
        renderCurrent();
    }

    /** 搜索匹配：文件名、包名、版本号、应用名任一命中即可 */
    private boolean matches(HapPackage p) {
        if (!matchesCategory(p)) {
            return false;
        }
        if (filter.length() == 0) {
            return true;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(p.name == null ? "" : p.name).append(' ')
          .append(p.bundleName == null ? "" : p.bundleName).append(' ')
          .append(p.versionLabel() == null ? "" : p.versionLabel()).append(' ')
          .append(p.versionCode);
        return sb.toString().toLowerCase().contains(filter);
    }

    /** 分类筛选：全部 / 可运行 / 异常 */
    private boolean matchesCategory(HapPackage p) {
        if ("all".equals(category)) {
            return true;
        }
        boolean runnable = p.computeVerdict().isRunnable();
        return "ok".equals(category) ? runnable : !runnable;
    }

    /** 顶部"当前版本"卡片：抽屉里哪一份该被用，这里是唯一出口 */
    private void buildCurrentCard(LinearLayout root) {
        curBox = new LinearLayout(this);
        curBox.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(card));
        bg.setCornerRadius(dp(14));
        curBox.setBackground(bg);
        curBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(14);
        root.addView(curBox, lp);
    }

    private void renderCurrent() {
        if (curBox == null) {
            return;
        }
        curBox.removeAllViews();
        curBox.addView(text("当前版本", 13, sub, false));
        if (currentPkg == null) {
            curBox.addView(text("还没有可用版本", 16, txt, true));
            curBox.addView(text("抽屉里放一份通过预检的 HAP，它会自动上位", 11, sub, false));
            return;
        }
        curBox.addView(text(currentPkg.versionLabel(), 20, txt, true));
        curBox.addView(text(currentPkg.name + "  ·  " + (currentPkg.size / 1024 / 1024) + " MB  ·  "
                + currentPkg.shortSha, 11, sub, false));
        TextView run = pill("运行最新", accent);
        run.setOnClickListener(v -> {
            if (currentPkg != null) {
                tryRun(currentPkg);
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, -2);
        rlp.topMargin = dp(10);
        curBox.addView(run, rlp);
    }

    /** 监听抽屉目录：事件类型不可靠，任何变化都只当信号，500ms 合并一次 */
    private void startHapsWatcher() {
        if (hapsObserver != null) {
            return;
        }
        hapsObserver = new FileObserver(store.dir().getAbsolutePath(),
                FileObserver.CREATE | FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO
                        | FileObserver.MOVED_FROM | FileObserver.DELETE) {
            @Override
            public void onEvent(int event, String path) {
                markDirty();
            }
        };
        try {
            hapsObserver.startWatching();
        } catch (Throwable t) {
            Log.w(LOG, "haps observer start failed: " + t.getMessage());
        }
    }

    private void markDirty() {
        ui.post(() -> {
            dirty = true;
            if (!resumed) {
                return;
            }
            if (pendingRefresh != null) {
                ui.removeCallbacks(pendingRefresh);
            }
            pendingRefresh = () -> {
                pendingRefresh = null;
                if (!resumed || isFinishing()) {
                    return;
                }
                dirty = false;
                refresh();
            };
            ui.postDelayed(pendingRefresh, 500);
        });
    }

    private HapPackage parseCached(File f) {
        String key = f.getAbsolutePath();
        long size = f.length();
        long mtime = f.lastModified();
        Cached c = parseCache.get(key);
        if (c != null && c.size == size && c.mtime == mtime) {
            return c.pkg;
        }
        HapPackage pkg = HapPackage.parse(f);
        parseCache.put(key, new Cached(size, mtime, pkg));
        return pkg;
    }

    /** 清理已删除 HAP 遗留的隔离解包目录；当前导入集合之外的 ext 子目录一律移除 */
    private void pruneExtDirs(Set<String> keepKeys) {
        File arkRoot = new File(getFilesDir(), EnginePaths.ROOT);
        File extRoot = new File(arkRoot, EnginePaths.EXT);
        File[] kids = extRoot.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (k.isDirectory() && !keepKeys.contains(k.getName())) {
                    Log.i(LOG, "prune stale ext dir: " + k.getName());
                    deleteTree(k);
                }
            }
        }
        // 旧版本曾把内置基线备份到 arkui-x/.base；通用容器已不内置基线，残留一并清掉
        File legacyBase = new File(arkRoot, ".base");
        if (legacyBase.isDirectory()) {
            Log.i(LOG, "prune legacy baked base: " + legacyBase.getName());
            deleteTree(legacyBase);
        }
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(card));
        bg.setCornerRadius(dp(14));
        box.setBackground(bg);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        box.setLayoutParams(lp);
        return box;
    }

    private LinearLayout row(HapPackage pkg, Verdict verdict, boolean isCurrent) {
        boolean canRun = verdict.isRunnable();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable();
        boolean selected = isWideScreen() && selectedPkg != null && pkg.file != null
                && selectedPkg.file != null
                && pkg.file.getAbsolutePath().equals(selectedPkg.file.getAbsolutePath());
        g.setColor(Color.parseColor(selected ? pillBg : card));
        g.setCornerRadius(dp(16));
        box.setBackground(g);
        box.setPadding(dp(12), dp(12), dp(8), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        box.setLayoutParams(lp);
        box.setMinimumHeight(dp(76));
        // 预检不过的包标灰：可见、可点开详情，但不参与"当前版本"竞争
        box.setAlpha(canRun ? 1f : 0.6f);

        // 左：图标方块（首字母）+ 状态点
        FrameLayout icon = new FrameLayout(this);
        GradientDrawable ig = new GradientDrawable();
        ig.setColor(Color.parseColor(pillBg));
        ig.setCornerRadius(dp(12));
        icon.setBackground(ig);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(52), dp(52));
        ilp.rightMargin = dp(12);
        icon.setLayoutParams(ilp);

        String tail = pkg.bundleName == null ? "" : pkg.bundleName;
        int dotAt = tail.lastIndexOf('.');
        String letter = dotAt >= 0 ? tail.substring(dotAt + 1) : tail;
        if (letter.isEmpty()) {
            letter = "H";
        }
        TextView glyph = text(letter.substring(0, 1).toUpperCase(), 19, txt, true);
        glyph.setGravity(Gravity.CENTER);
        icon.addView(glyph, new FrameLayout.LayoutParams(-1, -1));

        View dot = new View(this);
        GradientDrawable dg = new GradientDrawable();
        dg.setShape(GradientDrawable.OVAL);
        dg.setColor(Color.parseColor(canRun ? ok : warn));
        dot.setBackground(dg);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(10), dp(10));
        dlp.gravity = Gravity.BOTTOM | Gravity.END;
        dlp.rightMargin = dp(5);
        dlp.bottomMargin = dp(5);
        icon.addView(dot, dlp);
        box.addView(icon);

        // 中：名称 / 包名·版本 / 标签
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView nameView = singleLine(text(pkg.displayName(), 16, txt, true));
        mid.addView(nameView);
        String subLine = pkg.bundleName == null ? "" : pkg.bundleName;
        String ver = pkg.versionLabel();
        if (ver != null && !"-".equals(ver)) {
            subLine = subLine.isEmpty() ? ver : subLine + " · " + ver;
        }
        TextView bundleView = singleLine(text(subLine, 12, sub, false));
        mid.addView(bundleView);

        LinearLayout tags = new LinearLayout(this);
        tags.setOrientation(LinearLayout.HORIZONTAL);
        tags.setPadding(0, dp(6), 0, 0);
        TextView kind = pill("HAP", pillBg, canRun ? pillFg : warn);
        tags.addView(kind);
        if (meta.isFav(pkg.storageKey())) {
            TextView fav = pill("★ 收藏", accent, "#ffffff");
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
            flp.leftMargin = dp(6);
            tags.addView(fav, flp);
        }
        String grp = meta.group(pkg.storageKey());
        if (!grp.isEmpty()) {
            TextView gv = pill(grp, pillBg, pillFg);
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
            glp.leftMargin = dp(6);
            tags.addView(gv, glp);
        }
        if (isCurrent) {
            TextView cur = pill("当前版本", accent);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.leftMargin = dp(6);
            tags.addView(cur, clp);
        }
        if (!pkg.kitUnsupported.isEmpty()) {
            TextView kit = pill("⚠ " + pkg.kitUnsupported.size() + " 项不支持", "#c94f4f", "#ffffff");
            kit.setOnClickListener(v -> showKitPrecheck(pkg));
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-2, -2);
            klp.leftMargin = dp(6);
            tags.addView(kit, klp);
        } else if (!pkg.kitUnverified.isEmpty()) {
            TextView kit = pill("? " + pkg.kitUnverified.size() + " 项待验证", warn, "#ffffff");
            kit.setOnClickListener(v -> showKitPrecheck(pkg));
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-2, -2);
            klp.leftMargin = dp(6);
            tags.addView(kit, klp);
        }
        if (hostAlive && !runningBundle.isEmpty() && runningBundle.equals(pkg.bundleName)) {
            TextView live = pill("运行中", ok);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-2, -2);
            llp.leftMargin = dp(6);
            tags.addView(live, llp);
        }
        mid.addView(tags);
        box.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));

        // 右：更多菜单
        TextView more = text("⋮", 20, sub, false);
        more.setPadding(dp(8), dp(6), dp(6), dp(6));
        more.setOnClickListener(v -> pkgMenu(pkg));
        box.addView(more);

        // 窄屏点卡片＝直接运行；宽屏点卡片＝右侧详情面板选中展示，运行走面板按钮或 ⋮ 菜单
        box.setOnClickListener(v -> {
            if (isWideScreen()) {
                selectInDetail(pkg);
            } else {
                tryRun(pkg);
            }
        });
        box.setOnLongClickListener(v -> {
            pkgMenu(pkg);
            return true;
        });
        return box;
    }

    /** 卡片右侧 ⋮ 菜单 */
    private void pkgMenu(HapPackage pkg) {
        String fav = meta.isFav(pkg.storageKey()) ? "取消收藏" : "收藏";
        String[] items = {"运行", "详情", fav, "分组", "桌面快捷方式", "复制信息", "删除"};
        new AlertDialog.Builder(this)
                .setTitle(pkg.name)
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0: tryRun(pkg); break;
                        case 1: showDetail(pkg); break;
                        case 2: toggleFav(pkg); break;
                        case 3: pickGroup(pkg); break;
                        case 4: pinShortcut(pkg); break;
                        case 5: copyPkgInfo(pkg); break;
                        default: confirmDelete(pkg); break;
                    }
                })
                .show();
    }

    private void toggleFav(HapPackage pkg) {
        String key = pkg.storageKey();
        boolean now = !meta.isFav(key);
        meta.setFav(key, now);
        Toast.makeText(this, now ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
        refresh();
    }

    private void pickGroup(HapPackage pkg) {
        String key = pkg.storageKey();
        List<String> groups = meta.allGroups();
        String current = meta.group(key);
        List<String> options = new ArrayList<>();
        options.add("未分组");
        options.addAll(groups);
        int checked = 0;
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).equals(current)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("分组：" + pkg.name)
                .setSingleChoiceItems(options.toArray(new String[0]), checked, (d, which) -> {
                    String g = options.get(which);
                    meta.setGroup(key, "未分组".equals(g) ? "" : g);
                    Toast.makeText(this, "已归入「" + ("未分组".equals(g) ? "未分组" : g) + "」", Toast.LENGTH_SHORT).show();
                    d.dismiss();
                    refresh();
                })
                .setNegativeButton("新建分组", (d, w) -> showNewGroupDialog(pkg))
                .show();
    }

    private void showNewGroupDialog(HapPackage pkg) {
        final EditText input = new EditText(this);
        input.setHint("分组名，如：自用 / 测试");
        new AlertDialog.Builder(this)
                .setTitle("新建分组")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    String g = input.getText().toString().trim();
                    if (g.isEmpty()) {
                        Toast.makeText(this, "分组名为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    meta.setGroup(pkg.storageKey(), g);
                    Toast.makeText(this, "已归入「" + g + "」", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 为该包请求固定桌面快捷方式；点击后回到宿主并按 storageKey 自动拉起。 */
    private void pinShortcut(HapPackage pkg) {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "当前系统不支持桌面快捷方式", Toast.LENGTH_SHORT).show();
            return;
        }
        ShortcutManager sm = (ShortcutManager) getSystemService(SHORTCUT_SERVICE);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            Toast.makeText(this, "启动器不支持固定快捷方式", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, MainActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra("shortcut_key", pkg.storageKey());
        ShortcutInfo info = new ShortcutInfo.Builder(this, "sc-" + pkg.storageKey())
                .setShortLabel(pkg.name)
                .setIntent(intent)
                .build();
        sm.requestPinShortcut(info, null);
        Toast.makeText(this, "已请求添加桌面快捷方式", Toast.LENGTH_SHORT).show();
    }

    private void copyPkgInfo(HapPackage pkg) {
        String s = pkg.name + "\n包名：" + pkg.bundleName + "\n版本：" + pkg.versionLabel()
                + "\n大小：" + (pkg.size / 1024 / 1024) + " MB\n构建时间：" + pkg.buildTimeLabel()
                + "\nSHA256：" + pkg.sha;
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("HAP 信息", s));
        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
    }

    /** 首次运行前的来源信任提示：.hap 本质是可执行代码，必须让用户明确知道风险 */
    private boolean confirmTrustOnce(Runnable proceed) {
        if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("trust_ack", false)) {
            proceed.run();
            return true;
        }
        new AlertDialog.Builder(this)
                .setTitle("首次运行前请确认")
                .setMessage("HAP 运行器会在你的手机上以本应用的身份执行 .hap 里的代码，不做沙箱隔离。\n\n"
                        + "· 只运行你自己编译或来源可信的 .hap\n"
                        + "· 来路不明的包可能读取应用内数据、联网、耗电\n"
                        + "· 运行时出了问题可从 ⋮ → 导出运行日志 取排查信息\n\n"
                        + "确认后不再重复提示。")
                .setPositiveButton("我了解，继续", (d, w) -> {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("trust_ack", true).apply();
                    proceed.run();
                })
                .setNegativeButton("取消", null)
                .show();
        return false;
    }

    private void tryRun(HapPackage pkg) {
        if (!confirmTrustOnce(() -> tryRunNow(pkg))) {
            return;
        }
    }

    private void tryRunNow(HapPackage pkg) {
        Verdict v = pkg.computeVerdict();
        // 指纹台账硬拒：篡改 / 二次打包、黑名单命中，不进入运行流程
        FingerprintLedger.Status fp = FingerprintLedger.verify(this, pkg);
        if (fp == FingerprintLedger.Status.HASH_MISMATCH || fp == FingerprintLedger.Status.BLACKLISTED) {
            String code = fp == FingerprintLedger.Status.BLACKLISTED
                    ? Verdict.SIGNATURE_BLACKLISTED : Verdict.HASH_MISMATCH;
            Verdict sv = Verdict.byCode(code, shortFingerprint(pkg.sha));
            Log.i(LOG, "tryRun fp reject code=" + sv.code + " pkg=" + pkg.name);
            opLog("运行", "未运行 " + pkg.name + "：" + sv.code);
            new AlertDialog.Builder(this)
                    .setTitle(sv.level)
                    .setMessage(sv.detail + "\n\n建议：" + sv.advice)
                    .setPositiveButton("知道了", null)
                    .show();
            return;
        }
        boolean kitWarning = Verdict.KIT_UNSUPPORTED.equals(v.code) || Verdict.KIT_UNVERIFIED.equals(v.code);
        if (!v.isRunnable() && !kitWarning) {
            Log.i(LOG, "tryRun reject code=" + v.code + " pkg=" + pkg.name);
            opLog("运行", "未运行 " + pkg.name + "：" + v.code);
            String msg = v.detail;
            if (Verdict.RUNTIME_MISSING.equals(v.code)) {
                msg = msg + "\n" + RuntimeProbe.describe();
            }
            msg = msg + "\n\n建议：" + v.advice;
            AlertDialog.Builder b = new AlertDialog.Builder(this)
                    .setTitle(v.level)
                    .setMessage(msg);
            if (Verdict.RUNTIME_VERSION_MISSING.equals(v.code)) {
                b.setPositiveButton("下载运行时", (d, w) -> downloadRuntime(pkg));
                b.setNegativeButton("知道了", null);
            } else {
                b.setPositiveButton("知道了", null);
            }
            b.show();
            return;
        }
        if (kitWarning) {
            // 预检警告：不硬拒，用户确认后仍可尝试拉起；命中明细见预检详情页
            Log.i(LOG, "tryRun kit warning code=" + v.code + " pkg=" + pkg.name);
            opLog("运行", "预检警告 " + pkg.name + "：" + v.code);
            new AlertDialog.Builder(this)
                    .setTitle(v.level)
                    .setMessage(v.detail + "\n\n建议：" + v.advice)
                    .setPositiveButton("仍要运行", (d, w) -> launchChecked(pkg))
                    .setNegativeButton("查看明细", (d, w) -> showKitPrecheck(pkg))
                    .setNeutralButton("取消", null)
                    .show();
            return;
        }
        launchChecked(pkg);
    }

    /** 预检/要素校验通过后执行的拉起流程：要素校验 → 解包同步 → 拉起宿主 */
    private void launchChecked(HapPackage pkg) {
        // 拉起前要素校验：包名/模块名/主 Ability 名称合法，避免非法实例名送进引擎导致宿主闪退
        String issue = pkg.launchIssue();
        if (issue != null) {
            Log.i(LOG, "launch reject issue=" + issue + " pkg=" + pkg.name);
            opLog("运行", "未运行 " + pkg.name + "：" + issue);
            new AlertDialog.Builder(this)
                    .setTitle("包结构不完整")
                    .setMessage("该包要素不全，无法拉起页面：\n" + issue
                            + "\n\n建议：使用完整构建输出的 Stage 模型 HAP，不要装入源码工程包或裁剪过的包。")
                    .setPositiveButton("知道了", null).show();
            return;
        }
        try {
            File dir = unpack(pkg);
            // 解包后复核字节码确实落盘且非空，避免裁剪包同步到 entry 后引擎找不到脚本缓冲崩溃
            File abc = new File(dir, EnginePaths.ABC_REL);
            if (!abc.isFile() || abc.length() <= 0) {
                throw new SecurityReject("程序字节码（ets/modules.abc）缺失或为空");
            }
            // 引擎固定读取 filesDir/arkui-x/entry，先把外部包整树同步过去（幂等，按体积校验）
            ModuleSync.syncToEntry(this, dir, pkg.storageKey());
            // 杀掉残留的 :host 进程，保证引擎模块注册表/资源缓存随新进程重新初始化，
            // 避免上一份模块（同名 entry）被进程内缓存复用。
            killHostProcess();
            Intent i = new Intent();
            i.setClassName(this, RuntimeProbe.HOST_ACTIVITY);
            i.putExtra("instanceName", pkg.instanceName());
            i.putExtra("bundlePath", dir.getAbsolutePath());
            i.putExtra("bundleName", pkg.bundleName);
            i.putExtra("moduleName", pkg.moduleName);
            i.putExtra("assetsRelPath", EnginePaths.ENTRY_REL);
            i.putExtra("hapPath", pkg.file != null ? pkg.file.getAbsolutePath() : null);
            // HapHostActivity 跑在独立进程 :host，引擎每次都在新进程里初始化，
            // 因此这里同步完 entry 后直接前台拉起即可加载到刚同步的模块树。
            startActivity(i);
            runningName = pkg.name;
            runningBundle = pkg.bundleName;
            runningAt = System.currentTimeMillis();
            meta.markRun(pkg.storageKey());
            opLog("运行", "启动 " + pkg.name + " · " + pkg.bundleName);
            ui.postDelayed(this::refreshRunningLine, 800);
            ui.postDelayed(this::refresh, 900);
        } catch (SecurityReject sr) {
            Log.w(LOG, "security reject: " + sr.reason);
            opLog("运行", "安全拒绝：" + sr.reason);
            Verdict sv = Verdict.byCode(Verdict.SECURITY_REJECTED, sr.reason);
            new AlertDialog.Builder(this)
                    .setTitle(sv.level)
                    .setMessage(sv.detail)
                    .setPositiveButton("知道了", null).show();
        } catch (Throwable t) {
            Log.e(LOG, "launch failed", t);
            opLog("运行", "启动失败：" + t.getMessage());
            Toast.makeText(this, "启动失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 结束残留的 :host 独立进程；同 uid 下主进程可直接 killProcess，下次 startActivity 会重建。 */
    private void killHostProcess() {
        String hostName = getPackageName() + ":host";
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            java.util.List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
            if (procs == null) {
                return;
            }
            for (ActivityManager.RunningAppProcessInfo p : procs) {
                if (hostName.equals(p.processName)) {
                    Log.i(LOG, "kill stale host process pid=" + p.pid);
                    Process.killProcess(p.pid);
                }
            }
        } catch (Throwable t) {
            Log.w(LOG, "kill host process failed: " + t.getMessage());
        }
    }

    /** Kit 预检详情：逐项列出命中的系统能力、类别与原因，不阻断查看 */
    private void showKitPrecheck(HapPackage pkg) {
        Verdict v = pkg.computeVerdict();
        StringBuilder sb = new StringBuilder();
        sb.append(v.detail).append("\n");
        if (!pkg.kitHits.isEmpty()) {
            sb.append("\n命中明细：\n");
            for (KitDependencyScanner.Hit h : pkg.kitHits) {
                sb.append("· ").append(h.kit)
                        .append(h.isUnsupported() ? "（不支持）" : "（待验证）").append("\n");
                sb.append("  ").append(h.reason).append("\n");
            }
        }
        sb.append("\n建议：").append(v.advice).append("\n");
        TextView body = text(sb.toString(), 13, txt, false);
        body.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.setPadding(dp(20), dp(8), dp(20), dp(8));
        sv.addView(body, new ViewGroup.LayoutParams(-1, -2));
        new AlertDialog.Builder(this).setTitle("预检：系统能力依赖")
                .setView(sv)
                .setPositiveButton("仍要运行", (d, w) -> launchChecked(pkg))
                .setNeutralButton("关闭", null)
                .show();
    }

    /** 宽屏判定：屏幕宽度 ≥600dp 走双栏，否则单栏 */
    private boolean isWideScreen() {
        return getResources().getConfiguration().screenWidthDp >= 600;
    }

    /** 宽屏：把选中包渲染到右侧详情面板；窄屏回退到弹窗详情 */
    private void selectInDetail(HapPackage pkg) {
        selectedPkg = pkg;
        if (detailPanel == null) {
            showDetail(pkg);
            return;
        }
        detailPanel.removeAllViews();
        detailPanel.addView(text(pkg.displayName(), 16, txt, true));
        detailPanel.addView(space(6));
        TextView body = text(detailText(pkg), 13, txt, false);
        body.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.addView(body, new ViewGroup.LayoutParams(-1, -2));
        detailPanel.addView(sv, new LinearLayout.LayoutParams(-1, -2, 1f));
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(10), 0, 0);
        TextView run = pill("运行", accent, "#ffffff");
        run.setOnClickListener(v -> tryRun(pkg));
        btnRow.addView(run);
        detailPanel.addView(btnRow);
    }

    /** 详情文本构造：弹窗与宽屏右栏共用同一份内容，文案只此一处 */
    private String detailText(HapPackage pkg) {
        StringBuilder sb = new StringBuilder();
        sb.append("文件名：").append(pkg.name).append('\n');
        sb.append("大小：").append(pkg.size / 1024).append(" KB\n");
        sb.append("应用包名：").append(pkg.bundleName).append('\n');
        sb.append("应用模型：").append(pkg.isFaModel() ? "旧版 FA（config.json）" : "Stage（module.json）").append('\n');
        sb.append("版本：").append(pkg.versionLabel()).append('\n');
        sb.append("构建时间：").append(pkg.buildTimeLabel()).append('\n');
        sb.append("编译 SDK：").append(pkg.compileSdkType).append(' ').append(pkg.compileSdkVersion)
                .append(pkg.apiReleaseType.equals("-") ? "" : "（" + pkg.apiReleaseType + "）").append('\n');
        sb.append("厂商：").append(pkg.vendor).append("   包类型：").append(pkg.bundleType)
                .append("   构建模式：").append(pkg.buildMode).append('\n');
        sb.append("虚拟机：").append(pkg.virtualMachine).append('\n');
        sb.append("所需运行时：v").append(pkg.requiredRuntimeVersion())
                .append(RuntimeManager.isAvailable(pkg.requiredRuntimeVersion()) ? "（本地已有）" : "（未下载）").append('\n');
        sb.append("系统要求：").append(pkg.apiLabel(pkg.minApi)).append(" / ").append(pkg.apiLabel(pkg.targetApi)).append('\n');
        sb.append("模块：").append(pkg.moduleName).append("（").append(pkg.moduleType).append("）   入口：").append(pkg.mainElement).append('\n');
        sb.append("入口能力：").append(pkg.abilities.isEmpty() ? "-" : String.join("、", pkg.abilities)).append('\n');
        sb.append("扩展能力：").append(pkg.extensionAbilities.isEmpty() ? "-" : String.join("、", pkg.extensionAbilities)).append('\n');
        sb.append("页面：").append(pkg.pagesProfile).append('\n');
        sb.append("设备：").append(cleanList(pkg.deviceTypes)).append('\n');
        sb.append("原生库 ABI：").append(pkg.abis.isEmpty() ? "无" : String.join("、", pkg.abis)).append('\n');
        sb.append("签名：").append(pkg.signature).append('\n');
        sb.append("依赖模块：").append(pkg.dependencies.isEmpty() ? "无" : String.join("、", pkg.dependencies)).append('\n');
        sb.append("权限：").append(pkg.permissions.isEmpty() ? "无" : String.join("、", pkg.permissions)).append('\n');
        StringBuilder kitLine = new StringBuilder();
        if (!pkg.kitUnsupported.isEmpty()) {
            kitLine.append("不支持：").append(String.join("、", pkg.kitUnsupported));
        }
        if (!pkg.kitUnverified.isEmpty()) {
            if (kitLine.length() > 0) kitLine.append("；");
            kitLine.append("待验证：").append(String.join("、", pkg.kitUnverified));
        }
        sb.append("预检命中：").append(kitLine.length() == 0 ? "无" : kitLine.toString()).append('\n');
        sb.append("压缩包条目：").append(pkg.entryCount).append("  图片等资源：").append(pkg.mediaCount).append("  项\n");
        sb.append("程序字节码：").append(pkg.abcInfo).append("  (").append(pkg.abcSize / 1024).append(" KB)\n");
        sb.append("内部指纹：").append(pkg.internalFingerprint()).append('\n');
        Verdict v = pkg.computeVerdict();
        sb.append("判定：").append(v.code).append(" · ").append(v.level).append('\n');
        sb.append("建议动作：").append(v.advice).append('\n');
        sb.append("资源索引：").append(pkg.resourcesIndexSize / 1024).append(" KB\n");
        if (pkg.anatomy != null) {
            sb.append("包内构成：").append(pkg.anatomy.summary()).append('\n');
            for (HapAnatomy.Category c : pkg.anatomy.categoriesInOrder()) {
                sb.append("· ").append(c.label).append("：").append(c.count).append(" 项（")
                        .append(c.totalBytes / 1024).append(" KB）——").append(c.purpose).append('\n');
            }
        }
        sb.append("SHA256：").append(pkg.sha.isEmpty() ? "-" : pkg.sha.substring(0, 24) + "…").append('\n');
        sb.append("解包目录：").append(store.dir().getParentFile().getAbsolutePath())
                .append("/").append(pkg.relPath());
        return sb.toString();
    }

    private void showDetail(HapPackage pkg) {
        String sb = detailText(pkg);
        TextView body = text(sb, 13, txt, false);
        body.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.setPadding(dp(20), dp(8), dp(20), dp(8));
        sv.addView(body, new ViewGroup.LayoutParams(-1, -2));
        new AlertDialog.Builder(this).setTitle("应用详情").setView(sv)
                .setPositiveButton("关闭", null)
                .setNeutralButton("复制信息", (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("HAP 详情", sb));
                    Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("删除此包", (d, w) -> confirmDelete(pkg))
                .show();
    }

    /** 删除抽屉里的这份 HAP，连同它的解包缓存目录 */
    private void confirmDelete(HapPackage pkg) {
        new AlertDialog.Builder(this)
                .setTitle("删除 " + pkg.name)
                .setMessage("会同时删除它的解包缓存，操作不可恢复。其他版本不受影响。")
                .setPositiveButton("删除", (d, w) -> {
                    boolean ok = pkg.file != null && pkg.file.exists() && pkg.file.delete();
                    try {
                        deleteTree(new File(store.dir(), pkg.relPath()));
                    } catch (Throwable ignored) {
                    }
                    Toast.makeText(this, ok ? "已删除 " + pkg.name : "删除失败，文件可能被占用",
                            Toast.LENGTH_SHORT).show();
                    if (currentPkg != null && currentPkg.file != null && pkg.file != null
                            && currentPkg.file.getAbsolutePath().equals(pkg.file.getAbsolutePath())) {
                        currentPkg = null;
                    }
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // -------------------------------------------------------------- unpack

    /** 解包安全上限：总大小 / 条目数 / 单个 so / 压缩比 */
    private static final long MAX_UNPACK_TOTAL_BYTES = 300L * 1024 * 1024;
    private static final int MAX_UNPACK_ENTRIES = 5000;
    private static final long MAX_SINGLE_SO_BYTES = 100L * 1024 * 1024;
    private static final long MAX_COMPRESSION_RATIO = 100;
    private static final long BOMB_ENTRY_BYTES = 10L * 1024 * 1024;
    /** 解包/计量 zip 条目的流式复制缓冲区字节数 */
    private static final int UNPACK_BUFFER = 16384;
    private static final Set<String> ALLOWED_ABI = new HashSet<>(Arrays.asList(
            "arm64-v8a", "armeabi-v7a", "armeabi", "x86_64"));

    /** 安全校验未通过：拒绝落盘/运行，带可读原因 */
    static class SecurityReject extends Exception {
        final String reason;
        SecurityReject(String reason) {
            super(reason);
            this.reason = reason;
        }
    }

    /** 匹配 hap 内原生插件库条目：libs/<abi>/libxxx.so（或 <module>/libs/<abi>/libxxx.so） */
    private static final java.util.regex.Pattern SO_LIB =
            java.util.regex.Pattern.compile("(?:^|/)libs/([^/]+)/(.+\\.so)$");

    private File unpack(HapPackage pkg) throws Exception {
        File root = new File(getFilesDir(), EnginePaths.ROOT);
        // 通用隔离布局：外部 HAP 落在 arkui-x/ext/<包名-模块-短哈希>，
        // 不同包/不同构建各自独立，不覆盖内置基准模块树与其他已导入 HAP。
        File extRoot = new File(root, EnginePaths.EXT);
        File out = new File(extRoot, pkg.storageKey());
        if (out.exists()) {
            deleteTree(out);
        }
        out.mkdirs();
        // 外部插件 so 目录：引擎第二候选搜索路径 filesDir/arkui-x/libs/<abi>
        File libsRoot = new File(root, "libs");
        boolean libsPreExisting = libsRoot.exists();
        if (libsRoot.exists()) {
            deleteTree(libsRoot);
        }

        try {
        int soCount = 0;
        int entryCount = 0;
        long totalBytes = 0;
        try (ZipFile zip = new ZipFile(pkg.file)) {
            for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry ze = e.nextElement();
                String n = ze.getName();
                // 拒绝绝对路径 / Windows 盘符 / 上级目录跳转，配合 inside() 规范化兜底防逃逸
                if (n.startsWith("/") || n.matches("^[A-Za-z]:.*")
                        || n.contains("../") || n.contains("..\\")) {
                    throw new SecurityReject("条目路径越界：" + n);
                }
                if (ze.isDirectory()) {
                    File target = new File(out, n);
                    if (!inside(out, target)) {
                        throw new SecurityReject("目录条目逃逸模块目录：" + n);
                    }
                    target.mkdirs();
                    continue;
                }
                entryCount++;
                if (entryCount > MAX_UNPACK_ENTRIES) {
                    throw new SecurityReject("条目数超过上限 " + MAX_UNPACK_ENTRIES);
                }
                long size = ze.getSize();
                long csize = ze.getCompressedSize();
                if (size < 0) {
                    // 元数据未给解压大小：流式计量，避免未知大小条目绕过总大小/单条限额
                    size = measureEntry(zip, ze, MAX_UNPACK_TOTAL_BYTES);
                }
                if (size > 0) {
                    totalBytes += size;
                    if (totalBytes > MAX_UNPACK_TOTAL_BYTES) {
                        throw new SecurityReject("解包总大小超过上限 " + (MAX_UNPACK_TOTAL_BYTES / 1024 / 1024) + " MB");
                    }
                    if (csize > 0 && size > BOMB_ENTRY_BYTES && size / csize > MAX_COMPRESSION_RATIO) {
                        throw new SecurityReject("疑似压缩炸弹：" + n);
                    }
                }
                java.util.regex.Matcher m = SO_LIB.matcher(n);
                if (n.endsWith(".so") && m.matches()) {
                    String abi = m.group(1);
                    if (!ALLOWED_ABI.contains(abi)) {
                        Log.w(LOG, "unpack skip unsupported abi: " + abi + " " + n);
                        continue;
                    }
                    if (size > MAX_SINGLE_SO_BYTES) {
                        throw new SecurityReject("原生库过大：" + n);
                    }
                    // 原生插件库释放到独立 so 目录，不放进模块目录
                    File soDir = new File(libsRoot, abi);
                    soDir.mkdirs();
                    File soTarget = new File(soDir, m.group(2));
                    copyEntry(zip, ze, soTarget);
                    soCount++;
                    continue;
                }
                File target = new File(out, n);
                if (!inside(out, target)) {
                    throw new SecurityReject("文件条目逃逸模块目录：" + n);
                }
                File parent = target.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                copyEntry(zip, ze, target);
            }
        }
        Log.i(LOG, "unpack bundle=" + pkg.bundleName + " module=" + pkg.moduleName
                + " dir=" + out.getAbsolutePath() + " pluginSo=" + soCount
                + " entries=" + entryCount + " bytes=" + totalBytes);
        return out;
        } catch (SecurityReject r) {
            // 安全拒绝：回滚本次落盘的模块骨架与新建 so 目录，避免被拒包残留半成品
            rollbackUnpack(out, libsRoot, libsPreExisting);
            throw r;
        } catch (Exception e) {
            rollbackUnpack(out, libsRoot, libsPreExisting);
            throw e;
        }
    }

    /** 解包失败后清理本次写出的目录；解包前已存在的 so 根目录保留 */
    private void rollbackUnpack(File out, File libsRoot, boolean libsPreExisting) {
        deleteTree(out);
        if (!libsPreExisting) {
            deleteTree(libsRoot);
        }
    }

    /** 校验解压目标未逃出模块目录（防 ../ 路径穿越） */
    private static boolean inside(File base, File target) {
        try {
            String basePath = base.getCanonicalPath();
            String targetPath = target.getCanonicalPath();
            return targetPath.equals(basePath) || targetPath.startsWith(basePath + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** 流式计量条目解压后字节数；超过上限即拒绝，避免未知大小条目绕过限额 */
    private long measureEntry(ZipFile zip, ZipEntry ze, long limit) throws Exception {
        long total = 0;
        try (InputStream in = zip.getInputStream(ze)) {
            byte[] buf = new byte[UNPACK_BUFFER];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > limit) {
                    throw new SecurityReject("条目解压后超过大小上限：" + ze.getName());
                }
            }
        }
        return total;
    }

    private void copyEntry(ZipFile zip, ZipEntry ze, File target) throws Exception {
        try (InputStream in = zip.getInputStream(ze); OutputStream os = new FileOutputStream(target)) {
            byte[] buf = new byte[UNPACK_BUFFER];
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
            }
        }
    }

    private String safe(String s) {
        return s == null ? "unknown" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** 去掉 JSON 数组的方括号、引号，逗号换成顿号，便于阅读 */
    private String cleanList(String s) {
        if (s == null || s.isEmpty() || s.equals("-")) {
            return "-";
        }
        return s.replace("[", "").replace("]", "").replace("\"", "").replace(",", "、").trim();
    }

    private void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteTree(k);
            }
        }
        f.delete();
    }

    // -------------------------------------------------------------- widgets

    private TextView text(String s, float size, String color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        tv.setTextColor(Color.parseColor(color));
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        tv.setLineSpacing(0, 1.15f);
        return tv;
    }

    private TextView pill(String s, String bgColor) {
        return pill(s, bgColor, "#ffffff");
    }

    private TextView pill(String s, String bgColor, String fgColor) {
        TextView tv = text(s, 13, fgColor, false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgColor));
        bg.setCornerRadius(dp(18));
        tv.setBackground(bg);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        return tv;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}