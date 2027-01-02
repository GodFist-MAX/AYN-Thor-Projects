# jsch finds its ciphers, key exchanges and ways to sign in by their names. What it has for other systems stays out.
-keep class !com.jcraft.jsch.Pageant*,!com.jcraft.jsch.SSHAgentConnector,!com.jcraft.jsch.WindowsSSHAgentConnector,!com.jcraft.jsch.JUnixSocketFactory,!com.jcraft.jsch.UnixDomainSocketFactory,!com.jcraft.jsch.Log4j2Logger,!com.jcraft.jsch.jgss.**,com.jcraft.jsch.** { *; }

# smbj's own bus isn't used. Kerberos isn't there in Android.
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
