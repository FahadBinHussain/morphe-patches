/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.recap

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.opcode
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
    description = "Adds a floating \"Recap video (auto)\" button on the listening review (Recap) page. " +
        "One tap auto-scrolls through every recap card by itself and saves them " +
        "as an MP4 video in Movies/YTRecap - no swiping or watching needed."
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
        // Capture the fragment at entry (p0 may be overwritten before the
        // return, which would VerifyError), then pass only the boolean
        // result through the extension at each return; it shows the
        // capture button on true.
        RecapPageFingerprint.method.apply {
            if (!AccessFlags.STATIC.isSet(accessFlags)) {
                addInstructions(
                    0,
                    "invoke-static { p0 }, $EXTENSION_CLASS->onRecapFragment(Ljava/lang/Object;)V"
                )
            }
            findInstructionIndicesReversedOrThrow(opcode(Opcode.RETURN)).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->onRecapPage(Z)Z
                        move-result v$register
                    """
                )
            }
        }
    }
}
