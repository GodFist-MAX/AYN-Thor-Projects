# Notes for compilers in the libraries' classes. They do nothing in the app, so nobody misses their own classes.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn androidx.annotation.**
# Shizuku's server sends this one, and Android finds its maker by name.
-keepclassmembers class moe.shizuku.api.BinderContainer {
    public static final android.os.Parcelable$Creator CREATOR;
}
