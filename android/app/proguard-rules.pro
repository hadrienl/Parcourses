# Règles R8 propres à l'app (A12) : Tesseract seulement, en bas du fichier. Les modules déclarent les leurs dans leur `consumer-rules.pro` :
# - :core:network : nom de l'exception de protobuf que la détection de session corrompue reconnaît.
#
# Aucune autre règle n'était nécessaire (vérifié sur l'APK minifié, parcours complet contre le Supabase local) :
# - Room 3, WorkManager, kotlinx.serialization, Ktor, Tink et les coroutines livrent leurs propres règles. WorkManager
#   garde en particulier le nom des workers (`-keepnames class * extends ListenableWorker`), qu'il enregistre en base ;
# - les sérialiseurs sont résolus à la compilation (`serializer()`), et les routes de navigation sont déclarées une à
#   une dans `routeConfiguration` : aucune recherche de classe par réflexion ;
# - le receiver de la Live Update est gardé par le manifeste.
# `scripts/check-r8-mapping.sh` vérifie après `assembleRelease` que les noms gardés le restent.

# Tesseract4Android (#423) ne livre aucune règle : son code natif cherche par leur nom, au chargement de la classe, les
# méthodes natives et `onProgressValues`, qu'aucun code Kotlin n'appelle. Sans elles, la lecture d'une photo échoue.
-keep class com.googlecode.tesseract.android.TessBaseAPI {
    native <methods>;
    void onProgressValues(...);
}
