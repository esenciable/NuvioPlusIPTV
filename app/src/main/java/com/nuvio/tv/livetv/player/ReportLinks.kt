package com.nuvio.tv.livetv.player

/** Links as they appear in the start-up report: anything that identifies the account is hidden. */
internal object ReportLinks {
    fun hide(url: String): String =
        url.replace(Regex("""(/(?:timeshift|live|movie|series)/)[^/]+/[^/]+/"""), "$1***/***/")
            .replace(Regex("""(username|password)=[^&]*"""), "$1=***")
            // Portal (MAC) links: the MAC and the play token identify the account.
            .replace(Regex("""(?i)\b(mac|play_token|token|sn|device_id|deviceid)=[^&\s]*"""), "$1=***")
            // Xtream links without "/live": http://host:port/user/pass/123.ts
            .replace(Regex("""^(https?://[^/]+)/(?!\*\*\*)[^/]+/[^/]+/(\d+(?:\.[A-Za-z0-9]+)?(?:\?.*)?)$"""), "$1/***/***/$2")
}
