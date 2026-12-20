package com.moduleforge.app.web

/**
 * 模块运行期的网络策略。
 *
 * 1.2.9 起允许模块加载外部 HTTPS 子资源（CDN 上的脚本、样式、字体、图片），
 * 本地模块文件仍由 WebViewAssetLoader 从模块私有目录提供；
 * 但页面导航（点 `<a href>` 换页、跳转外站）一律拦截，避免把模块页面导航走。
 */
object WebNetworkPolicy {

    const val ASSET_HOST = "appassets.androidplatform.net"

    enum class ResourceAction { LOCAL, ALLOW, BLOCK }

    /** 子资源请求：本地域走 AssetLoader，https 放行，http/file/content 等一律拦截。 */
    fun resourceAction(host: String?, scheme: String?): ResourceAction {
        if (host == ASSET_HOST) return ResourceAction.LOCAL
        return when (scheme?.lowercase()) {
            "https" -> ResourceAction.ALLOW
            "data", "blob", "about", "javascript" -> ResourceAction.ALLOW
            else -> ResourceAction.BLOCK
        }
    }

    /** 页面导航：只允许本地模块域，外部链接不替换当前页面。 */
    fun allowNavigation(host: String?): Boolean = host == ASSET_HOST
}
