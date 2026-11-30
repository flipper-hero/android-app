# Keep Wire generated protobuf messages and runtime reflection intact under R8.
-keep class hero.flipper.proto.** { *; }
-keepclassmembers class * extends com.squareup.wire.Message { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn com.squareup.wire.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.StringConcatFactory
