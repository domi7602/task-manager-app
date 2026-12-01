# ProGuard-Regeln für CoreTask
-keepattributes *Annotation*
-dontwarn com.android.org.conscrypt.**
-keep class com.coretask.monitor.adb.AdbPairingReceiver { *; }
