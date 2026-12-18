-dontobfuscate
-keepattributes Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# SMBJ, Rapid7 DCERPC, MBassy event bus, and SLF4J
-keep class com.hierynomus.** { *; }
-keep class com.rapid7.** { *; }
-keep class net.engio.mbassy.** { *; }
-keep class org.slf4j.** { *; }
-keep class uk.uuid.slf4j.** { *; }
-dontwarn com.hierynomus.**
-dontwarn com.rapid7.**
-dontwarn net.engio.mbassy.**
-dontwarn org.slf4j.**
-dontwarn javax.naming.**
-dontwarn javax.security.**

# Keep BouncyCastle intact so no SMB2/SMB3/NTLM crypto reflection can fail at runtime
-keep class * extends java.security.Provider { *; }
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Keep Media3 & app data/playback classes
-keep class androidx.media3.** { *; }
-keep class com.example.data.** { *; }
-keep class com.example.playback.** { *; }
-keep class com.example.smb.** { *; }
