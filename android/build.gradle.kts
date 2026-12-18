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
// le lisent hors ligne. Sinon Robolectric le téléchargeait lui-même au premier test, sans relance : une coupure
// réseau faisait échouer des classes entières (IOException dans MavenArtifactFetcher).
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
val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdk")
val prepareRobolectricSdk =
    tasks.register<Sync>("prepareRobolectricSdk") {
        from(robolectricSdks)
        into(robolectricSdkDir)
    }

subprojects {
    // Tests unitaires Android (Robolectric) ; les modules JVM (`test`) n'en ont pas besoin.
    tasks.withType<Test>().matching { it.name.endsWith("UnitTest") }.configureEach {
        // Entrée déclarée : un autre SDK relance les tests au lieu de les croire à jour.
        inputs
            .files(
                prepareRobolectricSdk,
            ).withPropertyName("robolectricSdk")
            .withPathSensitivity(PathSensitivity.NAME_ONLY)
        val dir = robolectricSdkDir.get().asFile.absolutePath
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir", dir)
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
