package moe.antimony.hoshi.webviewupgrade

internal object HoshiWebViewUpgradeConfig {
    const val MIN_UPGRADE_MAJOR: Int = 121
    const val MIN_SUPPORTED_MAJOR: Int = 111

    // Verified open-source Chromium WebView packages (same builds used by Readest).
    val DOWNLOADS: List<WebViewDownload> = listOf(
        WebViewDownload(
            abi = "arm64-v8a",
            minSdk = 29,
            version = "159.0.8154.80",
            url = "https://cdn.readest.com/webview/159.0.8154.80/arm64-v8a.zip",
            size = 80468474L,
            unpackedSize = 179314471L,
            sha256 = "e2809fdb8763da328041c75c37b922b81e4d834cd1f1e52c12dcd872edb650d5",
        ),
        WebViewDownload(
            abi = "arm64-v8a",
            minSdk = 26,
            version = "138.0.7204.63",
            url = "https://cdn.readest.com/webview/138.0.7204.63/arm64-v8a.zip",
            size = 74755474L,
            unpackedSize = 166384650L,
            sha256 = "fac234b09e9bd1b8cc4e59822c7ffd91d0f2a91fc5f1142dc79dfb5740d38616",
        ),
        WebViewDownload(
            abi = "armeabi-v7a",
            minSdk = 29,
            version = "159.0.8154.80",
            url = "https://cdn.readest.com/webview/159.0.8154.80/armeabi-v7a.zip",
            size = 55881845L,
            unpackedSize = 98126541L,
            sha256 = "14469b410866cb06cdbe88934730c9ab617313e16e41cae1250ef2f1ba84907f",
        ),
        WebViewDownload(
            abi = "armeabi-v7a",
            minSdk = 26,
            version = "138.0.7204.63",
            url = "https://cdn.readest.com/webview/138.0.7204.63/armeabi-v7a.zip",
            size = 50597855L,
            unpackedSize = 90216141L,
            sha256 = "ce1e6c59cf207782c4882e5ebb1df2b6ce8e402a63527a3d1fbe2142a06661da",
        ),
    )
}
