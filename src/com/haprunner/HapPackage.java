package com.haprunner;

import android.os.Build;

import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 任意 HAP 的解析结果（不依赖具体项目，纯按包结构解析）。
 */
public class HapPackage {

    /** 解析读取流式缓冲区字节数 */
    private static final int COPY_BUFFER = 8192;
    /** 探测 abc 文件头读取字节数 */
    private static final int HEADER_BYTES = 64;
    /** 单个 manifest/string/config 文本条目读入内存的上限（256KB），超出即拒绝，避免超大条目 OOM */
    private static final long MAX_TEXT_ENTRY_BYTES = 256L * 1024;

    public String name = "";
    /** 用户可读应用名（解析自 label / string.json）；为空时界面回退到包名末段或文件名 */
    public String appLabel = "";
    /** module/app 段声明的 label（可能是字面量或 $string:xxx 引用） */
    public String labelRef = "";
    public File file;
    public long size;
    public String sha = "";
    public String bundleName = "-";
    public String versionName = "-";
    public int versionCode = 0;
    public int minApi = 0;
    public int targetApi = 0;
    public String moduleName = EnginePaths.ENTRY;
    public String mainElement = "-";
    public String pagesProfile = "-";
    public String deviceTypes = "-";
    public final List<String> abilities = new ArrayList<>();
    public final List<String> extensionAbilities = new ArrayList<>();
    public final List<String> permissions = new ArrayList<>();
    /** 包内原生库 ABI（libs/<abi>/*.so 收集） */
    public final List<String> abis = new ArrayList<>();
    /** 声明依赖的模块 / HSP 名称 */
    public final List<String> dependencies = new ArrayList<>();
    /** abilities[].skills 内收集到的原始字符串（actions/entities/bundleName/uris 等），供 Kit 预检匹配 */
    public final List<String> skillStrings = new ArrayList<>();
    /** 预检命中：明确跨平台不支持的系统能力展示名 */
    public final List<String> kitUnsupported = new ArrayList<>();
    /** 预检命中：尚未验证的系统能力展示名 */
    public final List<String> kitUnverified = new ArrayList<>();
    /** 预检命中详情（展示名 / 类别 / 原因），供预检详情页逐项展示 */
    public final List<KitDependencyScanner.Hit> kitHits = new ArrayList<>();
    public String moduleType = "-";
    /** signed / unsigned / unknown */
    public String signature = "unknown";
    /** 签名证书指纹（SHA-256 摘要十六进制）；无签名包为 "-"，待解包证书条目提取 */
    public String certFingerprint = "-";
    public String abcVersion = "-";
    public int entryCount = 0;
    public int mediaCount = 0;
    public long abcSize = 0;
    public long resourcesIndexSize = 0;
    public String abcInfo = "-";
    /** abc 头细分判定码（OK / ABC_FORMAT_UNKNOWN / ABC_VERSION_TOO_OLD / BYTECODE_UNSUPPORTED） */
    public String abcVerdict = Verdict.OK;
    public String error = "";
    /** stage / fa */
    public String model = "stage";
    /** 包内条目最新修改时间（epoch ms，DOS 时间戳 2 秒精度），作为构建时间 */
    public long buildTime = 0;
    /** 文件级解剖结果：按标准布局归类的条目清单与类别汇总（不解析二进制内部） */
    public HapAnatomy anatomy;
    /** 编译 SDK / 发布类型 / 厂商 / 包类型 / 构建模式（module.json app 段） */
    public String compileSdkVersion = "-";
    public String compileSdkType = "-";
    public String apiReleaseType = "-";
    public String vendor = "-";
    public String bundleType = "-";
    public String buildMode = "-";
    /** 模块段虚拟机标识（ark13.0.1.0 等） */
    public String virtualMachine = "-";
    /** SHA-256 前 12 位短指纹，用于同名包区分 */
    public String shortSha = "-";

