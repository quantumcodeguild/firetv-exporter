# Keep JmDNS classes if ProGuard/R8 is later enabled
-keep class javax.jmdns.** { *; }
-dontwarn javax.jmdns.**
