import java.util.jar.JarFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

extra.set("moduleName", "dev.faststats.hytale")
extra.set("publishArtifactId", "hytale")
extra.set("publishDocsUrl", "https://docs.faststats.dev/java/platform/hytale")

plugins {
    id("maven-publish")
}

java.toolchain.languageVersion = JavaLanguageVersion.of(25)

tasks.compileJava {
    options.release.set(25)
}

repositories {
    maven("https://maven.hytale.com/release")
}

/**
 * The Hytale server jar shades libraries (e.g. fastdoubleparser) together with their
 * `META-INF/versions/<n>/module-info.class`, while not being a multi-release jar itself.
 * Gradle then treats the whole server jar as the module of the shaded library, so its
 * packages are hidden from us. Strip those stray descriptors so the jar lands on the classpath.
 */
abstract class StripStrayModuleInfo : TransformAction<TransformParameters.None> {
    @get:InputArtifact
    abstract val inputArtifact: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val input = inputArtifact.get().asFile
        val (multiRelease, hasStray) = JarFile(input).use { jar ->
            val multiRelease = jar.manifest?.mainAttributes?.getValue("Multi-Release").toBoolean()
            multiRelease to jar.entries().asSequence().any { isStray(it.name) }
        }
        if (multiRelease || !hasStray) {
            outputs.file(inputArtifact)
            return
        }
        val output = outputs.file("${input.nameWithoutExtension}-classpath.jar")
        ZipInputStream(input.inputStream().buffered()).use { zin ->
            ZipOutputStream(output.outputStream().buffered()).use { zout ->
                generateSequence { zin.nextEntry }.filterNot { isStray(it.name) }.forEach { entry ->
                    zout.putNextEntry(entry.apply { compressedSize = -1 })
                    zin.copyTo(zout)
                    zout.closeEntry()
                }
            }
        }
    }

    private fun isStray(name: String) = name.startsWith("META-INF/versions/") && name.endsWith("/module-info.class")
}

val strippedModuleInfo = Attribute.of("faststats.strippedModuleInfo", Boolean::class.javaObjectType)

dependencies {
    attributesSchema.attribute(strippedModuleInfo)
    artifactTypes.getByName("jar").attributes.attribute(strippedModuleInfo, false)
    registerTransform(StripStrayModuleInfo::class) {
        from.attribute(strippedModuleInfo, false).attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
        to.attribute(strippedModuleInfo, true).attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
    }

    api(project(":core"))
    implementation(project(":config"))
    compileOnly(libs.hytale.server)
}

configurations.compileClasspath {
    attributes.attribute(strippedModuleInfo, true)
}
