plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.vanniktech.maven)
}

android {
    namespace = "dev.eastar.pref.runtime"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig { minSdk = libs.versions.minSdk.get().toInt() }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(libs.androidx.annotation)
    api(libs.kotlinx.coroutines.core)
    api(libs.androidx.datastore)
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()
    coordinates("dev.eastar", "eastar-pref-runtime", libs.versions.version.get())
    pom {
        name.set("EastarPreferences Runtime")
        description.set("Runtime that supplies SharedPreferences/DataStore to generated accessors.")
        inceptionYear.set("2019")
        url.set("https://github.com/eastar-dev/EastarPreferences")
        licenses { license { name.set("The Apache License, Version 2.0"); url.set("http://www.apache.org/licenses/LICENSE-2.0.txt"); distribution.set("http://www.apache.org/licenses/LICENSE-2.0.txt") } }
        developers { developer { id.set("eastar"); name.set("eastar Jeong"); url.set("https://git.eastar.dev") } }
        scm { url.set("https://github.com/eastar-dev/EastarPreferences"); connection.set("scm:git:git://github.com/eastar-dev/EastarPreferences.git"); developerConnection.set("scm:git:git://github.com/eastar-dev/EastarPreferences.git") }
    }
}
