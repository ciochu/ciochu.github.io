# Firestore maps DTOs by reflection: keep their no-arg constructors and accessors.
-keep class pl.ciochu.treadcoach.data.remote.firestore.dto.** { *; }

# kotlinx.serialization (programs stored as JSON in Room)
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
