/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.recap

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/RecapVideoPatch;"

val downloadRecapVideoPatch = patch(
    name = "Download recap as video",
    description = "Adds a floating \"Recap video\" button on the listening review (Recap) page. " +
        "Tap it, swipe through the recap cards, then tap again to save the captured cards " +
        "as an MP4 video in Movies/YTRecap."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_music_download_recap_video", summary = true)
        )

        // The recap check returns true only on the listening-review page.
        // Pass the result (and the fragment, when the method is not static)
        // through the extension, which shows the capture button on true.
        RecapPageFingerprint.method.apply {
            val isStatic = AccessFlags.STATIC.isSet(accessFlags)
            findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                val call = if (isStatic) {
                    "invoke-static { v$register }, $EXTENSION_CLASS->onRecapPage(Z)Z"
                } else {
                    "invoke-static { v$register, p0 }, " +
                        "$EXTENSION_CLASS->onRecapPage(ZLjava/lang/Object;)Z"
                }
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        $call
                        move-result v$register
                    """
                )
            }
        }
    }
}
