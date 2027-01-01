# kotlinx.serialization keeps generated serializers through its bundled consumer rules.
# Keep OkHttp platform integrations referenced only by reflection.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
