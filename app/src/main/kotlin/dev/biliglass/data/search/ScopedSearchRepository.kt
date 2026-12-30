package dev.biliglass.data.search

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.contractFailure
import dev.biliglass.data.contract.mapContract
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole

/**
 * Search within the logged-in user's favorites, history, watch-later and followings.
 * All endpoints use the Main account role and map anonymous/expired sessions to LoginExpired.
 */
class ScopedSearchRepository(
    private val api: ApiClient,
    private val csrfProvider: () -> String? = { null },
    private val wbiSigner: WbiSigner? = null,
    private val accountIdForRole: ((AccountRole) -> Long?)? = null,
    private val csrfForRole: ((AccountRole) -> String?)? = null,
    private val currentAccountId: () -> Long?,
) {
    suspend fun search(
        scope: SearchScope,
        keyword: String,
        page: Int = 1,
        pageSize: Int = 20,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<SearchCardPage> {
        val requestRole = if (scope == SearchScope.History) AccountRole.History else role
        val accountId = accountIdFor(requestRole)
            ?: return loginRequired(scope)
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, 50)
        val trimmed = keyword.trim()
        return when (scope) {
            SearchScope.Favorites -> searchFavorites(accountId, trimmed, safePage, safeSize, requestRole)
            SearchScope.History -> searchHistory(trimmed, safePage, safeSize, requestRole)
            SearchScope.Later -> searchLater(trimmed, safePage, safeSize, requestRole)
            SearchScope.Follow -> searchFollow(accountId, trimmed, safePage, safeSize, requestRole)
        }
    }

    private fun accountIdFor(role: AccountRole): Long? =
        accountIdForRole?.invoke(role) ?: if (accountIdForRole == null) currentAccountId() else null

    private fun csrfFor(role: AccountRole): String? =
        csrfForRole?.invoke(role) ?: if (csrfForRole == null) csrfProvider() else null

    private fun loginRequired(scope: SearchScope): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.LoginExpired(
            message = "登录后可搜索${scope.label}",
            diagnosticId = "login-required-${scope.name.lowercase()}",
        ),
        layer = FailureLayer.Business,
        diagnostic = "login-required",
    )

    /** Deletes one history record so a removed card does not return after restart. */
    suspend fun deleteHistory(
        card: SearchCardDto,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> {
        if (card.deleteKey.isNullOrBlank()) {
            return contractFailure("缺少历史记录标识", "history-delete-key")
        }
        if (accountIdFor(AccountRole.History) == null) return loginRequired(SearchScope.History)
        val csrf = csrfFor(AccountRole.History)?.takeIf { it.isNotBlank() }
            ?: return ApiResult.Failure(
                error = DomainError.Permission(
                    message = "缺少 CSRF 凭据，请重新登录",
                    diagnosticId = "missing-csrf",
                ),
                layer = FailureLayer.Business,
                diagnostic = "missing-csrf",
            )
        return when (
            val result = api.postForm(
                role = AccountRole.History,
                path = "/x/v2/history/delete",
                form = mapOf(
                    "kid" to card.deleteKey,
                    "jsonp" to "jsonp",
                    "csrf" to csrf,
                ),
                queryKey = "scoped:history:delete",
                readOnly = false,
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(
                Unit,
                httpStatus = result.httpStatus,
                businessCode = result.businessCode,
            )
        }
    }

    private suspend fun searchFavorites(
        accountId: Long,
        keyword: String,
        page: Int,
        pageSize: Int,
        role: AccountRole,
    ): ApiResult<SearchCardPage> {
        val folderResult = api.getEnvelope(
            role = role,
            path = "/x/v3/fav/folder/created/list-all",
            query = mapOf("up_mid" to accountId.toString()),
            queryKey = "scoped:fav-folders:$accountId",
        ).mapContract(::parseFavoriteFolderId)
        val folderId = when (folderResult) {
            is ApiResult.Failure -> return folderResult
            is ApiResult.Success -> folderResult.value
        } ?: return ApiResult.Success(
            SearchCardPage(page = page, numPages = page, numResults = 0, items = emptyList(), hasMore = false),
        )
        return api.getEnvelope(
            role = role,
            path = "/x/v3/fav/resource/list",
            query = mapOf(
                "media_id" to folderId.toString(),
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
                "keyword" to keyword,
                "order" to "mtime",
                "type" to "0",
                "tid" to "0",
                "platform" to "web",
            ),
            queryKey = "scoped:fav:$folderId:$page:$keyword",
        ).mapContract { envelope -> parseFavoritePage(envelope, page, pageSize) }
    }

    private suspend fun searchHistory(
        keyword: String,
        page: Int,
        pageSize: Int,
        role: AccountRole,
    ): ApiResult<SearchCardPage> =
        api.getEnvelope(
            role = role,
            path = "/x/web-interface/history/search",
            query = mapOf(
                "pn" to page.toString(),
                "keyword" to keyword,
                "business" to "all",
            ),
            queryKey = "scoped:history:$page:$keyword",
        ).mapContract { envelope -> parseHistoryPage(envelope, page, pageSize) }

    private suspend fun searchLater(
        keyword: String,
        page: Int,
        pageSize: Int,
        role: AccountRole,
    ): ApiResult<SearchCardPage> {
        val params = mapOf(
            "pn" to page.toString(),
            "ps" to pageSize.toString(),
            "viewed" to "0",
            "key" to keyword,
            "asc" to "false",
            "need_split" to "true",
            "web_location" to "333.881",
        )
        val query = wbiSigner?.signOrOriginal(params) ?: params
        return api.getEnvelope(
            role = role,
            path = "/x/v2/history/toview/web",
            query = query,
            queryKey = "scoped:later:$page:$keyword",
        ).mapContract { envelope -> parseLaterPage(envelope, page, pageSize) }
    }

    private suspend fun searchFollow(
        accountId: Long,
        keyword: String,
        page: Int,
        pageSize: Int,
        role: AccountRole,
    ): ApiResult<SearchCardPage> {
        val params = mapOf(
            "vmid" to accountId.toString(),
            "pn" to page.toString(),
            "ps" to pageSize.toString(),
            "order" to "desc",
            "order_type" to "attention",
            "gaia_source" to "main_web",
            "name" to keyword,
            "web_location" to "333.999",
        )
        val query = wbiSigner?.signOrOriginal(params) ?: params
        return api.getEnvelope(
            role = role,
            path = "/x/relation/followings/search",
            query = query,
            queryKey = "scoped:follow:$accountId:$page:$keyword",
        ).mapContract { envelope -> parseFollowPage(envelope, page, pageSize) }
    }
}
