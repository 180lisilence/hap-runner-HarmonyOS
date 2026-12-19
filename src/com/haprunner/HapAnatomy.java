package com.haprunner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 文件级 HAP 解剖器：只按标准包布局给每个文件归类、说明用途，
 * 不逆向 abc / resources.index 二进制内部格式，不做反汇编。
 *
 * 纯 Java 实现，不引用 ohos.* 类型，宿主侧与离线脚本均可复用。
 * 分类结果按固定顺序保留，便于详情页逐类展示。
 */
public class HapAnatomy {

    /** 条目：路径 / 大小 / 归类 */
    public static class EntryItem {
        public final String path;
        public final long size;
        public final String category;

        EntryItem(String path, long size, String category) {
            this.path = path;
            this.size = size;
            this.category = category;
        }
    }

    /** 类别：名称 / 用途说明 / 条目计数与体积汇总 */
    public static class Category {
        public final String key;
        public final String label;
        public final String purpose;
        public int count;
        public long totalBytes;
        public final List<EntryItem> entries = new ArrayList<>();

        Category(String key, String label, String purpose) {
            this.key = key;
            this.label = label;
            this.purpose = purpose;
        }
    }

    // ---- 类别 key ----
    public static final String C_MODULE_JSON = "module_json";
    public static final String C_CONFIG_JSON = "config_json";
    public static final String C_ABC = "abc";
    public static final String C_RES_INDEX = "res_index";
    public static final String C_NATIVE = "native";
    public static final String C_IMAGE = "image";
    public static final String C_MEDIA = "media";
    public static final String C_ELEMENT_RES = "element_res";
    public static final String C_PROFILE = "profile";
    public static final String C_SIGNATURE = "signature";
    public static final String C_OTHER_JSON = "other_json";
    public static final String C_OTHER = "other";

    private static final Map<String, Category> CATEGORY_DEFS = new LinkedHashMap<>();

    static {
        def(C_MODULE_JSON, "模块清单", "声明包名、版本、入口能力、权限、设备类型等模块信息（Stage 模型主配置）");
        def(C_CONFIG_JSON, "旧版 FA 配置", "旧版 FA 模型应用配置，作用同 module.json");
        def(C_ABC, "方舟字节码", "ArkTS 编译后的方舟字节码（modules.abc），是应用真正执行的代码");
        def(C_RES_INDEX, "资源索引表", "resources.index，运行时按名称/编号查找图片、文案等资源的索引");
        def(C_NATIVE, "原生库", "编译好的 C/C++ 原生库（.so），按 CPU 架构分目录存放");
        def(C_IMAGE, "图片资源", "图标、插画、截图等图片素材");
        def(C_MEDIA, "音视频资源", "音频、视频等媒体素材");
        def(C_ELEMENT_RES, "元素资源定义", "界面文案、颜色、布尔/数值等 element 资源定义");
        def(C_PROFILE, "页面路由/能力配置", "页面路由表、能力 profile 等运行配置");
        def(C_SIGNATURE, "签名证书", "包签名证书/签名块，用于校验包完整性与来源");
        def(C_OTHER_JSON, "其他配置/数据", "其他 JSON 配置或数据文件");
        def(C_OTHER, "未识别文件", "未按标准布局识别的文件");
    }

    private static void def(String key, String label, String purpose) {
        CATEGORY_DEFS.put(key, new Category(key, label, purpose));
    }

    private static final List<String> IMAGE_EXT = list("png", "jpg", "jpeg", "webp", "svg", "gif", "bmp", "ico", "heic");
    private static final List<String> MEDIA_EXT = list("mp3", "mp4", "wav", "ogg", "m4a", "flac", "aac", "mov", "webm", "mkv");
    private static final List<String> SIGN_EXT = list("p7b", "sig", "cert", "cer", "rsa", "dsa", "ec", "pem", "x509");

    private static List<String> list(String... xs) {
        List<String> l = new ArrayList<>();
        for (String x : xs) {
            l.add(x);
        }
        return l;
    }

    public final List<EntryItem> entries = new ArrayList<>();
    public final Map<String, Category> byCategory = new LinkedHashMap<>();
    public long totalBytes;

