# Consumer rules: shipped inside the AAR and applied to whatever app depends on
# this library. The public core API must survive R8 in release builds.
-keep public class com.vapp.core.** {
    public *;
}

-keepclassmembers class com.vapp.core.** {
    public *;
}
