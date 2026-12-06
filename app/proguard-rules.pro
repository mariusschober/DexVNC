# JNI: native code calls these by name.
-keep class io.github.mariusschober.dexvnc.session.NativeSession { *; }
-keep interface io.github.mariusschober.dexvnc.session.NativeSession$Listener { *; }

# JSch creates its ciphers, key exchanges and signatures from class names in its
# config (JSch.getConfig -> Class.forName), so R8 must keep them under their names.
-keep class com.jcraft.jsch.** { *; }
# JSch's optional integrations, which this app doesn't ship: Pageant (Windows, JNA),
# log4j/slf4j loggers, Bouncy Castle ciphers, Kerberos (GSS-API), Unix-socket agents.
# JSch only loads them when they are configured and on the classpath.
-dontwarn com.sun.jna.**
-dontwarn org.apache.logging.log4j.**
-dontwarn org.slf4j.**
-dontwarn org.bouncycastle.**
-dontwarn org.ietf.jgss.**
-dontwarn org.newsclub.net.unix.**
