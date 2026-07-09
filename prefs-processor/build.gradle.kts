plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
    alias(libs.plugins.vanniktech.maven)
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":prefs-annotations"))
    implementation(libs.symbol.processing.api)
    implementation(libs.kotlinpoet)
    // @AutoService 로 META-INF/services SymbolProcessorProvider 등록을 자동 생성한다.
    implementation(libs.auto.service.annotations)
    ksp(libs.auto.service.ksp)
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()
    coordinates("dev.eastar", "eastar-pref-processor", libs.versions.version.get())
    pom {
        name.set("EastarPreferences Processor")
        description.set("KSP processor that generates SharedPreferences/DataStore accessors.")
        inceptionYear.set("2019")
        url.set("https://github.com/eastar-dev/EastarPreferences")
        licenses { license { name.set("The Apache License, Version 2.0"); url.set("http://www.apache.org/licenses/LICENSE-2.0.txt"); distribution.set("http://www.apache.org/licenses/LICENSE-2.0.txt") } }
        developers { developer { id.set("eastar"); name.set("eastar Jeong"); url.set("https://git.eastar.dev") } }
        scm { url.set("https://github.com/eastar-dev/EastarPreferences"); connection.set("scm:git:git://github.com/eastar-dev/EastarPreferences.git"); developerConnection.set("scm:git:git://github.com/eastar-dev/EastarPreferences.git") }
    }
}
