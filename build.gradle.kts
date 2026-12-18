plugins {
    base
    kotlin("jvm") version "2.4.0" apply false
    id("com.android.application") version "9.5.3" apply false
    id("com.android.library") version "9.5.3" apply false
}

repositories {
    mavenCentral()
}

// ktlint runs as a plain command-line tool, so it covers every module the same way, whether it is
// a JVM or an Android module. Style settings are in .editorconfig.
val ktlint: Configuration by configurations.creating

dependencies {
    ktlint("com.pinterest.ktlint:ktlint-cli:1.8.0") {
        attributes {
            attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        }
    }
}

val ktlintPatterns = listOf("**/*.kt", "**/*.kts", "!**/build/**")

val ktlintCheck by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Checks the style of all Kotlin files."
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    args(ktlintPatterns)
}

tasks.register<JavaExec>("ktlintFormat") {
    group = "formatting"
    description = "Fixes the style of all Kotlin files where ktlint can do it automatically."
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    args(listOf("--format") + ktlintPatterns)
}

// Lets the agent's lint hook (.claude/hooks) run ktlint directly on a single file.
tasks.register("writeKtlintClasspath") {
    val classpath: FileCollection = ktlint
    val classpathFile = layout.buildDirectory.file("ktlint-classpath.txt")
    inputs.files(classpath)
    outputs.file(classpathFile)
    doLast {
        classpathFile.get().asFile.writeText(classpath.asPath)
    }
}

// Which modules each module may depend on (ADR-0007). A new module has to be listed here.
val allowedModuleDependencies = mapOf(
    ":host" to emptySet(),
    ":terminal:domain" to emptySet(),
    ":terminal:data" to setOf(":terminal:domain"),
    ":terminal:ui" to setOf(":terminal:domain"),
    ":terminal:app" to setOf(":terminal:domain", ":terminal:data", ":terminal:ui"),
)

val checkModuleDependencies by tasks.registering {
    group = "verification"
    description = "Fails if a module depends on a module that ADR-0007 does not allow."

    // Read lazily, once every module has declared its dependencies.
    val declared = provider {
        subprojects
            .filter { it.buildFile.exists() }
            .associate { module ->
                val dependencies = module.configurations
                    .flatMap { it.dependencies.withType<ProjectDependency>() }
                    .map { it.path }
                    .filter { it != module.path }
                module.path to dependencies.toSet()
            }
    }

    doLast {
        val problems = declared.get().flatMap { (module, dependencies) ->
            val allowed = allowedModuleDependencies[module]
            if (allowed == null) {
                listOf("$module is not listed in allowedModuleDependencies")
            } else {
                (dependencies - allowed).map { "$module must not depend on $it" }
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Module dependency rules broken (ADR-0007):\n" + problems.joinToString("\n"))
        }
    }
}

tasks.named("check") {
    dependsOn(ktlintCheck, checkModuleDependencies)
}