    public boolean isFaModel() {
        return "fa".equals(model);
    }

    /** 是否带可执行的 Stage 字节码 modules.abc */
    public boolean hasAbc() {
        return abcSize > 0;
    }

    /** 是否含可打开页面的页面 Ability */
    public boolean hasPageAbility() {
        return !abilities.isEmpty();
    }

    /** 是否为纯扩展包：只有 ExtensionAbility（后台服务/输入法/数据共享/卡片等），无页面 */
    public boolean isExtOnly() {
        return abilities.isEmpty() && !extensionAbilities.isEmpty();
    }

    /** 包内原生库 ABI 与本机支持 ABI 是否有交集（忽略大小写）；无 so 时视为不涉及 ABI 匹配 */
    private boolean abiMatchesDevice() {
        String[] deviceAbis = Build.SUPPORTED_ABIS;
        if (deviceAbis == null) {
            return true;
        }
        for (String d : deviceAbis) {
            for (String a : abis) {
                if (d != null && d.equalsIgnoreCase(a)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** HarmonyOS API 编码以 60000000 为基数（如 60000020 = API 20），与 Android SDK_INT 不是一套编号，不能直接比 */
    private static final int HARMONY_API_BASE = 60000000;

    /** 结构化判定：按固定顺序产出错误码结论，UI/日志/台账统一引用 */
    public Verdict computeVerdict() {
        if (error != null && !error.isEmpty()) {
            return Verdict.byCode(Verdict.UNRECOGNIZED, error);
        }
        if (isFaModel()) {
            return Verdict.byCode(Verdict.FA_UNSUPPORTED, null);
        }
        if (!hasAbc()) {
            return Verdict.byCode(Verdict.NO_ABC, null);
        }
        // abc 头细分：格式未知 / 版本过旧 / 读取失败兜底（判定码来自 probeAbc）
        if (!Verdict.OK.equals(abcVerdict)) {
            return Verdict.byCode(abcVerdict, abcInfo);
        }
        if (isExtOnly()) {
            String exts = extensionAbilities.isEmpty() ? null : String.join("、", extensionAbilities);
            return Verdict.byCode(Verdict.EXTENSION_ONLY, exts);
        }
        // deviceTypes：default 为通用类型，phone/default 均视为可在手机运行
        if (deviceTypes != null && deviceTypes.contains("[")
                && !deviceTypes.contains("phone") && !deviceTypes.contains("default")) {
            return Verdict.byCode(Verdict.DEVICE_MISMATCH, cleanDeviceTypes(deviceTypes));
        }
        if (!dependencies.isEmpty()) {
            return Verdict.byCode(Verdict.HSP_UNSUPPORTED, String.join("、", dependencies));
        }
        // 包内带原生库但与本机支持 ABI 无交集：属兼容缺失，不按安全拒绝处理
        if (!abis.isEmpty() && !abiMatchesDevice()) {
            return Verdict.byCode(Verdict.ABI_MISSING, String.join("、", abis));
        }
        if (!RuntimeProbe.isReady()) {
            return Verdict.byCode(Verdict.RUNTIME_MISSING, null);
        }
        if (!RuntimeManager.isAvailable(requiredRuntimeVersion())) {
            return Verdict.byCode(Verdict.RUNTIME_VERSION_MISSING, requiredRuntimeVersion());
        }
        // Kit 预检：命中明确不支持 / 未验证能力时给出警告标记（不硬拒，确认后仍可尝试拉起）
        if (!kitUnsupported.isEmpty()) {
            return Verdict.byCode(Verdict.KIT_UNSUPPORTED, String.join("、", kitUnsupported));
        }
        if (!kitUnverified.isEmpty()) {
            return Verdict.byCode(Verdict.KIT_UNVERIFIED, String.join("、", kitUnverified));
        }
        return Verdict.byCode(Verdict.OK, null);
    }

    /**
     * 设备 API 档位是否满足包的 minApi。
     * 仅当 minApi 为 Android 档位（小于 Harmony 编码基数）时与设备 SDK_INT 直接比较；
     * HarmonyOS 编码档位（60000000+）与 Android SDK_INT 不是一套编号，无法可靠映射，按放行处理。
     */
    public boolean deviceApiSufficient(int deviceApi) {
        if (minApi <= 0) {
            return true;
        }
        if (minApi >= HARMONY_API_BASE) {
            return true;
        }
        return minApi <= deviceApi;
    }

    /** 兼容旧调用：返回判定短文案；Android 档位 API 不足时给出明确提示 */
    public String compatVerdict(int deviceApi) {
        if (!deviceApiSufficient(deviceApi)) {
            return "设备 API 不足：需要 Android API " + minApi + "，当前 " + deviceApi;
        }
        return computeVerdict().summary;
    }

    private static String cleanDeviceTypes(String s) {
        if (s == null || s.isEmpty() || "-".equals(s)) {
            return "-";
        }
        return s.replace("[", "").replace("]", "").replace("\"", "").replace(",", "、").trim();
    }

    public static HapPackage parse(File hap) {
        HapPackage p = new HapPackage();
        p.file = hap;
        p.name = hap.getName();
        p.size = hap.length();
        try {
            p.sha = sha256(hap);
            p.shortSha = p.sha.length() >= 12 ? p.sha.substring(0, 12) : p.sha;
            try (ZipFile zip = new ZipFile(hap)) {
            p.anatomy = HapAnatomy.anatomize(zip);
            String moduleJson = null;
            String configJson = null;
            String stringJson = null;
            for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                ZipEntry ze = e.nextElement();
                if (ze.isDirectory()) {
                    continue;
                }
                p.entryCount++;
                String n = ze.getName();
                long et = ze.getTime();
                if (et > p.buildTime) {
                    p.buildTime = et;
                }
                if (n.equals("module.json")) {
                    moduleJson = read(zip.getInputStream(ze));
                } else if (n.equals("config.json")) {
                    configJson = read(zip.getInputStream(ze));
                } else if (n.replace('\\', '/').endsWith("element/string.json")) {
                    stringJson = read(zip.getInputStream(ze));
                } else if (n.endsWith(EnginePaths.ABC_REL)) {
                    p.abcSize = ze.getSize();
                    probeAbc(p, zip.getInputStream(ze));
                    p.abcVersion = p.abcInfo;
                } else if (n.endsWith("resources.index")) {
                    p.resourcesIndexSize = ze.getSize();
                } else if (n.startsWith("resources/")) {
                    p.mediaCount++;
                } else {
                    java.util.regex.Matcher m = SO_ABI.matcher(n);
                    if (m.matches()) {
                        String abi = m.group(1);
                        if (!p.abis.contains(abi)) {
                            p.abis.add(abi);
                        }
                    } else if (isSignatureEntry(n)) {
                        p.signature = "signed";
                    }
                }
            }
            if ("unknown".equals(p.signature)) {
                p.signature = "unsigned";
            }
            if (moduleJson != null) {
                p.model = "stage";
                p.fill(moduleJson);
            } else if (configJson != null) {
                p.model = "fa";
                p.fillFa(configJson);
            } else {
                p.error = "不是有效的 HarmonyOS 应用包";
            }
            p.appLabel = resolveAppLabel(p.labelRef, stringJson);
            }
        } catch (Exception e) {
            p.error = "解析失败：" + e;
        }
        return p;
    }

    private void fill(String json) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONObject app = root.optJSONObject("app");
            org.json.JSONObject mod = root.optJSONObject("module");
            if (app != null) {
                bundleName = app.optString("bundleName", "-");
                labelRef = app.optString("label", "");
                versionName = app.optString("versionName", "-");
                versionCode = app.optInt("versionCode", 0);
                minApi = app.optInt("minAPIVersion", 0);
                targetApi = app.optInt("targetAPIVersion", 0);
                compileSdkVersion = app.optString("compileSdkVersion", "-");
                compileSdkType = app.optString("compileSdkType", "-");
                apiReleaseType = app.optString("apiReleaseType", "-");
                vendor = app.optString("vendor", "-");
                bundleType = app.optString("bundleType", "-");
                buildMode = app.optString("buildMode", "-");
            }
            if (mod != null) {
                moduleName = mod.optString("name", EnginePaths.ENTRY);
                moduleType = mod.optString("type", "-");
                if (labelRef.isEmpty()) {
                    labelRef = mod.optString("label", "");
                }
                virtualMachine = mod.optString("virtualMachine", "-");
                mainElement = mod.optString("mainElement", "-");
                pagesProfile = mod.optString("pages", "-");
                deviceTypes = mod.optJSONArray("deviceTypes") != null ? mod.optJSONArray("deviceTypes").toString() : "-";
                org.json.JSONArray dep = mod.optJSONArray("dependencies");
                if (dep != null) {
                    for (int i = 0; i < dep.length(); i++) {
                        org.json.JSONObject d = dep.optJSONObject(i);
                        String raw = d != null ? d.optString("name", "") : String.valueOf(dep.opt(i));
                        String name = raw == null ? "" : raw;
                        if (!name.isEmpty() && !dependencies.contains(name)) {
                            dependencies.add(name);
                        }
                    }
                }
                org.json.JSONArray ab = mod.optJSONArray("abilities");
                if (ab != null) {
                    for (int i = 0; i < ab.length(); i++) {
                        org.json.JSONObject o = ab.optJSONObject(i);
                        if (o == null) continue;
                        String n = o.optString("name", "");
                        if (isValidName(n)) abilities.add(n);
                        collectSkillStrings(o.optJSONArray("skills"));
                    }
                }
                org.json.JSONArray ext = mod.optJSONArray("extensionAbilities");
                if (ext != null) {
                    for (int i = 0; i < ext.length(); i++) {
                        org.json.JSONObject o = ext.optJSONObject(i);
                        if (o == null) continue;
                        String n = o.optString("name", "");
                        if (isValidName(n)) extensionAbilities.add(n);
                    }
                }
                org.json.JSONArray pm = mod.optJSONArray("requestPermissions");
                if (pm != null) {
                    for (int i = 0; i < pm.length(); i++) {
                        org.json.JSONObject o = pm.optJSONObject(i);
                        String raw = o != null ? o.optString("name", "") : String.valueOf(pm.opt(i));
                        String n = raw == null ? "" : raw;
                        if (isValidName(n)) permissions.add(n);
                    }
                }
            }
            KitDependencyScanner.scan(this);
        } catch (Exception e) {
            error = "module.json 解析失败：" + e.getMessage();
        }
    }

    /** FA 模型（config.json）解析，兼容旧版 HAP */
    private void fillFa(String json) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONObject app = root.optJSONObject("app");
            org.json.JSONObject mod = root.optJSONObject("module");
            if (app != null) {
                bundleName = app.optString("bundleName", "-");
                labelRef = app.optString("label", "");
                org.json.JSONObject ver = app.optJSONObject("version");
                if (ver != null) {
                    versionName = ver.optString("name", "-");
                    versionCode = ver.optInt("code", 0);
                } else {
                    versionName = app.optString("versionName", "-");
                    versionCode = app.optInt("versionCode", 0);
                }
                minApi = app.optInt("minAPIVersion", 0);
                targetApi = app.optInt("targetAPIVersion", minApi);
            }
            if (mod != null) {
                moduleName = mod.optString("name", EnginePaths.ENTRY);
                mainElement = mod.optString("mainAbility", "-");
                org.json.JSONArray dev = mod.optJSONArray("deviceType");
                deviceTypes = dev != null ? dev.toString() : "-";
                org.json.JSONArray ab = mod.optJSONArray("abilities");
                if (ab != null) {
                    for (int i = 0; i < ab.length(); i++) {
                        org.json.JSONObject o = ab.optJSONObject(i);
                        if (o == null) continue;
                        String n = o.optString("name", "");
                        if (isValidName(n)) abilities.add(n);
                    }
                }
                org.json.JSONArray pm = mod.optJSONArray("reqPermissions");
                if (pm != null) {
                    for (int i = 0; i < pm.length(); i++) {
                        org.json.JSONObject o = pm.optJSONObject(i);
                        String n = o != null ? o.optString("name", "") : pm.optString(i, "");
                        if (isValidName(n)) permissions.add(n);
                    }
                }
            }
        } catch (Exception e) {
            error = "config.json 解析失败：" + e.getMessage();
        }
    }

    public String primaryAbility() {
        if (abilities.isEmpty()) {
            return mainElement;
        }
        if (mainElement != null && !mainElement.isEmpty() && !"-".equals(mainElement)) {
            for (String ab : abilities) {
                if (mainElement.equals(ab) || shortName(mainElement).equals(shortName(ab))) {
                    return ab;
                }
            }
        }
        return abilities.get(0);
    }

    /** 取全限定名最后一段（类名），用于短名归一匹配 */
    private static String shortName(String name) {
        if (name == null) {
            return "";
        }
        int idx = name.lastIndexOf('.');
        return idx >= 0 ? name.substring(idx + 1) : name;
    }

    /**
     * 名称段是否合法：非空、非占位符 "-"、不含空白与 instanceName 分隔符冒号。
     * 不规整包常把 ability/权限名写成 null、空串或 "-"，这类段不能进引擎实例名。
     */
    private static boolean isValidName(String n) {
        if (n == null) return false;
        String t = n.trim();
        if (t.isEmpty() || "-".equals(t)) return false;
        if (t.indexOf(' ') >= 0 || t.indexOf('\t') >= 0 || t.indexOf('\n') >= 0) return false;
        if (t.indexOf(':') >= 0) return false;
        return true;
    }

    /** 递归收集 skills 数组里所有字符串值（actions/entities/bundleName/uris 等），供 Kit 预检匹配 */
    private void collectSkillStrings(org.json.JSONArray arr) {
        if (arr == null) {
            return;
        }
        for (int i = 0; i < arr.length(); i++) {
            Object o = arr.opt(i);
            if (o instanceof org.json.JSONObject) {
                collectSkillObject((org.json.JSONObject) o);
            } else if (o != null) {
                addSkillString(String.valueOf(o));
            }
        }
    }

    private void collectSkillObject(org.json.JSONObject o) {
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            Object v = o.opt(k);
            if (v instanceof org.json.JSONArray) {
                collectSkillStrings((org.json.JSONArray) v);
            } else if (v instanceof org.json.JSONObject) {
                collectSkillObject((org.json.JSONObject) v);
            } else if (v != null) {
                addSkillString(String.valueOf(v));
            }
        }
    }

    private void addSkillString(String s) {
        if (isValidName(s) && !skillStrings.contains(s)) {
            skillStrings.add(s);
        }
    }

    public String instanceName() {
        return bundleName + ":" + moduleName + ":" + primaryAbility() + ":";
    }

    /**
     * 拉起前要素校验：返回不可启动的原因；null 表示包名/模块名/主 Ability 名称均合法。
     * 不规整包常缺这些段或写成占位符，提前在 UI 层拦下，避免把非法实例名送进引擎导致宿主进程闪退。
     */
    public String launchIssue() {
        if (!isValidName(bundleName)) return "包名（bundleName）缺失或不合法";
        if (!isValidName(moduleName)) return "模块名（moduleName）缺失或不合法";
        if (!isValidName(primaryAbility())) return "页面 Ability 名称缺失或不合法";
        return null;
    }

    /**
     * 解包存储键：包名 + 模块名 + 短哈希前 8 位。
     * 不同 HAP（含同名不同构建）落到各自隔离目录，互不覆盖，也不碰内置基准模块树。
     */
    public String storageKey() {
        String h = shortSha.length() >= 8 ? shortSha.substring(0, 8) : shortSha;
        return safeKey(bundleName) + "_" + safeKey(moduleName) + "_" + safeKey(h);
    }

    /** 解包目录相对 arkui-x 根的前缀（供引擎路径注入） */
    public String relPath() {
        return "arkui-x/ext/" + storageKey();
    }

    /** 该 HAP 所需的运行时版本号：优先编译 SDK 版本，缺失时回退虚拟机标识 */
    public String requiredRuntimeVersion() {
        if (compileSdkVersion != null && !compileSdkVersion.isEmpty() && !"-".equals(compileSdkVersion)) {
            return compileSdkVersion;
        }
        return virtualMachine != null ? virtualMachine : "-";
    }

    private static String safeKey(String s) {
        if (s == null || s.isEmpty()) {
            return "unknown";
        }
        return s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public String brief() {
        return versionLabel() + "  ·  " + (size / 1024) + " KB";
    }

    /**
     * 解析用户可读应用名：优先 module/app 段的字面 label；若为 $string:xxx 引用则查 string.json；
     * 都取不到时返回空串，由界面回退到包名末段或文件名。
     */
    private static String resolveAppLabel(String label, String stringJson) {
        if (label == null) {
            return "";
        }
        label = label.trim();
        if (label.isEmpty()) {
            return "";
        }
        if (label.startsWith("$string:")) {
            String key = label.substring("$string:".length());
            String literal = lookupStringResource(stringJson, key);
            return literal == null ? "" : literal;
        }
        // 直接写死的名字（去掉可能的引号）
        return label.replace("\"", "").trim();
    }

    /** 从 resources/base/element/string.json 按 name 取 value；取不到返回 null */
    private static String lookupStringResource(String stringJson, String key) {
        if (stringJson == null || key == null || key.isEmpty()) {
            return null;
        }
        try {
            org.json.JSONObject root = new org.json.JSONObject(stringJson);
            org.json.JSONObject res = root.optJSONObject("string");
            if (res == null) {
                return null;
            }
            if (res.has(key)) {
                return res.optString(key, "");
            }
            org.json.JSONArray arr = res.optJSONArray(key);
            if (arr != null && arr.length() > 0) {
                return arr.optJSONObject(0).optString("value", "");
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 界面展示名：优先可读 Label，其次包名末段，最后文件名（去扩展名） */
    public String displayName() {
        if (appLabel != null && !appLabel.isEmpty()) {
            return appLabel;
        }
        if (bundleName != null && !bundleName.isEmpty() && !"-".equals(bundleName)) {
            int dot = bundleName.lastIndexOf('.');
            String tail = dot >= 0 ? bundleName.substring(dot + 1) : bundleName;
            if (!tail.isEmpty()) {
                return tail;
            }
        }
        String fn = name == null ? "" : name;
        int dot2 = fn.lastIndexOf('.');
        return dot2 > 0 ? fn.substring(0, dot2) : fn;
    }

    /** 版本显示：versionName (versionCode)，缺项时回退到可用字段 */
    public String versionLabel() {
        boolean hasName = versionName != null && !versionName.isEmpty() && !"-".equals(versionName);
        if (!hasName && versionCode <= 0) {
            return "-";
        }
        if (!hasName) {
            return String.valueOf(versionCode);
        }
        return versionCode > 0 ? versionName + " (" + versionCode + ")" : versionName;
    }

    /** 构建时间（包内条目时间戳最大值），格式 yyyy-MM-dd HH:mm；无时间戳时返回 - */
    public String buildTimeLabel() {
        if (buildTime <= 0) {
            return "-";
        }
        java.text.SimpleDateFormat sdf =
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
        return sdf.format(new java.util.Date(buildTime));
    }

    /** 内部指纹：字节码体积 + 条目数 + 短哈希，用于同名包区分 */
    public String internalFingerprint() {
        return "abc " + (abcSize / 1024) + " KB · " + entryCount + " 条目 · " + shortSha;
    }

    /** API 版本号显示：HarmonyOS 编码换算为 API level，否则按 Android API 显示 */
    public String apiLabel(int v) {
        if (v <= 0) {
            return "-";
        }
        return v >= HARMONY_API_BASE ? "HarmonyOS API " + (v - HARMONY_API_BASE) : "Android API " + v;
    }

    /** 匹配 libs/<abi>/libxxx.so（或 <module>/libs/<abi>/libxxx.so） */
    private static final java.util.regex.Pattern SO_ABI =
            java.util.regex.Pattern.compile("(?:^|/)libs/([^/]+)/(.+\\.so)$");

    private static boolean isSignatureEntry(String n) {
        String l = n.toLowerCase();
        return l.matches(".*\\.(p7b|sig|rsa|dsa|ec|cert|pem|x509)$");
    }

    // ---------------------------------------------------------------- utils

    private static String read(InputStream in) throws Exception {
        return read(in, MAX_TEXT_ENTRY_BYTES);
    }

    private static String read(InputStream in, long limit) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[COPY_BUFFER];
        long total = 0;
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > limit) {
                    throw new java.io.IOException("条目超过大小上限 " + limit + " 字节");
                }
                bos.write(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    /** 读 abc 文件头：校验魔数与 record 头结构，抽取格式代标识，回填 abcInfo/abcVerdict */
    private static void probeAbc(HapPackage p, InputStream in) {
        try {
            byte[] head = new byte[HEADER_BYTES];
            int n = in.read(head);
            in.close();
            if (n <= 0) {
                p.abcInfo = "(空)";
                p.abcVerdict = Verdict.ABC_FORMAT_UNKNOWN;
                return;
            }
            String ascii = new String(head, 0, n, "ISO-8859-1");
            if (!ascii.startsWith("PANDA")) {
                p.abcInfo = "未知格式（魔数不符）";
                p.abcVerdict = Verdict.ABC_FORMAT_UNKNOWN;
                return;
            }
            // header-size 字段（offset 32，LE u32）应落在合理区间；越界视为结构无法识别
            int hdrOff = le32(head, 32, n);
            if (n >= 36 && (hdrOff < 16 || hdrOff > 4096)) {
                p.abcInfo = "未知格式（头结构异常 hdr=" + hdrOff + "）";
                p.abcVerdict = Verdict.ABC_FORMAT_UNKNOWN;
                return;
            }
            // record 格式代标识（offset 28，LE u32），记入信息供台账/版本比对
            int fmt = le32(head, 28, n);
            if (fmt <= 0) {
                p.abcInfo = "版本过旧（fmt=" + fmt + "）";
                p.abcVerdict = Verdict.ABC_VERSION_TOO_OLD;
                return;
            }
            p.abcInfo = "PANDA 字节码 fmt=" + fmt + (hdrOff > 0 ? " hdr=" + hdrOff : "");
            p.abcVerdict = Verdict.OK;
        } catch (Exception e) {
            p.abcInfo = "读取失败";
            p.abcVerdict = Verdict.BYTECODE_UNSUPPORTED;
        }
    }

    /** 小端读 u32；越界或不足 4 字节返回 -1 */
    private static int le32(byte[] head, int off, int n) {
        if (off < 0 || off + 4 > n) {
            return -1;
        }
        return (head[off] & 0xff)
                | ((head[off + 1] & 0xff) << 8)
                | ((head[off + 2] & 0xff) << 16)
                | ((head[off + 3] & 0xff) << 24);
    }

    public static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[COPY_BUFFER];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
