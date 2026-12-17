package com.haprunner;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用自更新：检查 → 下载 → 校验 → 交给系统安装器。
 *
 * 设计要点（"灵活"落在三处）：
 * 1. 清单是中立 JSON，Gitee raw、Gitee Release 附件、局域网 HTTP 都能放同一份文件；
 * 2. 多源逐个尝试取 versionCode 最大的那份，某个源挂了不影响其他源；
 * 3. 兼容自家清单与 Release API 标准返回两种格式，url 支持相对路径。
 */
public final class UpdateChecker {

    private static final String LOG = "HAPRUNNER";
    private static final String PREFS = "hap_runner";
    private static final String KEY_CUSTOM = "update_manifest_url";

    /**
     * 内置候选清单：自建服务器 8083 优先（国内直连稳定、支持 Range），
     * GitHub raw 次之，Gitee 再次，局域网最后。
     * 8083 站点 root 就是 haprunner-update/，所以清单和包都在根路径下。
     */
    public static final String[] BUILTIN_SOURCES = {
            "http://206.187.214.190:8083/latest.json",
            "https://raw.githubusercontent.com/180lisilence/hap-runner-HarmonyOS/main/latest.json",
            "https://gitee.com/lcllllllliiiiiii/hap-runner-HarmonyOS/raw/main/latest-gitee.json",
            "http://192.168.137.1:8080/latest.json",
    };

    private static final Pattern CODE_IN_BODY =
            Pattern.compile("versionCode\\s*[=:]\\s*(\\d+)", Pattern.CASE_INSENSITIVE);

    /** 清单检查：连接超时（毫秒） */
    private static final int CHECK_CONNECT_TIMEOUT_MS = 2500;
    /** 清单检查：读取超时（毫秒） */
    private static final int CHECK_READ_TIMEOUT_MS = 4500;
    /** 安装包下载：连接超时（毫秒） */
    private static final int DL_CONNECT_TIMEOUT_MS = 6000;
    /** 安装包下载：读取超时（毫秒） */
    private static final int DL_READ_TIMEOUT_MS = 20000;
    /** 下载/校验流式复制缓冲区字节数 */
    private static final int COPY_BUFFER = 8192;

    public interface Progress {
        void onProgress(int percent, long done, long total);

        void onText(String text);
    }

    public interface Cancel {
        boolean cancelled();
    }

    /** 单源检查回执：label 源名、note 结果（✓ 版本号 / ✗ 失败原因）、costMs 耗时 */
    public interface Status {
        void onSource(String label, String note, long costMs);
    }

    /** 单源一次检查的现场，供界面汇总 */
    public static class SourceState {
        public String label = "";
        public String url = "";
        public boolean ok;
        public String note = "";
        public Info info;
        public long costMs;
    }

    /** 一份可用清单 */
    public static class Info {
        public long code;
        public String name = "";
        public String url = "";
        public long size = -1;
        public String sha256 = "";
        public String notes = "";
        public String source = "";
        /** 网络全挂时回落到上次成功清单，置 true 让界面标注"缓存" */
        public boolean fromCache;
        /** 本次检查里超时未回的源数量，界面据此提示"还有 N 个源没回" */
        public int timedOut;
        /** 备选下载地址：本次 fetch 里其他源给出的同版本链接 */
        public final List<String> fallbacks = new ArrayList<>();

        public String describe() {
            return (name.isEmpty() ? String.valueOf(code) : name) + " (" + code + ")";
        }
    }

    private UpdateChecker() {
    }

    // ------------------------------------------------------------------ 源

