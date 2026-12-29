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
 * boolean method containing the recap browse id.
 *
 * Verified against stock APK dex: 9.15.51 jpb.C()Z, 9.35.54 gib.C()Z,
 * 9.44.56 gmd.D()Z and 9.50.51 glq.D()Z are each the only no-arg boolean
 * method referencing the browse id. Other methods mentioning the browse
 * id take parameters or return void, so return type plus parameters
 * already keep them from matching. Do not add a superclass check: the
 * fragment superclass is obfuscated in dex (gho in 9.35.54, glc in
 * 9.50.51), never the decompiled AbstractDetailPageFragment name.
 */
internal object RecapPageFingerprint : Fingerprint(
    returnType = "Z",
    parameters = emptyList(),
    filters = listOf(
        string("FEmusic_listening_review")
    )
)
