import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuildConfigField
import java.util.Properties

plugins {
    alias(libs.plugins.parcourses.android.application)
    alias(libs.plugins.parcourses.android.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.androidx.baselineprofile)
}

// Configuration par environnement (#10, §2.2) : `local`, `staging` ou `prod`. Rien en dur, rien de versionné.
//   -Pparcourses.env=<env>           (défaut : `local` en debug, `prod` en release)
//   parcourses.supabase.<env>.url / .key   dans ~/.gradle/gradle.properties, ou
//   PARCOURSES_SUPABASE_<ENV>_URL / _KEY   en variables d'environnement (CI).
// Seule la clé publique (publishable) est admise. Sans valeur, l'app reste entièrement locale.
// Le Supabase local est joignable depuis l'émulateur sur 10.0.2.2 ; clé : `supabase status -o env`.
val defaultLocalUrl = "http://10.0.2.2:56321"
val selectedEnvironment = providers.gradleProperty("parcourses.env")

fun supabaseSetting(
    environment: String,
    name: String,
): String =
    providers
        .gradleProperty("parcourses.supabase.$environment.$name")
        .orElse(providers.environmentVariable("PARCOURSES_SUPABASE_${environment.uppercase()}_${name.uppercase()}"))
        .orNull
        .orEmpty()

// En `local`, l'URL par défaut vise le Supabase local vu de l'émulateur.
fun supabaseUrl(environment: String): String =
    supabaseSetting(environment, "url").ifEmpty { if (environment == "local") defaultLocalUrl else "" }

fun String.asBuildConfigString() = "\"${replace("\\", "\\\\").replace("\"", "\\\"")}\""

// Hôte des liens d'invitation https et des App Links (#87, lot 87.7) : `parcourses.hadrien.eu` (gradle.properties),
// surchargeable par `-Pparcourses.invitationHost=<hôte>` ou ~/.gradle/gradle.properties. Vide : ni lien https construit
// ou reconnu, ni App Link (l'alias du manifeste est désactivé, sans autoVerify) ; seul `parcourses://` reste.
val invitationHost: String =
    providers
        .gradleProperty("parcourses.invitationHost")
        .orNull
        .orEmpty()
        .trim()

// Version de l'envoi (#12) : chaque AAB envoyé sur Play doit avoir un versionCode plus grand que le précédent.
//   -Pparcourses.versionCode=<entier>   (défaut : 1)
//   -Pparcourses.versionName=<texte>    (défaut : 1.0.0)
val appVersionCode: Int =
    providers.gradleProperty("parcourses.versionCode").orNull?.trim().let { raw ->
        if (raw.isNullOrEmpty()) {
            1
        } else {
            // Plafond de Google Play : 2 100 000 000.
            raw.toIntOrNull()?.takeIf { it in 1..2_100_000_000 }
                ?: throw GradleException("parcourses.versionCode : entier de 1 à 2100000000 attendu, reçu « $raw »")
        }
    }
val appVersionName: String =
    providers
        .gradleProperty("parcourses.versionName")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() } ?: "1.0.0"

// Signature de la release par la clé d'envoi Play (#12). La clé et ses mots de passe restent hors du dépôt, dans un
// fichier de propriétés (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`, et `storeType` en option) :
//   -Pparcourses.signing=<chemin>, sinon PARCOURSES_ANDROID_SIGNING,
//   sinon ~/.config/parcourses/android-signing.properties.
// Un chemin donné explicitement doit exister. Sans chemin explicite et sans le fichier par défaut (CI, autre poste),
// la release est signée avec la clé de debug, avec un avertissement : ce paquet-là n'est pas envoyable sur Play.
// Un `storeFile` relatif se lit depuis le dossier du fichier de propriétés. Format `Properties` : un `\` dans un mot
// de passe s'écrit `\\`. Ne jamais journaliser les mots de passe.
val homeDirectory: String = providers.systemProperty("user.home").get()
val explicitSigningPath: String? =
    providers
        .gradleProperty("parcourses.signing")
        .orElse(providers.environmentVariable("PARCOURSES_ANDROID_SIGNING"))
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

// Développe un `~` initial : Gradle et `Properties` ne le font pas.
fun expandHome(path: String): String =
    if (path == "~" || path.startsWith("~/")) homeDirectory + path.removePrefix("~") else path

// Un chemin relatif se lit depuis android/.
val signingPropertiesFile: File =
    rootProject.file(expandHome(explicitSigningPath ?: "$homeDirectory/.config/parcourses/android-signing.properties"))
