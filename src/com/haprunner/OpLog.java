package com.haprunner;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 操作日志：在应用私有目录环形记录关键交互，仅保存在本机，不联网、不上传。
 * 只有用户主动点「导出运行日志」时，才会随系统分享面板带走。
 */
public final class OpLog {

    private static final String FILE = "oplog.json";
    /** 环形上限：超出后丢弃最旧的记录 */
    private static final int MAX = 500;
    /** 读取旧日志文件的字节上限 */
    private static final int READ_CAP_BYTES = 256 * 1024;
    private static final int READ_CHUNK = 16384;
    private static final Object LOCK = new Object();

    public static final class Entry {
        public final long time;
        public final String tag;
        public final String msg;

        Entry(long time, String tag, String msg) {
            this.time = time;
            this.tag = tag;
            this.msg = msg;
        }

        public String timeLabel() {
            SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
            return f.format(new Date(time));
        }
    }

    private OpLog() {
    }

    /** 记录一条操作；失败静默，不影响主流程。 */
    public static void record(Context ctx, String tag, String msg) {
        if (ctx == null) {
            return;
        }
        try {
            List<Entry> all = load(ctx);
            all.add(0, new Entry(System.currentTimeMillis(), safe(tag), safe(msg)));
            while (all.size() > MAX) {
                all.remove(all.size() - 1);
            }
            persist(ctx, all);
        } catch (Throwable ignored) {
        }
    }

    /** 最近记录，新→旧。 */
    public static List<Entry> list(Context ctx) {
        return load(ctx);
    }

    public static void clear(Context ctx) {
        try {
            File f = file(ctx);
            if (f.exists()) {
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 导出用纯文本，新→旧。 */
    public static String toText(Context ctx) {
        List<Entry> all = load(ctx);
        if (all.isEmpty()) {
            return "（无）\n";
        }
        StringBuilder sb = new StringBuilder();
        for (Entry e : all) {
            sb.append(e.timeLabel()).append(" [").append(e.tag).append("] ").append(e.msg).append('\n');
        }
        return sb.toString();
    }

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE);
    }

    private static List<Entry> load(Context ctx) {
        synchronized (LOCK) {
            List<Entry> out = new ArrayList<>();
            File f = file(ctx);
            if (!f.exists()) {
                return out;
            }
            try (FileInputStream in = new FileInputStream(f)) {
                java.io.ByteArrayOutputStream acc = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[READ_CHUNK];
                long total = 0;
                int m;
                while ((m = in.read(chunk)) > 0) {
                    total += m;
                    if (total > READ_CAP_BYTES) {
                        m = (int) (READ_CAP_BYTES - (total - m));
                        if (m > 0) {
                            acc.write(chunk, 0, m);
                        }
                        break;
                    }
                    acc.write(chunk, 0, m);
                }
                String s = acc.toString("UTF-8").trim();
                if (s.isEmpty()) {
                    return out;
                }
                JSONArray arr = new JSONArray(s);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    out.add(new Entry(o.optLong("t"), o.optString("tag", ""), o.optString("msg", "")));
                }
            } catch (Throwable ignored) {
            }
            return out;
        }
    }

    private static void persist(Context ctx, List<Entry> all) throws Exception {
        synchronized (LOCK) {
            JSONArray arr = new JSONArray();
            for (Entry e : all) {
                JSONObject o = new JSONObject();
                o.put("t", e.time);
                o.put("tag", e.tag);
                o.put("msg", e.msg);
                arr.put(o);
            }
            try (FileOutputStream out = new FileOutputStream(file(ctx))) {
                out.write(arr.toString().getBytes("UTF-8"));
            }
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
