package com.haprunner;

/**
 * ArkUI-X 引擎约定路径段（宿主 src 与运行时 host-runtime 共用）。
 *
 * 集中定义避免同一目录名/相对路径在多处写死后不一致；普通 Java 常量，不引用任何 ohos.* 类型，
 * lite 精简包编译不受影响。
 */
public final class EnginePaths {

    private EnginePaths() {
    }

    /** filesDir 下引擎根目录名 */
    public static final String ROOT = "arkui-x";
    /** 外部 HAP 隔离解包子目录名（ROOT/EXT/<key>） */
    public static final String EXT = "ext";
    /** 默认模块名：外部包未带模块名时回退到此 */
    public static final String ENTRY = "entry";
    /** 模块内字节码文件相对路径（模块目录下） */
    public static final String ABC_REL = "ets/modules.abc";
    /** 注册原生模块时传给引擎的 abc 相对路径（带 ./ 前缀） */
    public static final String ABC_REGISTRY_PATH = "./ets/modules.abc";
    /** 默认模块树相对引擎根的路径（ROOT/ENTRY），用于 assetsRelPath */
    public static final String ENTRY_REL = ROOT + "/" + ENTRY;
    /** 隔离目录相对引擎根的路径（ROOT/EXT），用于 assetsRelPath 默认值 */
    public static final String EXT_REL = ROOT + "/" + EXT;
    /** HAP 文件扩展名 */
    public static final String HAP_EXT = ".hap";
}