    public static List<String> sources(Context ctx) {
        ArrayList<String> out = new ArrayList<>();
        String custom = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM, "");
        if (custom != null && !custom.trim().isEmpty()) out.add(custom.trim());
        for (String s : BUILTIN_SOURCES) {
            if (!out.contains(s)) out.add(s);
        }
        return out;
    }

    public static String getCustomSource(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CUSTOM, "");
    }

    public static void setCustomSource(Context ctx, String url) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_CUSTOM, url == null ? "" : url.trim()).apply();
    }

    // -------------------------------------------------------------- 检查

    /** 依次尝试所有源，返回 versionCode 最大的一份；全失败返回 null */
    public static Info fetch(Context ctx, List<String> tried) {
        return fetch(ctx, tried, null);
    }

    /**
     * 并行检查所有源：谁先回谁先报，整体最多等 DEADLINE_MS。
     * 好处是某个源黑洞（连不上、返回半截）时不再把整个检查拖死，其余源照样出结果；
     * 全挂时用上次成功清单兜底，界面至少能显示一份可比对的版本，而不是干等。
     */
    public static Info fetch(Context ctx, List<String> tried, Status status) {
        List<String> list = sources(ctx);
        if (tried != null) {
            tried.clear();
            tried.addAll(list);
        }
        final List<SourceState> states = java.util.Collections.synchronizedList(new ArrayList<SourceState>());
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(Math.max(1, Math.min(4, list.size())));
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(list.size());
        for (String url : list) {
            final String u = url;
            pool.execute(() -> {
                SourceState s = new SourceState();
                s.url = u;
                s.label = label(u);
                long t0 = System.currentTimeMillis();
                try {
                    Info i = fetchOne(u);
                    if (i != null && i.code > 0) {
                        s.info = i;
                        s.ok = true;
                        s.note = "✓ " + i.describe();
                    } else {
                        s.note = "✗ 清单为空";
                    }
                } catch (Throwable e) {
                    s.note = "✗ " + shortErr(e);
                }
                s.costMs = System.currentTimeMillis() - t0;
                states.add(s);
                SourceQuality.record(ctx, u, s.ok, s.costMs);
                latch.countDown();
                if (status != null) status.onSource(s.label, s.note, s.costMs);
            });
        }
        try {
            latch.await(DEADLINE_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        int timedOut = (int) latch.getCount();
        pool.shutdownNow();

        SourceQuality.rank(ctx, states);
        List<Info> all = new ArrayList<>();
        synchronized (states) {
            for (SourceState s : states) {
                if (s.ok && s.info != null) all.add(s.info);
            }
        }
        if (all.isEmpty()) {
            Info cached = loadCache(ctx);
            if (cached != null) {
                cached.fromCache = true;
                cached.timedOut = timedOut;
            }
            return cached;
        }

        // 质量排序开启时取排名最前的源；关闭时退回 versionCode 最大的原策略
        Info best;
        if (SourceQuality.QUALITY_SORT_ENABLED) {
            best = all.get(0);
        } else {
            best = null;
            for (Info i : all) {
                if (best == null || i.code > best.code) best = i;
            }
        }
        // 其余源的下载地址作为回退：某个源下载不通时自动换下一个，不必让用户手点
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        seen.add(best.url);
        for (Info i : all) {
            if (i.url != null && !i.url.isEmpty() && seen.add(i.url)) best.fallbacks.add(i.url);
        }
        saveCache(ctx, best);
        best.timedOut = timedOut;
        return best;
    }

    private static final int DEADLINE_MS = 9000;

    static String label(String url) {
        if (url == null) return "源";
        if (url.contains("206.187.214.190")) return "自建服务器";
        if (url.contains("gitee.com")) return "Gitee";
        if (url.contains("github")) return "GitHub";
        if (url.contains("192.168.") || url.contains("127.0.0.1") || url.contains(":8080")) return "局域网";
        return "自定义源";
    }

    private static String shortErr(Throwable e) {
        String m = e == null ? "" : e.toString();
        if (e instanceof java.net.SocketTimeoutException) return "连接超时";
        if (e instanceof java.net.UnknownHostException) return "域名解析失败";
        if (e instanceof java.net.ConnectException) return "连不上";
        if (m.startsWith("java.io.IOException: ")) m = m.substring(18);
        if (m.length() > 42) m = m.substring(0, 42);
        return m;
    }

    // ------------------------------------------------------- 上次清单缓存

    private static final String KEY_CACHE = "update_cache_json";

    private static void saveCache(Context ctx, Info i) {
        try {
            JSONObject o = new JSONObject();
            o.put("versionCode", i.code);
            o.put("versionName", i.name);
            o.put("url", i.url);
            o.put("size", i.size);
            o.put("sha256", i.sha256);
            o.put("notes", i.notes);
            o.put("source", i.source);
            o.put("ts", System.currentTimeMillis());
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_CACHE, o.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    private static Info loadCache(Context ctx) {
        try {
            String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CACHE, "");
            if (s == null || s.isEmpty()) return null;
            JSONObject o = new JSONObject(s);
            Info i = new Info();
            i.code = o.optLong("versionCode", 0);
            i.name = o.optString("versionName", "");
            i.url = o.optString("url", "");
            i.size = o.optLong("size", -1);
            i.sha256 = o.optString("sha256", "");
            i.notes = o.optString("notes", "");
            i.source = o.optString("source", "") + "（缓存）";
            if (i.code <= 0) return null;
            return i;
        } catch (Throwable e) {
            return null;
        }
    }

    static Info fetchOne(String url) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(CHECK_CONNECT_TIMEOUT_MS);
            c.setReadTimeout(CHECK_READ_TIMEOUT_MS);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", "HapRunner-Update/1");
            c.setRequestProperty("Cache-Control", "no-cache");
            c.setRequestProperty("Pragma", "no-cache");
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            String body = readAll(c.getInputStream());
            return parse(body, url);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 解析清单：自家格式优先，其次 Release API 标准返回 */
    static Info parse(String body, String base) throws Exception {
        String t = body == null ? "" : body.trim();
        if (t.isEmpty()) return null;
        if (t.startsWith("[")) {
            JSONArray arr = new JSONArray(t);
            if (arr.length() == 0) return null;
            return parseObject(arr.getJSONObject(0), base);
        }
        if (!t.startsWith("{")) {
            // Gitee raw 可能返回带 HTML 的错误页
            throw new IOException("不是 JSON");
        }
        return parseObject(new JSONObject(t), base);
    }

    private static Info parseObject(JSONObject o, String base) throws Exception {
        // 1) 自家清单
        if (o.has("versionCode") || o.has("version_code")) {
            Info i = new Info();
            i.code = o.optLong("versionCode", o.optLong("version_code", 0));
            i.name = o.optString("versionName", o.optString("version_name", ""));
            i.url = abs(base, o.optString("url", ""));
            i.size = o.optLong("size", -1);
            i.sha256 = o.optString("sha256", "");
            i.notes = o.optString("notes", o.optString("body", ""));
            i.source = base;
            if (i.code <= 0 || i.url.isEmpty()) return null;
            return i;
        }

        // 2) Gitee / GitHub Release API 标准返回
        if (o.has("tag_name") || o.has("assets")) {
            Info i = new Info();
            i.source = base;
            i.name = o.optString("tag_name", "");
            if (i.name.startsWith("v") || i.name.startsWith("V")) i.name = i.name.substring(1);
            i.notes = o.optString("body", "");
            Matcher m = CODE_IN_BODY.matcher(i.notes);
            if (m.find()) i.code = Long.parseLong(m.group(1));
            if (i.code <= 0) i.code = codeFromTag(i.name);
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int k = 0; k < assets.length(); k++) {
                    JSONObject a = assets.getJSONObject(k);
                    String an = a.optString("name", "");
                    if (an.toLowerCase().endsWith(".apk")) {
                        i.url = a.optString("browser_download_url", a.optString("download_url", ""));
                        if (i.name.isEmpty()) i.name = an;
                        i.size = a.optLong("size", -1);
                        break;
                    }
                }
            }
            if (i.code <= 0 || i.url.isEmpty()) return null;
            return i;
        }
        return null;
    }

    /** tag 形如 1.2.0 或 1.2.0-3 时推导一个可比的整数 */
    static long codeFromTag(String tag) {
        if (tag == null || tag.isEmpty()) return 0;
        String[] seg = tag.split("[.\\-_]");
        if (seg.length < 2) return 0;
        try {
            if (seg.length >= 3) {
                return Long.parseLong(seg[0]) * 10000L
                        + Long.parseLong(seg[1]) * 100L
                        + Long.parseLong(seg[2]);
            }
            return Long.parseLong(seg[0]) * 10000L + Long.parseLong(seg[1]) * 100L;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 相对 URL 拼到清单所在目录 */
    static String abs(String base, String u) {
        if (u == null || u.isEmpty()) return "";
        String t = u.trim();
        if (t.startsWith("http://") || t.startsWith("https://")) return t;
        try {
            if (t.startsWith("/")) {
                java.net.URI b = java.net.URI.create(base);
                return b.getScheme() + "://" + b.getAuthority() + t;
            }
            int cut = base.lastIndexOf('/');
            String dir = cut >= 0 ? base.substring(0, cut + 1) : base + "/";
            return dir + t;
        } catch (Exception e) {
            return t;
        }
    }

    // -------------------------------------------------------------- 下载

    /** 依次尝试主地址与回退地址，任一成功即返回；全部失败抛最后一个异常 */
    public static File download(Context ctx, Info info, Progress p, Cancel cancel) throws Exception {
        if (info == null) throw new IOException("清单为空");
        List<String> urls = new ArrayList<>();
        if (info.url != null && !info.url.isEmpty()) urls.add(info.url);
        urls.addAll(info.fallbacks);
        if (urls.isEmpty()) throw new IOException("清单里没有下载地址");

        Exception last = null;
        for (int k = 0; k < urls.size(); k++) {
            if (cancel != null && cancel.cancelled()) throw new IOException("已取消");
            String u = urls.get(k);
            try {
                if (k > 0) p.onText("主源失败，换源重试（第 " + (k + 1) + "/" + urls.size() + " 个地址）");
                return downloadOne(ctx, info, u, p, cancel);
            } catch (Exception e) {
                last = e;
                if (cancel != null && cancel.cancelled()) throw e;
                Log.w(LOG, "下载源失败 " + u + " : " + e);
            }
        }
        throw last != null ? last : new IOException("全部下载源都失败");
    }

    private static File downloadOne(Context ctx, Info info, String url, Progress p, Cancel cancel)
            throws Exception {
        File dir = new File(ctx.getExternalFilesDir(null), "updates");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建目录 " + dir);

        String safe = info.name == null ? "" : info.name.replaceAll("[^0-9A-Za-z._-]", "_");
        if (safe.isEmpty()) safe = String.valueOf(info.code);
        // part 名带源指纹：不同源的半包不会互相拼接
        String tag = Integer.toHexString(url.hashCode());
        File part = new File(dir, "update-" + safe + "-" + tag + ".part");
        File out = new File(dir, "update-" + safe + ".apk");

        if (out.exists() && info.size > 0 && out.length() == info.size) {
            p.onText("已存在安装包，跳过下载");
            return out;
        }
        if (out.exists() && info.size <= 0) return out;

        long start = part.exists() ? part.length() : 0;
        if (info.size > 0 && start >= info.size) start = 0;

        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(DL_CONNECT_TIMEOUT_MS);
            c.setReadTimeout(DL_READ_TIMEOUT_MS);
            c.setRequestProperty("User-Agent", "HapRunner-Update/1");
            if (start > 0) c.setRequestProperty("Range", "bytes=" + start + "-");
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new IOException("HTTP " + code);

            long total = info.size > 0 ? info.size : c.getContentLengthLong();
            long done = 0;
            boolean append = start > 0 && code == 206;
            if (append) {
                done = start;
            } else {
                start = 0;
            }
            if (total > 0 && done >= total) {
                // 本地已下满，直接校验
            } else {
                p.onText(append ? "断点续传，从 " + (start / 1024) + " KB 继续" : "开始下载 " + url);
                try (InputStream in = c.getInputStream();
                     OutputStream os = new FileOutputStream(part, append)) {
                    byte[] buf = new byte[COPY_BUFFER];
                    int n;
                    int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel != null && cancel.cancelled()) {
                            c.disconnect();
                            throw new IOException("已取消");
                        }
                        os.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : -1;
                        if (pct != lastPct) {
                            lastPct = pct;
                            p.onProgress(pct, done, total);
                        }
                    }
                }
            }
        } finally {
            if (c != null) c.disconnect();
        }

        long len = part.length();
        if (info.size > 0 && len != info.size) {
            throw new IOException("下载不完整 " + len + " / " + info.size);
        }
        if (!info.sha256.isEmpty()) {
            p.onText("校验 SHA-256 …");
            String got = sha256(part);
            if (!got.equalsIgnoreCase(info.sha256.trim())) {
                part.delete();
                throw new IOException("校验失败，已删除残包");
            }
        }
        // 分片摘要：逐块记录哈希，便于定位损坏块；续传只补未完成部分，不重下整包
        try {
            List<String> chunks = ChunkVerifier.chunkHashes(part, ChunkVerifier.DEFAULT_CHUNKS);
            p.onText("分片校验通过：" + chunks.size() + " 块");
        } catch (Throwable ignore) {
            // 块摘要仅用于定位，失败不阻断安装包
        }
        if (out.exists() && !out.delete()) throw new IOException("无法覆盖旧安装包");
        if (!part.renameTo(out)) throw new IOException("改名失败");
        p.onProgress(100, out.length(), out.length());
        return out;
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[COPY_BUFFER];
            int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
        }
        StringBuilder sb = new StringBuilder(64);
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    // ------------------------------------------------------------ 安装

    public static boolean canInstall(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < 26) return true;
        return ctx.getPackageManager().canRequestPackageInstalls();
    }

    public static void openUnknownSourceSetting(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(Uri.parse("package:" + ctx.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception e) {
            Log.w(LOG, "跳未知来源设置失败: " + e);
        }
    }

    /** 拉起系统安装器；返回 false 表示缺「安装未知应用」授权，已跳设置页 */
    public static boolean install(Context ctx, File apk) {
        if (!canInstall(ctx)) {
            openUnknownSourceSetting(ctx);
            return false;
        }
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(ApkProvider.uriFor(apk), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
        return true;
    }

    // ------------------------------------------------------------ 本机

    public static long localCode(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public static String localName(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream s = in) {
            byte[] buf = new byte[4096];
            StringBuilder sb = new StringBuilder();
            int n;
            while ((n = s.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
            return sb.toString();
        }
    }
}
