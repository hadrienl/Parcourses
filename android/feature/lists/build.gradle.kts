plugins {
    alias(libs.plugins.parcourses.android.library)
    alias(libs.plugins.parcourses.android.compose)
}

android {
    namespace = "fr.parcourses.feature.lists"
    // Robolectric a besoin des ressources fusionnées pour les tests Compose.
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    api(project(":core:data"))
    implementation(project(":core:designsystem"))
    // Dictée des articles (#166).
    implementation(project(":core:dictation"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.sqlite.framework)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Vecteurs partagés du signalement (#173) : `ModerationOutcomeTextTest` relit `002` depuis le dépôt.
val moderationVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/moderation")

tasks.withType<Test>().configureEach {
    inputs.dir(moderationVectors).withPropertyName("moderationVectors")
    systemProperty("parcourses.moderationVectors", moderationVectors.asFile.absolutePath)
}
