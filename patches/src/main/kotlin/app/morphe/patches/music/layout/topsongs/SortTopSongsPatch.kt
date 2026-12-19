/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.topsongs

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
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
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/SortTopSongsPatch;"

val sortTopSongsPatch = patch(
    name = "Sort top songs by play count",
    description = "Adds an option to sort the artist page \"Top songs\" shelf and the full \"Top songs\" page by play count, descending, with a sort button in the shelf header and page toolbar."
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

        // Add a sort button to the "Top songs" shelf header. The header
        // buttons container is cleared on every bind, so the button is
        // re-added at the end of the bind method.
        val headerFields = ShelfHeaderConstructorFingerprint.method.instructions
            .filter { it.opcode == Opcode.IPUT_OBJECT }
            .map { (it as ReferenceInstruction).reference as FieldReference }
            .distinctBy { it.name }
        val linearLayouts = headerFields.filter { it.type == "Landroid/widget/LinearLayout;" }
        val iconLinksField = linearLayouts[1]
        val titleField = headerFields.first { it.type == "Landroid/widget/TextView;" }

        ShelfHeaderBindFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(opcode(Opcode.RETURN_VOID)).forEach { index ->
                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        iget-object v0, p0, ${iconLinksField.definingClass}->${iconLinksField.name}:${iconLinksField.type}
                        iget-object v1, p0, ${titleField.definingClass}->${titleField.name}:${titleField.type}
                        invoke-static { v0, v1 }, $EXTENSION_CLASS->onShelfHeaderBound(Landroid/view/ViewGroup;Landroid/widget/TextView;)V
                    """
                )
            }
        }

        // Hook the detail page toolbar presenter (iuf.<init> / iuf.hd in 9.35.54).
        // The full "Top songs" page toolbar is TouchPassThroughToolbar containing
        // RelativeLayout -> (title_place_holder, menu_layout -> [search icon]).
        val detailFields = DetailPageToolbarConstructorFingerprint.method.instructions
            .filter { it.opcode == Opcode.IPUT_OBJECT }
            .map { (it as ReferenceInstruction).reference as FieldReference }
            .distinctBy { it.name }
        val detailToolbarField = detailFields.firstOrNull { it.type.endsWith("/Toolbar;") }
            ?: detailFields.first { it.type == "Landroid/view/View;" }
        val detailTitleField = detailFields.first { it.type == "Landroid/widget/TextView;" }

        // Hook at index 0 (not RETURN_VOID): D8/R8 overwrites p0 with this.f
        // (MenuItem) before return-void in iuf.hd, which triggers VerifyError.
        // The extension posts to the view looper so title.getText() is read
        // after setText() completes.
        DetailPageToolbarBindFingerprint.method.addInstructions(
            0,
            """
                iget-object v0, p0, ${detailToolbarField.definingClass}->${detailToolbarField.name}:${detailToolbarField.type}
                iget-object v1, p0, ${detailTitleField.definingClass}->${detailTitleField.name}:${detailTitleField.type}
                invoke-static { v0, v1 }, $EXTENSION_CLASS->onDetailToolbarBound(Landroid/view/View;Landroid/widget/TextView;)V
            """
        )
    }
}
