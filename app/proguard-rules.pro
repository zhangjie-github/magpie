# jcifs-ng
-keep class jcifs.** { *; }
-dontwarn jcifs.**
# sshj / bouncycastle
-keep class net.schmizz.** { *; }
-keep class com.hierynomus.** { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
# okhttp
-dontwarn okhttp3.**
-dontwarn okio.**
