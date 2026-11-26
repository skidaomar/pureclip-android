package com.pureclip.app.domain

import java.net.URI

enum class VideoPlatform {
    TIKTOK,
    INSTAGRAM
}

sealed interface LinkParseResult {
    data class Valid(
        val platform: VideoPlatform,
        val normalizedUrl: String
    ) : LinkParseResult

    data class Invalid(val reason: String) : LinkParseResult
}

object MediaLinkParser {
    private val URL_REGEX = Regex("""https?://[^\s]+""", RegexOption.IGNORE_CASE)

    private val TIKTOK_HOSTS = setOf(
        "tiktok.com",
        "www.tiktok.com",
        "m.tiktok.com",
        "vm.tiktok.com",
        "vt.tiktok.com"
    )

    private val INSTAGRAM_HOSTS = setOf(
        "instagram.com",
        "www.instagram.com",
        "m.instagram.com",
        "instagr.am"
    )

    /**
     * Extracts and validates the first TikTok or Instagram video URL from raw clipboard or share text.
     * Share intents often include captions like "Check out this reel! https://www.instagram.com/reel/..."
     */
    fun parse(rawInput: String): LinkParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return LinkParseResult.Invalid("Paste a TikTok or Instagram video link first.")
        }

        val extractedUrl = URL_REGEX.find(trimmed)?.value
            ?.trimEnd('.', ',', ')', ']', '"', '\'')
            ?: return LinkParseResult.Invalid("No valid link found. Paste a full https:// URL.")

        val uri = try {
            URI(extractedUrl)
        } catch (_: Exception) {
            return LinkParseResult.Invalid("That link looks malformed. Check the URL and try again.")
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return LinkParseResult.Invalid("Only standard web links (https://) are supported.")
        }

        val host = uri.host?.lowercase()?.removePrefix("www.")?.let { base ->
            // Re-check original host against strict allowlists
            uri.host?.lowercase() ?: base
        } ?: return LinkParseResult.Invalid("The link is missing a valid domain.")

        val path = uri.path.orEmpty()

        return when {
            host in TIKTOK_HOSTS -> {
                val isShortLink = host == "vm.tiktok.com" || host == "vt.tiktok.com" || path.startsWith("/t/")
                val isVideoPath = path.contains("/video/") || path.contains("/photo/")
                if (!isShortLink && !isVideoPath) {
                    LinkParseResult.Invalid("Paste a specific TikTok video link, not a profile page.")
                } else {
                    LinkParseResult.Valid(VideoPlatform.TIKTOK, extractedUrl)
                }
            }

            host in INSTAGRAM_HOSTS -> {
                val isShortLink = host == "instagr.am"
                val isReelOrPost = path.startsWith("/reel/") ||
                    path.startsWith("/reels/") ||
                    path.startsWith("/p/") ||
                    path.startsWith("/tv/")
                if (!isShortLink && !isReelOrPost) {
                    LinkParseResult.Invalid("Paste an Instagram Reel or video post link (/reel/ or /p/).")
                } else {
                    LinkParseResult.Valid(VideoPlatform.INSTAGRAM, extractedUrl)
                }
            }

            else -> LinkParseResult.Invalid("Unsupported site. Only TikTok and Instagram links are supported.")
        }
    }
}
