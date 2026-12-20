package com.dshwatch.ui.canvas

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CanvasRegressionTest {
    @Test fun scriptsShareTheirBase() {
        for (src in listOf("x_i^2", "x^2_i")) {
            assertThat(Latex.parse(src)).isEqualTo(Latex.parse("x_{i}^{2}"))
        }
    }

    @Test(timeout = 2000) fun deepGroupsAlwaysAdvance() {
        assertThat(Latex.parse("{".repeat(50) + "x" + "}".repeat(50) + "z").toString()).contains("z")
    }

    @Test fun inlinePolygonSetsViewport() {
        val scene = Geometry.parse("""{"polygons":[[[11,80],[14,81],[15,90]]]}""")!!
        assertThat(scene.minX).isLessThan(11f)
        assertThat(scene.maxY).isGreaterThan(90f)
    }

    @Test fun angleAloneHasBounds() {
        val scene = Geometry.parse("""{"angles":[{"at":[5,6],"from":[5,10],"to":[9,6]}]}""")!!
        assertThat(scene.maxX).isGreaterThan(9f)
        assertThat(scene.maxY).isGreaterThan(10f)
    }

    @Test fun malformedCoordinatesAreLocal() {
        val scene = Geometry.parse("""{"texts":[{"at":[[],3],"text":"bad"},{"pos":[2,3],"text":"ok"}],"circles":[{"center":[1,0],"radius":4},{"center":[0,0],"r":"Infinity"}]}""")!!
        assertThat(scene.texts).hasSize(1)
        assertThat(scene.circles.single().r).isEqualTo(4f)
    }

    @Test fun largeAxesStayBounded() {
        assertThat(axisStep(1e10f, 1e-8f)).isAtLeast(1e10f / 64)
    }
}
