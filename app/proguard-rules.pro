# OpenAssist release rules.
# Keep kotlinx.serialization generated serializers and Room/OkHttp metadata
# that R8 cannot always see through reflection.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
