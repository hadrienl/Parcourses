plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.spotless)
}

// Style : ktlint via Spotless sur tout le dépôt Android.
spotless {
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get())
    }
    kotlinGradle {
        target("**/*.gradle.kts")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get())
    }
}

// SDK Android de Robolectric (#226) : Gradle le télécharge comme une dépendance (relances, cache de la CI) et les tests
// le lisent là, sans copie : `robolectric-deps.properties` donne à Robolectric le chemin de chaque SDK dans le cache de
// Gradle. Sinon Robolectric le téléchargeait lui-même au premier test, sans relance : une coupure réseau faisait
// échouer des classes entières (IOException dans MavenArtifactFetcher). Un SDK absent du fichier échoue, sans
// téléchargement de secours.
// Un SDK par niveau demandé dans les tests (robolectric.properties, @Config(sdk = …)) ; un niveau absent échoue. Une
// configuration chacun : dans une seule, Gradle ne garderait que la plus haute version du module.
val robolectricSdks =
    mapOf(
        28 to libs.robolectric.sdk28,
        32 to libs.robolectric.sdk32,
        33 to libs.robolectric.sdk33,
        34 to libs.robolectric.sdk34,
        35 to libs.robolectric.sdk35,
        36 to libs.robolectric.sdk36,
    ).map { (level, sdk) ->
        configurations.create("robolectricSdk$level") {
            isCanBeConsumed = false
            dependencies.addLater(sdk)
        }
    }

/** Écrit `groupe:module:version=chemin` pour chaque SDK ; les « : » de la clé sont échappés (format des propriétés). */
abstract class RobolectricDeps : DefaultTask() {
    @get:Input
    abstract val sdks: MapProperty<String, String>

    @get:OutputFile
    abstract val file: RegularFileProperty

    @TaskAction
    fun write() {
        val lines = sdks.get().toSortedMap().map { (id, path) -> "${id.replace(":", "\\:")}=$path\n" }
        file.get().asFile.writeText(lines.joinToString(""))
    }
}

val robolectricDeps =
    tasks.register<RobolectricDeps>("robolectricDeps") {
        robolectricSdks.forEach { sdk ->
            sdks.putAll(
                sdk.incoming.artifacts.resolvedArtifacts.map { artifacts ->
                    artifacts.associate { artifact ->
                        val id = artifact.id.componentIdentifier as ModuleComponentIdentifier
                        "${id.group}:${id.module}:${id.version}" to artifact.file.absolutePath
                    }
                },
            )
        }
        file.set(layout.buildDirectory.file("robolectric-deps.properties"))
    }

subprojects {
    // Tests unitaires Android (Robolectric) ; les modules JVM (`test`) n'en ont pas besoin.
    tasks.withType<Test>().matching { it.name.endsWith("UnitTest") }.configureEach {
        // Entrée déclarée, résolue à la racine : un autre SDK change ses chemins, et relance les tests.
        val deps = robolectricDeps.flatMap { it.file }
        inputs.file(deps).withPropertyName("robolectricDeps").withPathSensitivity(PathSensitivity.NONE)
        systemProperty("robolectric-deps.properties", deps.get().asFile.absolutePath)
    }
}

// Verrouillage des dépendances : chaque module a son gradle.lockfile.
// Mise à jour : ./gradlew resolveAndLockAll --write-locks
allprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
    tasks.register("resolveAndLockAll") {
        group = "dependency locking"
        description = "Résout toutes les configurations pour écrire les gradle.lockfile."
        notCompatibleWithConfigurationCache("Résout toutes les configurations pour écrire les verrous.")
        doFirst { require(gradle.startParameter.isWriteDependencyLocks) { "Lancer avec --write-locks" } }
        doLast {
            configurations.filter { it.isCanBeResolved }.forEach { it.incoming.resolutionResult.root }
        }
    }
}
