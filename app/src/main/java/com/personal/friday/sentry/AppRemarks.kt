package com.personal.friday.sentry

import java.util.Locale

/** What Friday says about an app when Gemini is not available. */
internal object AppRemarks {

    fun forApp(pkg: String, appName: String): String? {
        val lower = pkg.lowercase(Locale.ROOT)
        val random = java.util.Random()
        return when {
            // Social Media & Video Feeds
            lower.contains("instagram") -> {
                val pool = listOf(
                    "Sir, Instagram active hai. Quick check ya doomscroll session?",
                    "Sir, Instagram detected. Reels me mat phasiega, goals wait kar rahe hain.",
                    "Instagram protocol active, Sir. 10 reel ka limit yaad rakhiyega."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("youtube") -> {
                val pool = listOf(
                    "Sir, YouTube open hai. Knowledge video ya entertainment break?",
                    "YouTube feed active Sir. High focus mode on rakhein.",
                    "Sir, YouTube session detected. Subroutines standing by."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("twitter") || lower.contains("x.android") -> {
                val pool = listOf(
                    "Sir, X timeline active hai. Global updates scan kar rahe hain?",
                    "Sir, Twitter protocol active. Signal-to-noise ratio monitor kar rahi hoon."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("reddit") -> {
                val pool = listOf(
                    "Sir, Reddit exploration mode active. High value knowledge ya casual scroll?",
                    "Reddit thread active Sir. Stay focused on your primary objective."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("facebook") -> {
                "Sir, Facebook feed active. Quick check karke kaam par focus rakhein."
            }
            lower.contains("snapchat") -> {
                "Sir, Snapchat interface open hai. Tactical status updated."
            }
            lower.contains("linkedin") -> {
                "Sir, professional networking interface active. Career growth protocol online."
            }

            // Comms & Messaging
            lower.contains("whatsapp") -> {
                val pool = listOf(
                    "Sir, WhatsApp active hai. Need assistance with any drafting?",
                    "Sir, messaging hub online. Quick reply bhejna ho toh boliye."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("telegram") || lower.contains("discord") || lower.contains("slack") -> {
                "Sir, $appName comms channel online. Message delivery systems ready."
            }

            // Web Browsing & Search
            lower.contains("chrome") || lower.contains("browser") || lower.contains("firefox") || lower.contains("brave") -> {
                val pool = listOf(
                    "Sir, Chrome research session active. Systems standing by.",
                    "Web search active Sir. Need any data breakdown?",
                    "Sir, web exploration mode engaged. Research metrics look sharp."
                )
                pool[random.nextInt(pool.size)]
            }

            // Development / Engineering
            lower.contains("code") || lower.contains("github") || lower.contains("terminal") ||
            lower.contains("aide") || lower.contains("termux") -> {
                val pool = listOf(
                    "Sir, development workstation active. Peak engineering mode engaged.",
                    "Coding session detected Sir. All Friday subroutines at your command.",
                    "Sir, engineering workstation online. Let's build something remarkable."
                )
                pool[random.nextInt(pool.size)]
            }

            // Learning & Education
            lower.contains("duolingo") || lower.contains("learning") || lower.contains("udemy") || lower.contains("coursera") -> {
                val pool = listOf(
                    "Sir, Duolingo learning session detected. Streak aur knowledge dono badhte rehne chahiye!",
                    "Great to see learning protocol active, Sir. Cognitive metrics peak par hain."
                )
                pool[random.nextInt(pool.size)]
            }

            // Fitness & Health
            lower.contains("jawline") || lower.contains("fit") || lower.contains("health") || lower.contains("workout") -> {
                "Sir, physical optimization session active. Core stamina at maximum!"
            }

            // Creative / Photo Editing
            lower.contains("picsart") || lower.contains("beautyplus") || lower.contains("photo") ||
            lower.contains("camera") || lower.contains("canva") -> {
                "Sir, creative visual design interface active. High definition visual processing engaged."
            }

            // Shopping & Food
            lower.contains("amazon") || lower.contains("flipkart") || lower.contains("myntra") -> {
                val pool = listOf(
                    "Sir, shopping interface active. Stark budget protocol intact!",
                    "Sir, purchases review kar rahe hain kya? Best value parameter check karoon?"
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("zomato") || lower.contains("swiggy") || lower.contains("blinkit") || lower.contains("zepto") -> {
                "Sir, meal logistics active. Bio-fuel protocol align rakhiyega!"
            }

            // Finance & Trading
            lower.contains("zerodha") || lower.contains("groww") || lower.contains("binance") || lower.contains("angelone") -> {
                "Sir, financial portfolio & market metrics active. Capital management protocol secure."
            }

            // System / Settings
            lower.contains("settings") -> {
                "Sir, device system configuration accessed. Friday core monitoring active."
            }

            // Entertainment Streaming
            lower.contains("netflix") || lower.contains("hotstar") || lower.contains("primevideo") || lower.contains("spotify") -> {
                "Sir, entertainment streaming active. Enjoy your tactical leisure break!"
            }

            // Reliable default fallback for any other app
            else -> {
                if (appName.isNotBlank() && appName.length in 2..22) {
                    val pool = listOf(
                        "Sir, $appName active hai. Friday systems standing by.",
                        "Sir, $appName protocol engaged. Focus parameter high rakhein."
                    )
                    pool[random.nextInt(pool.size)]
                } else null
            }
        }
    }
}
