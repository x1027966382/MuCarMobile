# R8 混淆/压缩规则（开启 minify + shrinkResources 后生效）。
# 原则：只 keep 真正靠反射/JNI/系统回调进入的代码，其余让 R8 自由裁剪改名；
# Media3 / Compose / AndroidX 自带 consumer rules，这里只补本项目特有部分。

# Media3：consumer rules 已覆盖 ExoPlayer/渲染器，这里仅消警告
-dontwarn androidx.media3.**

# QuickJS JNI（dokar3 quickjs-kt）：native 方法与回调接口靠 JNI 按名查找，
# 改名即 UnsatisfiedLinkError / 回调失效，整包 keep。
-keep class io.github.dokar3.quickjs.** { *; }
-dontwarn io.github.dokar3.quickjs.**

# 液态玻璃（AGSL shader 字符串 + 反射探测 RenderEffect 能力）
-keep class io.github.fletchmckee.liquid.** { *; }
-dontwarn io.github.fletchmckee.liquid.**

# 小米焦点通知：反射 android.os.SystemProperties（系统类，不混淆但消警告）
-dontwarn android.os.SystemProperties

# App 自身：Manifest 组件（Activity/Service/Receiver/Provider）由 aapt 自动 keep；
# 通知/小部件/媒体按钮的 PendingIntent 目标同理。数据类只走 org.json 手工
# 序列化（字段名是 JSON key 字符串字面量），不依赖反射字段名，无需 keep。
# 枚举经 valueOf/ordinal 持久化的地方保留枚举名，避免改名后旧数据对不上。
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# 保留行号便于崩溃日志定位（不保留源码文件名以外的信息）
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
