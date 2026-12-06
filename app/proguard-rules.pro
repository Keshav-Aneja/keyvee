# Keep serialized chart model names stable for stored chart JSON.
-keepclassmembers class com.keyvee.chart.** {
    *** Companion;
}
-keepclasseswithmembers class com.keyvee.chart.** {
    kotlinx.serialization.KSerializer serializer(...);
}
