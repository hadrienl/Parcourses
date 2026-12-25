plugins {
    alias(libs.plugins.parcourses.jvm.library)
}

dependencies {
    // Lecture du dictionnaire embarqué (API JsonElement, sans plugin ni réflexion).
    implementation(libs.kotlinx.serialization.json)
}

// Les vecteurs sont lus directement dans shared/, sans copie (#10, §5).
val categorizeVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/categorize")
val effectiveCategoryVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/effective-category")

// Vecteurs de la quantité d'un article (#110), même règle.
val quantityVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/quantity")

// Vecteurs des photos standard (#182, #226), même règle.
val photoVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/photos")

// Vecteurs du découpage d'une phrase dictée (#166), même règle.
val spokenEntryVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/spoken-entry")

// Vecteurs du rayon choisi à la main (#186), même règle.
val chosenCategoryVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/chosen-category")

tasks.withType<Test>().configureEach {
    inputs.dir(chosenCategoryVectors).withPropertyName("chosenCategoryVectors")
    systemProperty("parcourses.chosenCategoryVectors", chosenCategoryVectors.asFile.absolutePath)
    inputs.dir(spokenEntryVectors).withPropertyName("spokenEntryVectors")
    systemProperty("parcourses.spokenEntryVectors", spokenEntryVectors.asFile.absolutePath)
    inputs.dir(photoVectors).withPropertyName("photoVectors")
    systemProperty("parcourses.photoVectors", photoVectors.asFile.absolutePath)
    inputs.dir(categorizeVectors).withPropertyName("categorizeVectors")
    systemProperty("parcourses.categorizeVectors", categorizeVectors.asFile.absolutePath)
    inputs.dir(effectiveCategoryVectors).withPropertyName("effectiveCategoryVectors")
    systemProperty("parcourses.effectiveCategoryVectors", effectiveCategoryVectors.asFile.absolutePath)
    inputs.dir(quantityVectors).withPropertyName("quantityVectors")
    systemProperty("parcourses.quantityVectors", quantityVectors.asFile.absolutePath)
}
