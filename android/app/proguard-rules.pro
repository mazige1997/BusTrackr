# JNI 入口不能被裁剪或改名
-keepclasseswithmembernames class * {
    native <methods>;
}
-keep class com.bustrackr.app.core.RustBridge { *; }

# Compose 运行时
-dontwarn androidx.compose.**
-dontwarn kotlinx.coroutines.**
