package com.example.network

object CoverImageResolver {

    /**
     * Builds a comprehensive, prioritized list of candidate URLs for a scene cover image.
     * Order of preference:
     * 1. The provided primary URL (High Quality if available).
     * 2. Any explicit fallback/backup URL (Low Quality or alternative).
     * 3. Extra fallbacks from gallery or metadata fields.
     * 4. Intelligent cross-resolution variations (High Quality <-> Low Quality).
     * 5. Multi-CDN mirrored domain variations (ci <-> di <-> ei <-> fi for phncdn).
     */
    fun buildCoverFallbackChain(
        primaryUrl: String?,
        fallbackUrl: String? = null,
        extraFallbacks: List<String> = emptyList()
    ): List<String> {
        val candidates = linkedSetOf<String>()

        fun addCandidate(raw: String?) {
            val clean = raw?.trim()?.replace("\\/", "/")?.trim() ?: return
            if (clean.isNotBlank() &&
                !clean.startsWith("data:", ignoreCase = true) &&
                !clean.contains("blank.gif", ignoreCase = true) &&
                (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true))
            ) {
                candidates.add(clean)
            }
        }

        addCandidate(primaryUrl)
        addCandidate(fallbackUrl)
        extraFallbacks.forEach { addCandidate(it) }

        val snapshot = candidates.toList()
        for (url in snapshot) {
            candidates.addAll(generateAlternativeVariants(url))
        }

        return candidates.toList()
    }

    private fun generateAlternativeVariants(url: String): List<String> {
        val variants = mutableListOf<String>()
        val lower = url.lowercase()

        // 1. Pornhub CDN (phncdn.com) intelligent quality & CDN switching
        if (lower.contains("phncdn.com")) {
            // A) thumbs_40 (High Quality) <-> thumbs_20 <-> thumbs_5 (Low Quality)
            if (url.contains("/thumbs_40/")) {
                variants.add(url.replace("/thumbs_40/", "/thumbs_20/"))
                variants.add(url.replace("/thumbs_40/", "/thumbs_5/"))
            } else if (url.contains("/thumbs_20/")) {
                variants.add(url.replace("/thumbs_20/", "/thumbs_40/"))
                variants.add(url.replace("/thumbs_20/", "/thumbs_5/"))
            } else if (url.contains("/thumbs_5/")) {
                variants.add(url.replace("/thumbs_5/", "/thumbs_20/"))
                variants.add(url.replace("/thumbs_5/", "/thumbs_40/"))
            } else if (url.contains("/thumbs_10/")) {
                variants.add(url.replace("/thumbs_10/", "/thumbs_20/"))
                variants.add(url.replace("/thumbs_10/", "/thumbs_40/"))
            }

            // B) Strip time/session-restricted hash modifier (m=...)(mh=...) if it exists,
            // as plain unmodified or standard transform may be accepted by CDN
            if (url.contains("(mh=")) {
                val withoutMh = url.replace(Regex("""\(mh=[^)]+\)"""), "")
                if (withoutMh != url) {
                    variants.add(withoutMh)
                }
            }

            // C) CDN hostname mirrors (ci <-> di <-> ei <-> fi)
            val cdnHosts = listOf("ci.phncdn.com", "di.phncdn.com", "ei.phncdn.com", "fi.phncdn.com")
            val currentHost = cdnHosts.firstOrNull { lower.contains(it) }
            if (currentHost != null) {
                for (otherHost in cdnHosts) {
                    if (otherHost != currentHost) {
                        variants.add(url.replace(currentHost, otherHost))
                    }
                }
            }

            // D) HTTPS enforcement
            if (url.startsWith("http://", ignoreCase = true)) {
                variants.add("https" + url.substring(4))
            }
        }

        // 2. SexMex CDN intelligent full <-> thumb switching
        if (lower.contains("sexmex.xxx") || lower.contains("sexmex-cdn")) {
            if (url.contains("/contentthumbs/full/")) {
                variants.add(url.replace("/contentthumbs/full/", "/contentthumbs/thumb/"))
            } else if (url.contains("/contentthumbs/thumb/")) {
                variants.add(url.replace("/contentthumbs/thumb/", "/contentthumbs/full/"))
            }
        }

        // 3. StashDB images switching
        if (lower.contains("stashdb.org/images/")) {
            variants.add(url.replace("stashdb.org/images/", "images.stashdb.org/"))
        } else if (lower.contains("images.stashdb.org/")) {
            variants.add(url.replace("images.stashdb.org/", "stashdb.org/images/"))
        }

        return variants.filter { it.isNotBlank() && it != url }
    }
}
