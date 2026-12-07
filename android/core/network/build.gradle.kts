plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.openapi.generator)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val generatedApiDir = layout.buildDirectory.dir("generated/openapi")
val specFile = rootProject.file("../contracts/openapi/openapi.yaml").canonicalFile

// The client is generated from the single contract at build time and is never committed (D13).
openApiGenerate {
    generatorName = "kotlin"
    library.set("jvm-retrofit2")
    inputSpec = specFile.toURI().toString()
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
//  - a boolean schema with `enum: [true]` becomes an enum class whose constructor takes a Boolean literal "true";
//  - BigDecimalAdapter writes decimals as JSON strings, while the contract types them as JSON numbers.
// The patch fails the build when a pattern matches nothing (the generator changed and the patch is stale) and when a
// forbidden construct is still present afterwards (a new occurrence the patch does not cover).

tasks.named("openApiGenerate") {
    // The plugin only tracks the spec path as a string; track the spec content and the output directory explicitly.
    inputs.file(specFile)
    outputs.dir(generatedApiDir)
    val outputRoot = generatedApiDir.get().asFile
    doLast {
        // Declared here, not at the top level, so the action does not capture the script object (configuration cache).
        val unqualifiedEnumDefault = Regex("""(@Query\("\w+"\) \w+: (\w+)\? = )([A-Z][A-Z0-9_]*)(?=[,)])""")
        val booleanEnumClass = Regex("""enum class \w+\(val value: kotlin\.Boolean\)""")
        val completedEnumBlock = Regex("""\n\) \{.*enum class Completed.*\}\s*$""", RegexOption.DOT_MATCHES_ALL)
        val completedType = "val completed: LoggedExercise.Completed"
        // The text the generated adapter is replaced with: an unquoted JSON number on write, a number or string on read.
        val numericDecimalAdapter = """
            package com.stratai.gym.saas.core.network.api.infrastructure

            import java.math.BigDecimal
            import kotlinx.serialization.ExperimentalSerializationApi
            import kotlinx.serialization.KSerializer
            import kotlinx.serialization.descriptors.PrimitiveKind
            import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
            import kotlinx.serialization.descriptors.SerialDescriptor
            import kotlinx.serialization.encoding.Decoder
            import kotlinx.serialization.encoding.Encoder
            import kotlinx.serialization.json.JsonDecoder
            import kotlinx.serialization.json.JsonEncoder
            import kotlinx.serialization.json.JsonPrimitive
            import kotlinx.serialization.json.JsonUnquotedLiteral
            import kotlinx.serialization.json.jsonPrimitive

            @OptIn(ExperimentalSerializationApi::class)
            object BigDecimalAdapter : KSerializer<BigDecimal> {
                override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("BigDecimal", PrimitiveKind.STRING)
                override fun deserialize(decoder: Decoder): BigDecimal = BigDecimal((decoder as JsonDecoder).decodeJsonElement().jsonPrimitive.content)
                override fun serialize(encoder: Encoder, value: BigDecimal) = (encoder as JsonEncoder).encodeJsonElement(JsonUnquotedLiteral(value.toPlainString()))
            }
        """.trimIndent()

        val decimalAdapter = outputRoot.walkTopDown().firstOrNull { it.name == "BigDecimalAdapter.kt" }
        val quotesDecimals = decimalAdapter?.readText()?.contains("encoder.encodeString(value.toPlainString())") == true
        if (decimalAdapter != null && quotesDecimals) decimalAdapter.writeText(numericDecimalAdapter)
        val sources = outputRoot.walkTopDown().filter { it.extension == "kt" }.toList()
        var enumDefaults = 0
        var completedTypes = 0
        var completedEnums = 0
        sources.forEach { file ->
            val original = file.readText()
            var text = unqualifiedEnumDefault.replace(original) { m ->
                enumDefaults++
                "${m.groupValues[1]}${m.groupValues[2]}.${m.groupValues[3]}"
            }
            if (text.contains(completedType)) {
                completedTypes++
                text = text.replace(completedType, "val completed: kotlin.Boolean")
            }
            if (completedEnumBlock.containsMatchIn(text)) {
                completedEnums++
                text = completedEnumBlock.replace(text, "\n)\n")
            }
            if (text != original) file.writeText(text)
        }
        val stale = listOf(
            "unqualified enum query default" to enumDefaults,
            "boolean enum property type" to completedTypes,
            "boolean enum class" to completedEnums,
            "quoted decimal adapter" to if (quotesDecimals) 1 else 0,
        ).filter { it.second == 0 }.map { it.first }
        if (stale.isNotEmpty()) {
            throw GradleException(
                "Generator patch matched nothing for: ${stale.joinToString()}. " +
                    "The generator output changed; review core/network/build.gradle.kts.",
            )
        }
        val leftovers = sources.flatMap { file ->
            val text = file.readText()
            listOfNotNull(
                "unqualified enum default".takeIf { unqualifiedEnumDefault.containsMatchIn(text) },
                "boolean-only enum class".takeIf { booleanEnumClass.containsMatchIn(text) },
            ).map { "${file.name}: $it" }
        }
        if (leftovers.isNotEmpty()) {
            throw GradleException("The generated client still has constructs that do not compile: ${leftovers.joinToString()}.")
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

// preBuild precedes every Android task that reads sources, but Kotlin and KSP compile tasks are also wired to the
// generator directly so that no task ordering can compile before the client exists.
tasks.named("preBuild") { dependsOn(tasks.named("openApiGenerate")) }
tasks.matching { (it.name.startsWith("compile") || it.name.startsWith("ksp")) && it.name.endsWith("Kotlin") }
    .configureEach { dependsOn(tasks.named("openApiGenerate")) }

dependencies {
    api(libs.retrofit)
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.retrofit.converter.scalars)
    // Not unused: the generated ApiClient references HttpLoggingInterceptor, so it must compile. NetworkModule never
    // uses that default builder, which logs request and response bodies.
    implementation(libs.okhttp.logging)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
