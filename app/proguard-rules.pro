# Sigstore's library finds these by name or by reflection, so R8 cannot see that they are used.
-keep class dev.sigstore.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessage { *; }
-keep class * extends com.google.protobuf.GeneratedMessage$Builder { *; }
-keep class * implements com.google.protobuf.ProtocolMessageEnum { *; }

# Its HTTP client finds the fields for headers by their annotations and generic types, and their
# setters by name.
-keepattributes RuntimeVisibleAnnotations,Signature
-keep class com.google.api.client.http.HttpHeaders { *; }

# Parts of its dependencies that do not exist on Android, or that :packslip leaves out because they
# are only used for signing.
-dontwarn com.google.api.client.auth.**
-dontwarn com.google.api.client.extensions.**
-dontwarn com.sun.net.httpserver.**
-dontwarn io.grpc.netty.shaded.**
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
-dontwarn org.brotli.dec.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.impl.**

# Annotations that were only needed to compile it.
-dontwarn org.immutables.**
