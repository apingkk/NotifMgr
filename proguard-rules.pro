# Shizuku / Sui：AIDL 生成的 Binder 接口靠类名反射，R8 不能改名/裁剪
-keep class moe.shizuku.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class rikka.sui.** { *; }

# 我们的组件（Activity / Service / Provider / Receiver）由系统按类名实例化，
# manifest 里的类 R8 会自动 keep，这里只是把整个包保住，方便 logcat / 崩溃栈直接看类名。
-keepnames class com.eta.notifmgr.**

# 动态加载的通知监听器回调（framework 通过 interface 调用，不需要额外 keep）
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
