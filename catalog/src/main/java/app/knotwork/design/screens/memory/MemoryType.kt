@file:Suppress("MagicNumber") // Type-scale token file: every literal is a spec value.

package app.knotwork.design.screens.memory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.knotwork.design.tokens.KnotworkTextStyles

/**
 * Per-element typography for the Memory Manager screen, transcribed verbatim
 * from the designer's "Memory Manager — Typography & Sizing Spec".
 *
 * The screen intentionally undershoots the Material 3 scale by 1–2 steps for
 * density. These styles use the current sans and mono families with their own
 * sizes, weights and tracking. Sizes and tracking are in `sp`.
 */
internal object MemoryType {

    @get:Composable
    @get:ReadOnlyComposable
    private val sans get() = KnotworkTextStyles.BodyBase

    @get:Composable
    @get:ReadOnlyComposable
    private val mono get() = KnotworkTextStyles.MonoSm

    // App bar
    @get:Composable
    @get:ReadOnlyComposable
    val appBarTitle: TextStyle get() = sans.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val appBarSubtitle: TextStyle
        get() = mono.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.2.sp, lineHeight = 16.sp)

    // Overview / stats header
    @get:Composable
    @get:ReadOnlyComposable
    val overviewCount: TextStyle
        get() = sans.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, lineHeight = 26.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val overviewUnit: TextStyle get() = sans.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val overviewMeta: TextStyle get() = mono.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val overviewLegend: TextStyle get() = mono.copy(
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 14.sp,
    )

    // Sort / range row
    @get:Composable
    @get:ReadOnlyComposable
    val sortLabel: TextStyle
        get() = mono.copy(fontSize = 11.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.6.sp, lineHeight = 14.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val control: TextStyle get() = sans.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 16.sp)

    // Group headers
    @get:Composable
    @get:ReadOnlyComposable
    val groupHeader: TextStyle
        get() = mono.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp, lineHeight = 14.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val groupCount: TextStyle get() = mono.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Normal, lineHeight = 14.sp)

    // Card
    @get:Composable
    @get:ReadOnlyComposable
    val cardTitle: TextStyle get() = sans.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val cardBody: TextStyle get() = sans.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val sourceTag: TextStyle
        get() = mono.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, lineHeight = 12.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val cardTags: TextStyle get() = mono.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val score: TextStyle get() = mono.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val timestamp: TextStyle get() = mono.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Normal, lineHeight = 14.sp)

    // Detail sheet
    @get:Composable
    @get:ReadOnlyComposable
    val detailTitle: TextStyle
        get() = sans.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp, lineHeight = 26.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val detailBody: TextStyle get() = sans.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Normal, lineHeight = 21.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val provKey: TextStyle
        get() = mono.copy(
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = 0.4.sp,
            lineHeight = 14.sp,
        )

    @get:Composable
    @get:ReadOnlyComposable
    val provValue: TextStyle get() = sans.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 16.sp)

    // Compaction dialog
    @get:Composable
    @get:ReadOnlyComposable
    val compactTitle: TextStyle get() = sans.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val compactBody: TextStyle get() = sans.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val statValue: TextStyle get() = mono.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp)

    @get:Composable
    @get:ReadOnlyComposable
    val statLabel: TextStyle
        get() = mono.copy(fontSize = 10.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.4.sp, lineHeight = 14.sp)
}
