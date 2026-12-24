package com.haprunner;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.List;

/**
 * 更新源质量统计：记录每个源最近探测/下载的成功率与平均耗时，供探测结果按质量排序。
 *
 * 分数 = 成功率 / (平均耗时 + 1)，成功率越高、耗时越短，排名越前。
 * 回退：把 {@link #QUALITY_SORT_ENABLED} 置 false，排序退化为原顺序（不按质量加权）；
 * 统计数据只存在本机 SharedPreferences，不影响清单与下载主流程。
 */
public final class SourceQuality {

    private static final String TAG = "HAPRUNNER";
    private static final String PREFS = "hap_runner";
    private static final String KEY = "src_quality";
    /** record 读-改-写整体加锁，避免并发记录相互覆盖。 */
    private static final Object LOCK = new Object();

    /** 总开关：false 时不做质量加权排序 */
    public static boolean QUALITY_SORT_ENABLED = true;

    /** 单源累计样本 */
    static final class Stat {
        int ok;
        int fail;
        long avgMs;
    }

    private SourceQuality() {
    }

    /** 记录一次源探测结果；耗时按滑动平均更新。 */
    public static void record(Context ctx, String url, boolean ok, long costMs) {
        if (ctx == null || url == null || url.isEmpty()) {
            return;
        }
        try {
            synchronized (LOCK) {
                JSONObject all = read(ctx);
                JSONObject node = all.optJSONObject(url);
                Stat st = new Stat();
                if (node != null) {
                    st.ok = node.optInt("ok", 0);
                    st.fail = node.optInt("fail", 0);
                    st.avgMs = node.optLong("avgMs", 0);
                }
                int n = st.ok + st.fail;
                if (ok) {
                    st.ok++;
                } else {
                    st.fail++;
                }
                if (costMs > 0) {
                    st.avgMs = n == 0 ? costMs : (st.avgMs * n + costMs) / (n + 1);
                }
                JSONObject out = new JSONObject();
                out.put("ok", st.ok);
                out.put("fail", st.fail);
                out.put("avgMs", st.avgMs);
                all.put(url, out);
                write(ctx, all);
            }
        } catch (Throwable t) {
            Log.w(TAG, "SourceQuality.record failed: " + t.getMessage());
        }
    }

    /** 计算源质量分数；无样本给中性分 1.0，避免新源排到最末。 */
    public static double score(Context ctx, String url) {
        if (ctx == null || url == null || url.isEmpty()) {
            return 1.0;
        }
        try {
            JSONObject node = read(ctx).optJSONObject(url);
            if (node == null) {
                return 1.0;
            }
            int ok = node.optInt("ok", 0);
            int fail = node.optInt("fail", 0);
            int n = ok + fail;
            if (n == 0) {
                return 1.0;
            }
            double rate = (double) ok / n;
            long avgMs = Math.max(1, node.optLong("avgMs", 1));
            return rate * 1000.0 / avgMs;
        } catch (Throwable t) {
            return 1.0;
        }
    }

    /**
     * 对成功源按质量分数降序排序（原地排序）。开关关闭时保持原顺序。
     */
    public static void rank(Context ctx, List<UpdateChecker.SourceState> states) {
        if (!QUALITY_SORT_ENABLED || states == null || states.size() <= 1) {
            return;
        }
        java.util.Collections.sort(states, (a, b) -> {
            double sa = a.ok ? score(ctx, a.url) : -1;
            double sb = b.ok ? score(ctx, b.url) : -1;
            return Double.compare(sb, sa);
        });
    }

    private static JSONObject read(Context ctx) throws Exception {
        String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}");
        if (s == null || s.isEmpty()) {
            return new JSONObject();
        }
        return new JSONObject(s);
    }

    private static void write(Context ctx, JSONObject all) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, all.toString()).apply();
    }

    /** 清空全部源质量统计（排查用） */
    public static void clear(Context ctx) {
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply();
        }
    }

    /** 调试用：列出当前各源样本数 */
    public static String dump(Context ctx) {
        try {
            JSONObject all = read(ctx);
            StringBuilder sb = new StringBuilder();
            Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject n = all.optJSONObject(k);
                if (n != null) {
                    sb.append(k).append(" ok=").append(n.optInt("ok", 0))
                            .append(" fail=").append(n.optInt("fail", 0))
                            .append(" avgMs=").append(n.optLong("avgMs", 0)).append("\n");
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
