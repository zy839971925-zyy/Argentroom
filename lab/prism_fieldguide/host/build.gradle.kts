plugins { alias(libs.plugins.android.library) }
android {
    namespace = "com.argentroom.lab.bridge"
    compileSdk = 37
    defaultConfig { minSdk = 24 }
    sourceSets.getByName("main").manifest.srcFile(rootProject.file("app/src/prismFieldGuide/AndroidManifest.xml"))
}
