/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.recap

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.string

/**
 * The listening-review (Recap) detail fragment's recap check: a no-arg
 * boolean method containing the recap browse id. Verified against
 * 9.35 (fragment gib) and 9.50 (fragment glq), both extending
 * AbstractDetailPageFragment; the superclass check keeps other methods
 * that merely mention the browse id from matching.
 */
internal object RecapPageFingerprint : Fingerprint(
    returnType = "Z",
    parameters = emptyList(),
    filters = listOf(
        string("FEmusic_listening_review")
    ),
    custom = { _, classDef ->
        classDef.superclass?.contains("AbstractDetailPageFragment") == true
    }
)
