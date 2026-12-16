package cl.duoc.deepsource.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 31)
class DialogBackdropTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun onlyTheTopWindowIsSharpAndUnderlyingWindowsRecoverInOrder() {
        compose.setContent {
            DeepSourceTheme {
                DialogBackdropHost(Modifier.fillMaxSize()) {
                    var parentOpen by remember { mutableStateOf(false) }
                    var childOpen by remember { mutableStateOf(false) }
                    Column(Modifier.safeDrawingPadding()) {
                        ContrastPattern("screen")
                        DialogTextButton("Abrir padre", onClick = { parentOpen = true })
                    }
                    if (parentOpen) {
                        ResizingDialog(onDismissRequest = { parentOpen = false }) {
                            Column {
                                ContrastPattern("parent")
                                DialogTextButton("Abrir hijo", onClick = { childOpen = true })
                                DialogTextButton("Cerrar padre", onClick = { parentOpen = false })
                            }
                        }
                    }
                    if (childOpen) {
                        DeepSourceAlertDialog(
                            onDismissRequest = { childOpen = false },
                            title = { Text("Confirmación") },
                            text = { ContrastPattern("child") },
                            confirmButton = { DialogTextButton("Cerrar hijo", onClick = { childOpen = false }) }
                        )
                    }
                }
            }
        }

        assertContrast("screen", sharp = true)
        compose.onNodeWithText("Abrir padre").performClick()
        assertContrast("screen", sharp = false)
        assertContrast("parent", sharp = true)
        compose.onNodeWithText("Abrir hijo").performClick()
        assertContrast("screen", sharp = false)
        assertContrast("parent", sharp = false)
        assertContrast("child", sharp = true)
        compose.onNodeWithText("Cerrar hijo").performClick()
        assertContrast("parent", sharp = true)
        assertContrast("screen", sharp = false)
        compose.onNodeWithText("Cerrar padre").performClick()
        assertContrast("screen", sharp = true)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun assertContrast(tag: String, sharp: Boolean) {
        val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        val samples = (pixels.width / 4 until pixels.width * 3 / 4)
            .map { x -> pixels[x, pixels.height / 2].red }
        val contrast = samples.max() - samples.min()
        assertTrue("$tag, nítido=$sharp, contraste=$contrast", if (sharp) contrast > 0.8f else contrast < 0.2f)
    }
}

@androidx.compose.runtime.Composable
private fun ContrastPattern(tag: String) {
    Canvas(Modifier.size(120.dp, 40.dp).testTag(tag)) {
        drawRect(Color.Black)
        val stripe = 3.dp.toPx()
        var x = 0f
        while (x < size.width) {
            drawRect(Color.White, topLeft = Offset(x, 0f), size = Size(stripe, size.height))
            x += stripe * 2
        }
    }
}
