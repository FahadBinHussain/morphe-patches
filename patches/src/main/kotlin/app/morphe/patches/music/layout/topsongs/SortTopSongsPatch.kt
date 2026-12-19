/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.topsongs

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.findInstructionIndicesReversedOrThrow
import app.morphe.patches.music.layout.hide.general.MusicShelfItemsFingerprint
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/SortTopSongsPatch;"

val sortTopSongsPatch = patch(
    name = "Sort top songs by play count",
    description = "Adds an option to sort the artist page \"Top songs\" shelf by play count, descending."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.FEED.addPreferences(
            SwitchPreference("morphe_music_sort_top_songs_by_play_count", summary = true)
        )

        // The shelf items method returns the renderers of a music shelf.
        // Sort the returned list before it reaches the adapter, but only
        // for the artist "Top songs" shelf (checked in the extension).
        MusicShelfItemsFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(opcode(Opcode.RETURN_OBJECT)).forEach { index ->
                val listRegister = getInstruction<OneRegisterInstruction>(index).registerA
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$listRegister, p0 }, $EXTENSION_CLASS->sortTopSongs(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;
                        move-result-object v$listRegister
                    """
                )
            }
        }
    }
}