// `fileContents` : le fichier (et son absence) devient une entrée suivie par le cache de configuration.
val signingPropertiesText: String? =
    providers.fileContents(layout.projectDirectory.file(signingPropertiesFile.absolutePath)).asText.orNull
if (signingPropertiesText == null && explicitSigningPath != null) {
    throw GradleException(
        "Fichier de signature introuvable : $signingPropertiesFile (parcourses.signing ou PARCOURSES_ANDROID_SIGNING)",
    )
}
val uploadSigning: Properties? =
    signingPropertiesText?.let { text ->
        Properties().apply { load(text.reader()) }.also { properties ->
            val missing =
                listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
                    .filter { properties.getProperty(it).isNullOrBlank() }
            if (missing.isNotEmpty()) {
                throw GradleException("Clés absentes de $signingPropertiesFile : ${missing.joinToString()}")
            }
        }
    }
if (uploadSigning == null) {
    logger.warn(
        "Parcourses : $signingPropertiesFile introuvable, la release est signée avec la clé de debug. " +
            "Ce paquet est refusé par Google Play ; voir docs/release-android.md.",
    )
}

android {
    namespace = "fr.parcourses.app"
    defaultConfig {
        applicationId = "eu.hadrien.parcourses"
        versionCode = appVersionCode
        versionName = appVersionName
    }
    if (uploadSigning != null) {
        signingConfigs.create("upload") {
            storeFile =
                signingPropertiesFile.parentFile.resolve(expandHome(uploadSigning.getProperty("storeFile").trim()))
            storePassword = uploadSigning.getProperty("storePassword")
            keyAlias = uploadSigning.getProperty("keyAlias").trim()
            keyPassword = uploadSigning.getProperty("keyPassword")
            uploadSigning
                .getProperty("storeType")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { storeType = it }
        }
    }
    buildFeatures.buildConfig = true
    defaultConfig.buildConfigField("String", "INVITATION_HOST", invitationHost.asBuildConfigString())
    // App Links (`InvitationAppLinks` dans le manifeste) : même hôte que BuildConfig, coupés quand il est vide.
    defaultConfig.manifestPlaceholders +=
        mapOf(
            "invitationHost" to invitationHost.ifEmpty { "invitation.invalid" },
            "invitationAppLinks" to invitationHost.isNotEmpty().toString(),
        )
    // Captures Roborazzi (A11) : Robolectric a besoin des ressources fusionnées.
    testOptions.unitTests.isIncludeAndroidResources = true
    buildTypes {
        debug {
            // Aperçu #158 installé à côté de la version Play, sans effacer ses données.
            if (providers.gradleProperty("parcourses.preview").orNull == "158") {
                applicationIdSuffix = ".menus158"
                versionNameSuffix = "-menus158"
            }
            val environment = selectedEnvironment.getOrElse("local")
            buildConfigField("String", "ENVIRONMENT", environment.asBuildConfigString())
            buildConfigField("String", "SUPABASE_URL", supabaseUrl(environment).asBuildConfigString())
            buildConfigField(
                "String",
                "SUPABASE_PUBLISHABLE_KEY",
                supabaseSetting(environment, "key").asBuildConfigString(),
            )
        }
        release {
            val environment = selectedEnvironment.getOrElse("prod")
            buildConfigField("String", "ENVIRONMENT", environment.asBuildConfigString())
            buildConfigField("String", "SUPABASE_URL", supabaseUrl(environment).asBuildConfigString())
            buildConfigField(
                "String",
                "SUPABASE_PUBLISHABLE_KEY",
                supabaseSetting(environment, "key").asBuildConfigString(),
            )
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Clé d'envoi Play quand son fichier de propriétés est présent, clé de debug sinon (voir plus haut).
            signingConfig = signingConfigs.getByName(if (uploadSigning != null) "upload" else "debug")
        }
    }
    // Variantes de mesure (`benchmarkRelease`, `nonMinifiedRelease`), créées par le plugin Baseline Profile à partir
    // de `release` et jamais publiées. Avec `-Pparcourses.env=local`, elles reprennent la configuration réseau du
    // debug (HTTP vers l'hôte de l'émulateur seulement) pour vérifier la synchro de l'APK minifié contre le Supabase
    // local. Sans cette option, elles gardent celle de la release : HTTPS uniquement.
    if (selectedEnvironment.orNull == "local") {
        listOf("benchmarkRelease", "nonMinifiedRelease").forEach { name ->
            sourceSets.maybeCreate(name).res.srcDir("src/debug/res")
        }
    }
}

