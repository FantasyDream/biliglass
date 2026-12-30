package dev.biliglass.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.live.LiveRepository
import dev.biliglass.data.live.LiveRoomCard
import dev.biliglass.data.network.ApiResult
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LiveRoom
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LiveSearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val cards: List<LiveRoomCard> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
)

class LiveSearchViewModel(
    private val repository: LiveRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LiveSearchUiState())
    val state: StateFlow<LiveSearchUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var appendJob: Job? = null
    private var generation = 0
    private var initialized = false

    fun initialize(keyword: String) {
        if (initialized) return
        initialized = true
        val trimmed = keyword.trim()
        if (trimmed.isNotEmpty()) {
            _state.update { it.copy(query = keyword, submittedQuery = trimmed) }
            reload()
        }
    }

    fun updateQuery(value: String) {
        _state.update { it.copy(query = value) }
        if (value.isBlank()) clear()
    }

    fun submit() {
        val keyword = _state.value.query.trim()
        if (keyword.isEmpty()) {
            clear()
            return
        }
        _state.update { it.copy(submittedQuery = keyword, error = null) }
        reload()
    }

    fun clear() {
        generation++
        loadJob?.cancel()
        appendJob?.cancel()
        appendJob = null
        _state.update {
            it.copy(
                submittedQuery = "",
                cards = emptyList(),
                page = 1,
                hasMore = false,
                loading = false,
                loadingMore = false,
                error = null,
            )
        }
    }

    fun retry() {
        if (_state.value.submittedQuery.isNotBlank()) reload()
    }

    fun refresh() {
        if (_state.value.submittedQuery.isNotBlank()) reload()
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.loadingMore || !current.hasMore) return
        val nextPage = current.page + 1
        val activeGeneration = generation
        _state.update { it.copy(loadingMore = true, error = null) }
        appendJob?.cancel()
        appendJob = viewModelScope.launch {
            val result = repository.searchRooms(keyword = current.submittedQuery, page = nextPage)
            if (activeGeneration != generation) return@launch
            when (result) {
                is ApiResult.Failure -> _state.update {
                    it.copy(loadingMore = false, error = friendlyMessage(result.error))
                }
                is ApiResult.Success -> _state.update { state ->
                    val existing = state.cards.mapTo(HashSet()) { it.roomId }
                    val appended = result.value.items.filter { existing.add(it.roomId) }
                    state.copy(
                        cards = state.cards + appended,
                        page = result.value.page,
                        hasMore = result.value.hasMore && appended.isNotEmpty(),
                        loadingMore = false,
                        error = null,
                    )
                }
            }
        }
    }

    private fun reload() {
        val keyword = _state.value.submittedQuery
        if (keyword.isBlank()) {
            clear()
            return
        }
        generation++
        val activeGeneration = generation
        loadJob?.cancel()
        appendJob?.cancel()
        appendJob = null
        _state.update {
            it.copy(loading = true, loadingMore = false, error = null, cards = emptyList(), page = 1, hasMore = false)
        }
        loadJob = viewModelScope.launch {
            val result = repository.searchRooms(keyword = keyword, page = 1)
            if (activeGeneration != generation) return@launch
            when (result) {
                is ApiResult.Failure -> _state.update {
                    it.copy(loading = false, error = friendlyMessage(result.error))
                }
                is ApiResult.Success -> _state.update {
                    it.copy(
                        cards = result.value.items.distinctBy { card -> card.roomId },
                        page = result.value.page,
                        hasMore = result.value.hasMore,
                        loading = false,
                        error = null,
                    )
                }
            }
        }
    }

    private fun friendlyMessage(error: DomainError): String = when (error) {
        is DomainError.LoginExpired -> "请先登录后查看关注直播"
        is DomainError.Verification -> "请求被风控验证拦截，请稍后重试"
        else -> error.message
    }
}

