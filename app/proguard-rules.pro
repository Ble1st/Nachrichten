# com.google.crypto.tink (Unterbau von androidx.security.crypto) referenziert JSR-305-Annotationen,
# die nur zur Kompilierzeit existieren und zur Laufzeit fehlen dürfen.
-dontwarn javax.annotation.**

# sqlcipher-android registriert seine JNI-Methoden über Klassen-/Methodennamen. Die AAR bringt diese
# Regeln als consumer-rules bereits mit; hier zusätzlich festgehalten, damit ein Update der Lib ohne
# Consumer-Regeln nicht still zu einem Absturz beim Öffnen der Datenbank im Release-Build führt.
-keep,includedescriptorclasses class net.zetetic.database.** { *; }
-keep,includedescriptorclasses interface net.zetetic.database.** { *; }
-keepclasseswithmembernames class net.zetetic.database.** { native <methods>; }
-dontwarn net.zetetic.database.**