// Les variantes de mesure ne visent jamais un Supabase hébergé : elles créeraient des comptes, des listes et des
// visites factices dans le graphe partagé. Sans `-Pparcourses.env=local`, URL et clé sont vidées (app entièrement
// locale), même si la configuration de prod est présente sur la machine.
if (selectedEnvironment.orNull != "local") {
    listOf("benchmarkRelease", "nonMinifiedRelease").forEach { buildType ->
        androidComponents.onVariants(androidComponents.selector().withBuildType(buildType)) { variant ->
            listOf("SUPABASE_URL", "SUPABASE_PUBLISHABLE_KEY").forEach { field ->
                variant.buildConfigFields?.put(field, BuildConfigField("String", "\"\"", null))
            }
        }
    }
}

// Le plugin Baseline Profile crée `benchmarkRelease` et `nonMinifiedRelease` dans son propre `finalizeDsl` en leur
// copiant la signature de `release`. Ce bloc, enregistré après lui, les remet sur la clé de debug : la clé d'envoi
// ne sert qu'aux paquets destinés à Play.
androidComponents.finalizeDsl { extension ->
    val debugSigning = extension.signingConfigs.getByName("debug")
    listOf("benchmarkRelease", "nonMinifiedRelease").forEach { name ->
        extension.buildTypes.findByName(name)?.signingConfig = debugSigning
    }
}

// App Links des invitations (#87, lot 87.7) contrôlés sur le manifeste fusionné de chaque variante :
// `:app:check<Variante>InvitationAppLinks`. La CI le lance avec l'hôte par défaut, puis avec `-Pparcourses.invitationHost=`.
androidComponents.onVariants { variant ->
    val name = variant.name.replaceFirstChar { it.uppercase() }
    // Lu hors du bloc : dans `register`, `invitationHost` désigne la propriété de la tâche.
    val buildHost = invitationHost
    val appLinks =
        tasks.register<InvitationAppLinksCheck>("check${name}InvitationAppLinks") {
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            invitationHost.set(buildHost)
            report.set(layout.buildDirectory.file("reports/invitationAppLinks/${variant.name}.txt"))
        }
    tasks.named("check") { dependsOn(appLinks) }
}

// Baseline Profile (A12) : généré par :baselineprofile sur un appareil, puis commité dans
// src/release/generated/baselineProfiles/. Le build ne le régénère jamais tout seul.
baselineProfile {
    automaticGenerationDuringBuild = false
    // Le profil de démarrage sert aussi à R8 pour ranger le code du lancement dans le premier fichier DEX.
    dexLayoutOptimization = true
}