    /** 解剖整个 HAP；读取异常时返回已收集到的部分，不抛到判定层。 */
    public static HapAnatomy anatomize(ZipFile zip) {
        HapAnatomy a = new HapAnatomy();
        if (zip == null) {
            return a;
        }
        try {
            for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry ze = e.nextElement();
                if (ze.isDirectory()) {
                    continue;
                }
                String path = ze.getName().replace('\\', '/');
                long size = ze.getSize() >= 0 ? ze.getSize() : 0L;
                a.add(path, size, classify(path));
            }
        } catch (Exception ignored) {
            // 遍历/读取失败兜底：保留已收集条目
        }
        return a;
    }

    private void add(String path, long size, String category) {
        EntryItem item = new EntryItem(path, size, category);
        entries.add(item);
        totalBytes += size;
        Category c = byCategory.computeIfAbsent(category, k -> {
            Category tpl = CATEGORY_DEFS.get(k);
            return new Category(k, tpl.label, tpl.purpose);
        });
        c.count++;
        c.totalBytes += size;
        c.entries.add(item);
    }

    /** 按路径/扩展名/所在目录归类；不解析文件内容。 */
    public static String classify(String rawPath) {
        if (rawPath == null) {
            return C_OTHER;
        }
        String p = rawPath.replace('\\', '/');
        String lower = p.toLowerCase();
        String name = p.substring(p.lastIndexOf('/') + 1);

        if (p.equals("module.json")) {
            return C_MODULE_JSON;
        }
        if (p.equals("config.json")) {
            return C_CONFIG_JSON;
        }
        if (lower.endsWith("resources.index")) {
            return C_RES_INDEX;
        }
        if (lower.endsWith(".so") && lower.contains("/libs/")) {
            return C_NATIVE;
        }
        String ext = ext(name);
        if (SIGN_EXT.contains(ext)) {
            return C_SIGNATURE;
        }
        if (IMAGE_EXT.contains(ext)) {
            return C_IMAGE;
        }
        if (MEDIA_EXT.contains(ext)) {
            return C_MEDIA;
        }
        if (lower.contains("/element/") && lower.endsWith(".json")) {
            return C_ELEMENT_RES;
        }
        if (lower.contains("/profile/") && lower.endsWith(".json")) {
            return C_PROFILE;
        }
        if (lower.endsWith(".so")) {
            return C_NATIVE;
        }
        if (lower.endsWith(".json")) {
            return C_OTHER_JSON;
        }
        if (lower.endsWith("modules.abc") || lower.contains("/ets/")) {
            return C_ABC;
        }
        return C_OTHER;
    }

    private static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase();
    }

    /** 某类别条目数；未出现返回 0。 */
    public int countOf(String category) {
        Category c = byCategory.get(category);
        return c == null ? 0 : c.count;
    }

    /** 某类别总体积；未出现返回 0。 */
    public long bytesOf(String category) {
        Category c = byCategory.get(category);
        return c == null ? 0L : c.totalBytes;
    }

    /**
     * 人话概述：包由哪些部分构成、各部分多少/多大，缺什么关键件。
     * 详情页与离线报告共用这份文案。
     */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        if (entries.isEmpty()) {
            return "包内未识别到文件条目。";
        }
        List<String> parts = new ArrayList<>();
        appendPart(parts, C_ABC, "可执行字节码");
        appendPart(parts, C_NATIVE, "原生库");
        appendPart(parts, C_IMAGE, "图片");
        appendPart(parts, C_MEDIA, "音视频");
        appendPart(parts, C_ELEMENT_RES, "元素资源");
        appendPart(parts, C_PROFILE, "路由/能力配置");
        appendPart(parts, C_OTHER_JSON, "其他配置/数据");
        appendPart(parts, C_SIGNATURE, "签名证书");
        appendPart(parts, C_OTHER, "其他文件");
        sb.append(String.join("；", parts));

        List<String> missing = new ArrayList<>();
        if (countOf(C_ABC) == 0) {
            missing.add("未带可执行字节码");
        }
        if (countOf(C_RES_INDEX) == 0) {
            missing.add("未带资源索引表");
        }
        if (!missing.isEmpty()) {
            sb.append("。注意：").append(String.join("、", missing));
        }
        return sb.toString();
    }

    private void appendPart(List<String> out, String category, String label) {
        int n = countOf(category);
        if (n <= 0) {
            return;
        }
        long kb = bytesOf(category) / 1024;
        out.add(label + " " + n + " 项（" + kb + " KB）");
    }

    /** 供详情页逐类列出：类别名 ×N（共 KB）+ 用途说明。 */
    public List<Category> categoriesInOrder() {
        List<Category> out = new ArrayList<>();
        for (String key : CATEGORY_DEFS.keySet()) {
            Category c = byCategory.get(key);
            if (c != null && c.count > 0) {
                out.add(c);
            }
        }
        // 兜底：出现了定义表之外的类别（理论上不会）
        for (Category c : byCategory.values()) {
            if (!CATEGORY_DEFS.containsKey(c.key)) {
                out.add(c);
            }
        }
        return out;
    }
}
