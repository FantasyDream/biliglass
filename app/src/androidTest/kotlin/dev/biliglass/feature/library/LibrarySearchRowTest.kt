package dev.biliglass.feature.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibrarySearchRowTest {
    @get:Rule val rule = createComposeRule()

    @Test fun submitsAndClearsWithoutRequiringAnotherSubmit() {
        var keyword by mutableStateOf("")
        var appliedKeyword by mutableStateOf("")
        var submissions = 0
        rule.setContent {
            BiliGlassTheme {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    val focus = remember { FocusRequester() }
                    LibrarySearchRow(
                        value = keyword,
                        onValueChange = { keyword = it },
                        placeholder = "搜索收藏夹内容",
                        focusRequester = focus,
                        onSubmit = {
                            submissions += 1
                            appliedKeyword = keyword.trim()
                        },
                        onClear = {
                            keyword = ""
                            appliedKeyword = ""
                        },
                        inputTestTag = "favorite_search_input",
                    )
                }
            }
        }

        rule.onNodeWithText("搜索收藏夹内容", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("library_search_clear").assertDoesNotExist()
        rule.onNodeWithTag("favorite_search_input").assertHeightIsEqualTo(48.dp).performTextInput("测试")
        rule.onNodeWithTag("library_search_submit").performClick()
        rule.runOnIdle {
            assertEquals("测试", appliedKeyword)
            assertEquals(1, submissions)
        }
        rule.onNodeWithTag("library_search_clear").performClick()
        rule.runOnIdle {
            assertEquals("", keyword)
            assertEquals("", appliedKeyword)
        }
        rule.onNodeWithTag("library_search_clear").assertDoesNotExist()
        rule.onNodeWithText("搜索收藏夹内容", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("favorite_search_input").assertHeightIsEqualTo(48.dp)
    }
}