dependencies {
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation(project(":core:designsystem"))
    implementation(project(":core:network"))
    implementation(project(":core:data"))
    implementation(project(":core:dictation"))
    implementation(project(":core:location"))
    implementation(project(":feature:lists"))
    implementation(project(":feature:storepicker"))
    implementation(project(":feature:shopping"))
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.core)
    // Installe le Baseline Profile à la première ouverture quand Play ne l'a pas déjà fait (installation hors Play).
    implementation(libs.androidx.profileinstaller)
    // Preuve d'appareil (#137) : Play Integrity, requête classique. Aucune permission, aucune règle R8 à ajouter.
    implementation(libs.play.integrity)
    // Fragment arrive en 1.1.0 par play-services-base et play-services-basement (location, Integrity), y compris dans
    // leurs dernières versions (18.11.1 / 18.12.1) : Google Play le juge obsolète (#159). Sans version corrigée à la
    // source, une contrainte relève Fragment ; à retirer dès que play-services dépendra d'un Fragment >= 1.2.1.
    constraints {
        implementation(libs.androidx.fragment) {
            because("play-services-base/basement déclarent fragment 1.1.0, jugé obsolète par Google Play (#159)")
        }
    }
    baselineProfile(project(":baselineprofile"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.sqlite.framework)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Vecteur 001 du partage (#87, lot 87.7) rejoué avec l'hôte du build : lu directement dans shared/, sans copie.
val sharingVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/sharing")

// Vecteurs du signalement et du blocage (#173), partagés avec iOS : erreurs et textes affichés.
val moderationVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/moderation")

tasks.withType<Test>().configureEach {
    inputs.dir(sharingVectors).withPropertyName("sharingVectors")
    systemProperty("parcourses.sharingVectors", sharingVectors.asFile.absolutePath)
    inputs.dir(moderationVectors).withPropertyName("moderationVectors")
    systemProperty("parcourses.moderationVectors", moderationVectors.asFile.absolutePath)
}

// Vecteurs des coches de recette (#184), même règle.
val recipeProgressVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/recipe-progress")

tasks.withType<Test>().configureEach {
    inputs.dir(recipeProgressVectors).withPropertyName("recipeProgressVectors")
    systemProperty("parcourses.recipeProgressVectors", recipeProgressVectors.asFile.absolutePath)
}

// Vecteurs de la recette lue sur une photo (#423), même règle.
val recipePhotoVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/recipe-photo")
tasks.withType<Test>().configureEach {
    inputs.dir(recipePhotoVectors).withPropertyName("recipePhotoVectors")
    systemProperty("parcourses.recipePhotoVectors", recipePhotoVectors.asFile.absolutePath)
}

// Vecteurs des temps de recette (#225), même règle.
val recipeTimesVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/recipe-times")

tasks.withType<Test>().configureEach {
    inputs.dir(recipeTimesVectors).withPropertyName("recipeTimesVectors")
    systemProperty("parcourses.recipeTimesVectors", recipeTimesVectors.asFile.absolutePath)
}

// Vecteurs des couleurs du mois (#285), même règle.
val monthlyThemeVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/monthly-theme")

tasks.withType<Test>().configureEach {
    inputs.dir(monthlyThemeVectors).withPropertyName("monthlyThemeVectors")
    systemProperty("parcourses.monthlyThemeVectors", monthlyThemeVectors.asFile.absolutePath)
}

// Vecteurs de la connexion d'un agent (#158, lot 1), même règle.
val agentConnectionVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/agent-connection")

tasks.withType<Test>().configureEach {
    inputs.dir(agentConnectionVectors).withPropertyName("agentConnectionVectors")
    systemProperty("parcourses.agentConnectionVectors", agentConnectionVectors.asFile.absolutePath)
}

// Carte « agent » des Menus vides et pas à pas de chaque agent (#385), même règle.
val menusAgentCardVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/menus-agent-card")
val agentGuideVectors = rootProject.layout.projectDirectory.dir("../shared/test-vectors/agent-guide")

tasks.withType<Test>().configureEach {
    inputs.dir(menusAgentCardVectors).withPropertyName("menusAgentCardVectors")
    inputs.dir(agentGuideVectors).withPropertyName("agentGuideVectors")
    systemProperty("parcourses.menusAgentCardVectors", menusAgentCardVectors.asFile.absolutePath)
    systemProperty("parcourses.agentGuideVectors", agentGuideVectors.asFile.absolutePath)
}

// Images de la fiche Google Play (`PlayListingImagesTest`) : écrites dans la fiche fr-FR de fastlane seulement avec
// `-Pparcourses.playListing` (lane `fastlane android screenshots`). Sans elle, les tests les composent sans rien écrire.
// Photos de la maquette des recettes illustrées (#182), affichées par les tests et les captures.
val recipePhotos = rootProject.layout.projectDirectory.dir("../design/182")

tasks.withType<Test>().configureEach {
    inputs.files(recipePhotos.file("plat.webp"), recipePhotos.file("cuisson.webp"), recipePhotos.file("tomates.webp"))
    systemProperty("parcourses.recipePhotos", recipePhotos.asFile.absolutePath)
}

val playListingImages = rootProject.layout.projectDirectory.dir("fastlane/metadata/android/fr-FR/images")
val writesPlayListing = providers.gradleProperty("parcourses.playListing").isPresent

tasks.withType<Test>().configureEach {
    if (writesPlayListing) {
        systemProperty("parcourses.playListingDir", playListingImages.asFile.absolutePath)
        // Les images sont écrites hors des sorties déclarées : la tâche doit toujours tourner.
        outputs.upToDateWhen { false }
        outputs.cacheIf { false }
    }
}

// Captures de référence (clair, sombre, 200 %) : `./gradlew :app:recordRoborazziDebug` les réécrit,
// `:app:verifyRoborazziDebug` compare. Sans l'une de ces tâches, les tests composent l'écran sans rien écrire.
roborazzi {
    outputDir.set(file("src/test/screenshots"))
}
