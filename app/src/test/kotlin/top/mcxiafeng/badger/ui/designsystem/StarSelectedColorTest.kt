package top.mcxiafeng.badger.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.AppearanceAccent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StarSelectedColorTest {
    /** HSV 往返经过 8-bit ARGB 量化,色相/分量允许小容差 */
    private val hsvTolerance = 0.05f

    @Test
    fun boostedColorKeepsHueWhileSaturationAndValueIncrease() {
        // 全部强调色(浅色/深色两套)都验证:色相不变,S/V 抬高且不超 1
        val allAccents = AppearanceAccent.entries.flatMap { listOf(Color(it.lightArgb.toLong()), Color(it.darkArgb.toLong())) }
        allAccents.forEach { accent ->
            val boosted = accent.boostSaturationAndValue(STAR_SELECTED_SATURATION_BOOST, STAR_SELECTED_VALUE_BOOST)
            val (h1, s1, v1) = accent.toHsv()
            val (h2, s2, v2) = boosted.toHsv()
            assertThat(h2).isWithin(hsvTolerance * 10).of(h1)
            assertThat(s2).isWithin(hsvTolerance).of((s1 + STAR_SELECTED_SATURATION_BOOST).coerceAtMost(1f))
            assertThat(v2).isWithin(hsvTolerance).of((v1 + STAR_SELECTED_VALUE_BOOST).coerceAtMost(1f))
            // 提升后必须仍然可辨:饱和度与明度都不低于原值
            assertThat(s2).isAtLeast(s1)
            assertThat(v2).isAtLeast(v1)
        }
    }

    @Test
    fun boostedColorClampsNearWhiteAndFullSaturatedInputs() {
        // 已经全饱和/全亮的颜色不越界:仍然 clamp 在 1
        val fullSaturated = Color(0xFFFF0000)
        val boostedFull = fullSaturated.boostSaturationAndValue(STAR_SELECTED_SATURATION_BOOST, STAR_SELECTED_VALUE_BOOST)
        val (h, s, v) = boostedFull.toHsv()
        assertThat(h).isWithin(hsvTolerance).of(0f)
        assertThat(s).isWithin(hsvTolerance).of(1f)
        assertThat(v).isWithin(hsvTolerance).of(1f)

        // 灰色(无饱和度)提饱和后仍是无彩色偏移的灰,只变亮
        val gray = Color(0xFF808080)
        val boostedGray = gray.boostSaturationAndValue(STAR_SELECTED_SATURATION_BOOST, STAR_SELECTED_VALUE_BOOST)
        val (_, sg, vg) = boostedGray.toHsv()
        assertThat(sg).isWithin(hsvTolerance).of(STAR_SELECTED_SATURATION_BOOST)
        assertThat(vg).isGreaterThan(0.5f)
    }

    private fun Color.toHsv(): FloatArray {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(toArgb(), hsv)
        return hsv
    }
}