@Composable
fun LiveSearchPage(
    modifier: Modifier = Modifier,
    keyword: String = "",
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val repository = remember(app) { LiveRepository(app.apiClient) }
    val factory = remember(repository) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LiveSearchViewModel(repository) as T
        }
    }
    val viewModel: LiveSearchViewModel = viewModel(key = "live_search", factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val gridState = rememberLazyGridState()
    val colors = ExtendedTheme.colors
    var focusedOnEntry by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.initialize(keyword)
        if (!focusedOnEntry) {
            focusedOnEntry = true
            delay(120L)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }
    LaunchedEffect(state.submittedQuery) {
        runCatching { gridState.scrollToItem(0) }
    }
    LiveGridPrefetch(
        grid = gridState,
        cards = state.cards,
        enabled = state.hasMore && !state.loading && !state.loadingMore && state.error == null,
        onLoadMore = viewModel::loadMore,
    )

    fun hideKeyboard() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun submit() {
        val trimmed = state.query.trim()
        if (trimmed.isEmpty()) {
            viewModel.clear()
            focusRequester.requestFocus()
            keyboard?.show()
            return
        }
        viewModel.submit()
        hideKeyboard()
    }

    val close: () -> Unit = {
        hideKeyboard()
        navigator.navigateUp()
    }
    val field: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(colors.searchField, Corners.full)
                .clip(Corners.full)
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = BiliIcons.Search,
                contentDescription = null,
                tint = colors.onSearchField,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = state.query,
                onValueChange = viewModel::updateQuery,
                singleLine = true,
                textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .testTag("live_search_input"),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.query.isEmpty()) {
                            Text(
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                text = "搜索直播间或主播",
                                style = TextStyles.bodyCompact,
                                color = colors.onSearchField,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            if (state.query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                viewModel.updateQuery("")
                                focusRequester.requestFocus()
                                keyboard?.show()
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = BiliIcons.Close,
                        contentDescription = "清空搜索",
                        tint = colors.searchField,
                        modifier = Modifier.size(18.dp).background(colors.textSecondary, Corners.full).padding(3.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .height(48.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = { submit() },
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("搜索", style = TextStyles.label, color = colors.accent)
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("live_search_page"),
        backgroundColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            GlassTopBar(
                title = field,
                navigationIcon = { GlassIconButton(BiliIcons.ArrowBack, "返回", close) },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            when {
                state.submittedQuery.isBlank() -> Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                ) {
                    Icon(
                        imageVector = BiliIcons.Search,
                        contentDescription = null,
                        tint = colors.textSecondary.copy(alpha = 0.55f),
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = "搜索直播间或主播",
                        style = TextStyles.body,
                        color = colors.textSecondary,
                    )
                    Text(
                        text = "输入主播昵称、房间标题或分区关键词",
                        style = TextStyles.caption,
                        color = colors.textSecondary.copy(alpha = 0.72f),
                    )
                }
                state.loading && state.cards.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
                state.error != null && state.cards.isEmpty() -> LiveMessageState(
                    message = state.error ?: "加载失败",
                    actionText = "重试",
                    onAction = viewModel::retry,
                )
                state.cards.isEmpty() -> LiveMessageState(
                    message = "没有找到相关直播间",
                    actionText = "刷新",
                    onAction = viewModel::refresh,
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().pageScroll(gridState).testTag("live_search_grid"),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(items = state.cards, key = { it.roomId }) { room ->
                        LiveRoomCardItem(
                            room = room,
                            onClick = {
                                hideKeyboard()
                                navigator.navigate(LiveRoom(room.roomId))
                            },
                        )
                    }
                    if (state.error != null && !state.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "加载更多失败：${state.error}",
                                    style = TextStyles.footnote,
                                    color = colors.warning,
                                )
                                Spacer(Modifier.height(6.dp))
                                GlassButton(text = "重试", onClick = viewModel::loadMore, prominent = false)
                            }
                        }
                    }
                    if (state.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), color = colors.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}
