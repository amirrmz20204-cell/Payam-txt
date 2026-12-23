# Keep cryptographic providers and native JNI bindings intact
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

-keep class org.signal.libsignal.** { *; }
-keep class org.signal.client.** { *; }
-dontwarn org.signal.**

-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }

-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keepclassmembers class com.example.core.transport.nostr.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
