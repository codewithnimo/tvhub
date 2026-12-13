# TV Hub release (R8). The libraries used (Compose, Media3, OkHttp, coroutines) ship their own
# consumer rules; only OkHttp's optional TLS providers need silencing.
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
# Accessibility service is referenced from the manifest only.
-keep class home.tvhub.HubService { *; }
