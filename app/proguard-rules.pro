# SMBJ registers its transport events using MBassador annotations.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class com.hierynomus.** {
    @net.engio.mbassy.listener.Handler <methods>;
}

# Android uses SMBJ's NTLM factory, never its desktop-only SPNEGO/Kerberos authenticator.
# The SMBJ event bus registers direct handlers and does not use MBassador EL filters.
-dontwarn org.ietf.jgss.**
-dontwarn javax.el.**

# MBassador obtains this constructor by reflection from the Handler annotation.
-keep,allowobfuscation class net.engio.mbassy.dispatch.ReflectiveHandlerInvocation {
    public <init>(net.engio.mbassy.subscription.SubscriptionContext);
}
