package dev.biliglass.designsystem.components

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliIconsTest {
    @Test fun allLazyPathsParseOnTheSharedGrid() {
        val getters = BiliIcons::class.java.declaredMethods.filter {
            it.returnType == ImageVector::class.java && it.parameterCount == 0 && it.name.startsWith("get")
        }
        assertTrue(getters.isNotEmpty())
        getters.forEach { getter ->
            val icon = getter.invoke(BiliIcons) as ImageVector
            assertEquals(getter.name, 24.dp, icon.defaultWidth)
            assertEquals(getter.name, 24.dp, icon.defaultHeight)
            assertTrue(getter.name, icon.root.size > 0)
        }
    }
}
