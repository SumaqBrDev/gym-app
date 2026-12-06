plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.openapi.generator)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val generatedApiDir = layout.buildDirectory.dir("generated/openapi")

// The client is generated from the single contract at build time and is never committed (D13).
openApiGenerate {
    generatorName = "kotlin"
    library.set("jvm-retrofit2")
    inputSpec = rootProject.file("../contracts/openapi/openapi.yaml").canonicalFile.toURI().toString()
    outputDir = generatedApiDir.get().asFile.path
    packageName = "com.stratai.gym.saas.core.network.api"
    apiPackage = "com.stratai.gym.saas.core.network.api"
    modelPackage = "com.stratai.gym.saas.core.network.api.model"
    globalProperties = mapOf("apiTests" to "false", "modelTests" to "false", "apiDocs" to "false", "modelDocs" to "false")
    configOptions = mapOf(
        "serializationLibrary" to "kotlinx_serialization",
        "useCoroutines" to "true",
        "enumPropertyNaming" to "UPPERCASE",
    )
}

// openapi-generator 7.14 emits two constructs that do not compile for this contract. The contract is shared with
// the backend and web, so the generated sources are patched instead:
//  - an enum query parameter default is emitted unqualified (`= WEEK`) instead of `= ProgressPeriodKind.WEEK`;
//  - a boolean schema with `enum: [true]` becomes an enum class whose constructor takes a Boolean literal "true".
tasks.named("openApiGenerate") {
    doLast {
        val root = generatedApiDir.get().asFile
        root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val original = file.readText()
            val patched = original
                .replace(Regex("""(@Query\("\w+"\) \w+: (\w+)\? = )([A-Z][A-Z0-9_]*)""")) { m ->
                    "${m.groupValues[1]}${m.groupValues[2]}.${m.groupValues[3]}"
                }
                .replace("val completed: LoggedExercise.Completed", "val completed: kotlin.Boolean")
                .replace(Regex("""\n\) \{.*enum class Completed.*\}\s*$""", RegexOption.DOT_MATCHES_ALL), "\n)\n")
            if (patched != original) file.writeText(patched)
        }
    }
}

android {
    namespace = "com.stratai.gym.saas.core.network"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 26
    }

    sourceSets.getByName("main").kotlin.directories.add(generatedApiDir.get().dir("src/main/kotlin").asFile.path)

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// preBuild precedes every Android task that reads sources, so the client always exists before compilation.
tasks.named("preBuild") { dependsOn(tasks.named("openApiGenerate")) }

dependencies {
    api(libs.retrofit)
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.retrofit.converter.scalars)
    // Only referenced by the generated ApiClient default builder, which we never use (see NetworkModule).
    implementation(libs.okhttp.logging)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
