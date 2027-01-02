# jsch finds its ciphers, key exchanges and ways to sign in by their names. What it has for other systems stays out.
-keep class !com.jcraft.jsch.Pageant*,!com.jcraft.jsch.SSHAgentConnector,!com.jcraft.jsch.WindowsSSHAgentConnector,!com.jcraft.jsch.JUnixSocketFactory,!com.jcraft.jsch.UnixDomainSocketFactory,!com.jcraft.jsch.Log4j2Logger,!com.jcraft.jsch.jgss.**,com.jcraft.jsch.** { *; }

# The bus inside smbj looks for the methods with its annotation, and makes its helpers by reflection.
-keep class !net.engio.mbassy.dispatch.el.**,net.engio.mbassy.** { *; }
-keepclassmembers class com.hierynomus.** { @net.engio.mbassy.listener.Handler <methods>; }
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
