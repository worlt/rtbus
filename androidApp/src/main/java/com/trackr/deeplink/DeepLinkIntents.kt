package com.trackr.deeplink

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.trackr.MainActivity
import com.trackr.core.navigation.deeplink.DeepLink
import com.trackr.core.navigation.deeplink.DeepLinkParser
import com.trackr.core.navigation.deeplink.DeepLinkUris

/** 小组件、快捷方式与通知的应用内链接。 */
object DeepLinkIntents {
    fun activityIntent(context: Context, link: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(link)).setClass(context, MainActivity::class.java)

    fun parse(intent: Intent?): DeepLink? = DeepLinkParser.parse(linkOf(intent))

    internal fun linkOf(intent: Intent?): String? = intent?.data
        ?.takeIf { it.scheme.equals(DeepLinkUris.SCHEME, ignoreCase = true) }?.toString()

    fun consume(intent: Intent?) {
        if (intent?.data?.scheme.equals(DeepLinkUris.SCHEME, ignoreCase = true)) intent?.data = null
    }
}
