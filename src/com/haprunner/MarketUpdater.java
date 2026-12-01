package com.haprunner;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 应用市场：把收件箱里的包变成「可安装 / 可更新」的动作。
 *
 * - APK：下载 → 校验 → 交给系统安装器（一次一个，必须用户确认）
 * - HAP：下载 → 复制进运行器抽屉 files/haps/ → 抽屉列表自动刷新
 */
public final class MarketUpdater {

    private static final String LOG = "HAPRUNNER";

    /** 本机某个包名的已装版本；未装返回 -1 */
    public static long installedCode(Context ctx, String pkg) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            return pi == null ? -1 : pi.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        } catch (Exception e) {
            return -1;
        }
    }

    public static boolean installed(Context ctx, String pkg) {
        return installedCode(ctx, pkg) >= 0;
    }

    /** 抽屉里 HAP 的版本上界；-2 = 未算过，-1 = 抽屉为空或读不出 */
    private static volatile long hapLocal = -2;

    /** 是否需要更新：没装 → 需要；装了但远端更大 → 需要（HAP 以抽屉内最高版本为准） */
    public static boolean needsUpdate(Context ctx, InboxScanner.Entry e) {
        long local = e.isHap ? hapLocalCode(ctx) : installedCode(ctx, e.pkg);
        if (local < 0) return true;
        return e.code > local;
    }

    /** 抽屉里 HAP 的最高 versionCode。解析较慢，结果缓存，写入后需 invalidate */
    public static long hapLocalCode(Context ctx) {
        long cached = hapLocal;
        if (cached != -2) return cached;
        long best = -1;
        File dir = hapsDir(ctx);
        File[] fs = dir == null ? null : dir.listFiles();
        if (fs != null) {
            for (File f : fs) {
                if (!f.getName().toLowerCase().endsWith(".hap")) continue;
                try {
                    int c = HapPackage.parse(f).versionCode;
                    if (c > best) best = c;
                } catch (Throwable ignored) {
                }
            }
        }
        hapLocal = best;
        return best;
    }

    public static void invalidateHapCache() {
        hapLocal = -2;
    }

    /** 抽屉目录（HAP 存放处），与 MainActivity 使用同一路径 */
    public static File hapsDir(Context ctx) {
        return new File(ctx.getFilesDir(), "haps");
    }

    /**
     * 执行一条更新。阻塞调用，需在工作线程里跑。
     * @param cb 进度回调，可为 null
     */
    public static void apply(Context ctx, InboxScanner.Entry e, UpdateChecker.Progress cb)
            throws Exception {
        UpdateChecker.Info info = new UpdateChecker.Info();
        info.name = e.fileName();
        info.url = e.url;
        info.size = e.size;
        info.sha256 = "";     // 收件箱不提供哈希，改由大小校验兜底
        info.code = e.code;

        File got = UpdateChecker.download(ctx, info, cb, null);
        if (got == null || !got.exists()) throw new IOException("下载结果为空");

        if (e.isHap) {
            File dir = hapsDir(ctx);
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建抽屉目录");
            File dst = new File(dir, safeName(e.pkg + "-" + e.version) + ".hap");
            copy(got, dst);
            got.delete();
            invalidateHapCache();
            if (cb != null) cb.onText("已放入抽屉：" + dst.getName());
            return;
        }

        // APK：交给系统安装器
        boolean ok = UpdateChecker.install(ctx, got);
        if (!ok) throw new IOException("缺少「安装未知应用」权限，已跳设置页");
        if (cb != null) cb.onText("已拉起系统安装器");
    }

    private static String safeName(String s) {
        return s.replaceAll("[^0-9A-Za-z._-]", "_");
    }

    private static void copy(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    /** 过滤出需要更新的条目 */
    public static List<InboxScanner.Entry> pending(Context ctx, List<InboxScanner.Entry> all) {
        List<InboxScanner.Entry> out = new ArrayList<>();
        for (InboxScanner.Entry e : all) {
            if (needsUpdate(ctx, e)) out.add(e);
        }
        return out;
    }

    public static long selfCode(Context ctx) {
        return UpdateChecker.localCode(ctx);
    }
}
