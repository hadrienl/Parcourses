plugins {
    alias(libs.plugins.parcourses.android.library)
    alias(libs.plugins.parcourses.android.compose)
}

android {
    namespace = "fr.parcourses.core.designsystem"
    // Photos standard de 256 px (#182, #226), lues dans shared/ sans copie : `assets/<clé>.webp` dans l'APK.
    sourceSets["main"].assets.srcDir(rootProject.layout.projectDirectory.dir("../shared/catalog/photos/256"))
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    // Panneau de l'article (#110) : − / + et raccourcis d'unité de `ItemQuantity`, fonctions pures.
    implementation(project(":core:categorizer"))
    // Retour depuis « Choisir un rayon » vers le panneau de l'article (#186).
    implementation(libs.androidx.activity.compose)
    // « À lancer la veille » (#225) : libellé des pastilles de la cuisine.
    implementation(project(":core:model"))
    implementation(libs.androidx.core.ktx)
    // Coche des pastilles de la cuisine (#226).
    implementation(libs.androidx.compose.material.icons.core)

    testImplementation(libs.junit)
}
