/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.topsongs

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

/**
 * Constructor of the music shelf header presenter, matched at the layout inflation.
 */
internal object ShelfHeaderConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "music_shelf_header"),
        methodCall(
            "Landroid/view/View;->inflate(Landroid/content/Context;ILandroid/view/ViewGroup;)Landroid/view/View;",
            location = MatchAfterWithin(3)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Binds a shelf header. The header buttons container is cleared and refilled
 * with the server buttons on every bind.
 */
internal object ShelfHeaderBindFingerprint : Fingerprint(
    classFingerprint = ShelfHeaderConstructorFingerprint,
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        string("isStickyHeader")
    )
)

/**
 * Constructor of the detail page toolbar presenter (`detail_page_toolbar`,
 * `title_place_holder`, `detail_page_app_bar`), verified in YTM 9.35.54 (`iuf.<init>`).
 */
internal object DetailPageToolbarConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("L", "Landroid/view/View;"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "detail_page_toolbar"),
        resourceLiteral(ResourceType.ID, "title_place_holder"),
        resourceLiteral(ResourceType.ID, "detail_page_app_bar"),
        resourceLiteral(ResourceType.ID, "action_search"),
    )
)

/**
 * Binds the detail page toolbar title (`title_place_holder.setText(...)`).
 * Verified in YTM 9.35.54 (`iuf.hd`).
 */
internal object DetailPageToolbarBindFingerprint : Fingerprint(
    classFingerprint = DetailPageToolbarConstructorFingerprint,
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        methodCall("Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V"),
    )
)
