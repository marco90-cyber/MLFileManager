# Il codice dell'app resta intero (niente sorprese a runtime); R8 toglie solo il superfluo delle librerie.
-keep class com.marco90.mlfilemanager.** { *; }
-keep class com.marco.mltheme.** { *; }
-keep class fi.iki.elonen.** { *; }
-dontwarn fi.iki.elonen.**
-dontwarn org.slf4j.**
-keepattributes SourceFile,LineNumberTable,*Annotation*
-keep class org.apache.commons.net.** { *; }
-dontwarn org.apache.commons.net.**
# 7-Zip chiama il Java dal codice nativo
-keep class net.sf.sevenzipjbinding.** { *; }
-keep class net.lingala.zip4j.** { *; }
