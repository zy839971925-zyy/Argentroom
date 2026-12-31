// SPDX-License-Identifier: GPL-3.0-or-later
plugins { alias(libs.plugins.android.library) }
android {
    namespace = "com.argentroom.lab.proofhost"
    compileSdk = 37
    defaultConfig { minSdk = 24 }
    sourceSets.getByName("main").manifest.srcFile(rootProject.file("app/src/prismProof/AndroidManifest.xml"))
}
