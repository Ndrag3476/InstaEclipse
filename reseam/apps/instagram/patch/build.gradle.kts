reseamStrings { objectName = "app.instaeclipse.patches.instagram.InstagramStrings" }

// LSPatch embeds the module APK into the app at patch time. Pinned by SHA-256 because the patch
// ships the result: an asset swapped upstream must fail the build, not end up in the bundle.
val lspatch =
    tasks.register<VerifiedDownload>("downloadLspatch") {
        url = "https://github.com/JingMatrix/LSPatch/releases/download/v1.2/lspatch-v1.2-487-release.jar"
        sha256 = "d238fdc414d121b7fa454d8b4ccf420df3a8c97d563761861ff92bd9c5da2165"
        output = layout.buildDirectory.file("lspatch/lspatch.jar")
    }

dependencies { implementation(files(lspatch)) }
