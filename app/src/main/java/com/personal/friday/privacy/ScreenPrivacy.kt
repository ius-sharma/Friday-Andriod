package com.personal.friday.privacy

import android.content.Context
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Decides how private a screen is before any of it may be sent to Gemini.
 * When in doubt it errs towards private: the cost is one missed remark from Edith.
 */
object ScreenPrivacy {

    enum class Level {
        /** Edith may look. */
        OPEN,

        /** Chats, mail, photos: Edith stays out, but Friday looks when asked to. */
        PERSONAL,

        /** Money, passwords, IDs: never sent, not even when asked. */
        SECRET
    }

    private val SECRET_PACKAGES = setOf(
        // UPI and wallets
        "com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "net.one97.paytm", "in.org.npci.upiapp",
        "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android", "com.naviapp", "money.super.payments",
        "com.samsung.android.spay", "com.google.android.apps.walletnfcrel", "com.paypal.android.p2pmobile",
        // Banks
        "com.sbi.sbifreedomplus", "com.sbi.lotusintouch", "com.snapwork.hdfc", "com.csam.icici.bank.imobile",
        "com.axis.mobile", "com.msf.kbank.mobile", "com.epifi.paisa", "money.jupiter", "indwin.c3.shareapp",
        // Investing and crypto
        "com.nextbillion.groww", "com.zerodha.kite3", "com.zerodha.coin", "in.upstox.app", "com.msf.angelmobile",
        "com.binance.dev", "com.wrx.wazirx", "com.coindcx.btc", "com.coinbase.android",
        // Passwords, codes and IDs
        "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.authy.authy",
        "com.x8bit.bitwarden", "com.onepassword.android", "com.lastpass.lpandroid", "keepass2android.keepass2android",
        "com.digilocker.android", "in.gov.uidai.maadhaarplus"
    )

    private val PERSONAL_PACKAGES = setOf(
        // Chats and SMS
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thunderdog.challegram",
        "org.thoughtcrime.securesms", "com.google.android.apps.messaging", "com.samsung.android.messaging",
        "com.android.mms", "com.facebook.orca", "com.discord", "com.slack", "com.microsoft.teams",
        "com.snapchat.android", "com.viber.voip", "com.skype.raider", "com.google.android.apps.dynamite",
        "com.truecaller", "com.bumble.app", "com.tinder", "co.hinge.app",
        // Mail
        "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail",
        // Photos
        "com.google.android.apps.photos", "com.sec.android.gallery3d", "com.miui.gallery", "com.coloros.gallery3d",
        "com.oneplus.gallery", "com.vivo.gallery",
        // An open notification shade shows messages from every app
        "com.android.systemui"
    )

    private val SECRET_IN_PACKAGE = Regex("""bank|wallet|npci|(?:^|[._])upi|upi(?:$|[._])|authenticator|keepass|password""")
    private val SECRET_IN_LABEL = Regex("""\b(?:\w*bank|banking|upi|wallet|pay|money|loans?|demat|trading|authenticator|passwords?)\b""")
    private val PERSONAL_IN_PACKAGE = Regex("""gallery|messenger|messaging|\.mms|\.sms""")

    private val SECRET_ON_SCREEN = Regex(
        """\b(?:upi pin|atm pin|m-?pin|cvv|enter (?:the |your )?otp|card number|net ?banking|recovery phrase|seed phrase)\b"""
    )
    private val SECRET_SITE = Regex("""bank|paytm|phonepe|razorpay|paypal|billdesk|payu|ccavenue|zerodha|groww|upstox|uidai|digilocker""")
    private val PERSONAL_SITE = Regex("""web\.whatsapp|web\.telegram|mail\.google|outlook\.|/direct/|messages\.google|photos\.google""")
    private val ADDRESS_BAR_IDS = listOf("url_bar", "location_bar_edit_text", "toolbar_url_view", "url_field", "addressbar")
    private val CHAT_IDS = listOf("direct_thread", "row_thread_composer", "thread_message", "message_list")

    private val packageLevels = ConcurrentHashMap<String, Level>()

    fun ofPackage(context: Context, packageName: String): Level {
        val pkg = packageName.lowercase(Locale.ROOT)
        return packageLevels.getOrPut(pkg) {
            val label = try {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
            } catch (_: Exception) {
                ""
            }
            classifyApp(pkg, label)
        }
    }

    internal fun classifyApp(pkg: String, label: String): Level = when {
        pkg in SECRET_PACKAGES -> Level.SECRET
        pkg in PERSONAL_PACKAGES -> Level.PERSONAL
        SECRET_IN_PACKAGE.containsMatchIn(pkg) || SECRET_IN_LABEL.containsMatchIn(label.lowercase(Locale.ROOT)) -> Level.SECRET
        PERSONAL_IN_PACKAGE.containsMatchIn(pkg) -> Level.PERSONAL
        else -> Level.OPEN
    }

    /** Looks inside an app for password fields, payment forms, bank sites and open chats. */
    fun ofContent(root: AccessibilityNodeInfo): Level {
        var level = Level.OPEN
        var remaining = MAX_NODES

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || level == Level.SECRET || depth > MAX_DEPTH || remaining-- <= 0) return
            if (node.isVisibleToUser) {
                val text = listOfNotNull(node.text, node.hintText, node.contentDescription).joinToString(" ")
                val found = if (node.isPassword) Level.SECRET else classifyNode(node.viewIdResourceName.orEmpty(), text)
                level = maxOf(level, found)
            }
            for (i in 0 until node.childCount) visit(node.getChild(i), depth + 1)
        }

        visit(root, 0)
        return level
    }

    internal fun classifyNode(viewId: String, text: String): Level {
        val lower = text.lowercase(Locale.ROOT)
        val id = viewId.lowercase(Locale.ROOT)
        val isAddressBar = ADDRESS_BAR_IDS.any { id.endsWith(it) }
        return when {
            SECRET_ON_SCREEN.containsMatchIn(lower) -> Level.SECRET
            isAddressBar && SECRET_SITE.containsMatchIn(lower) -> Level.SECRET
            isAddressBar && PERSONAL_SITE.containsMatchIn(lower) -> Level.PERSONAL
            CHAT_IDS.any { id.contains(it) } -> Level.PERSONAL
            else -> Level.OPEN
        }
    }

    private const val MAX_NODES = 600
    private const val MAX_DEPTH = 40
}
