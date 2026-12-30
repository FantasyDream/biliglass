package dev.biliglass.data.contract

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer

internal inline fun <T> ApiResult<ApiEnvelope>.mapContract(
    parse: (ApiEnvelope) -> T,
): ApiResult<T> = when (this) {
    is ApiResult.Failure -> this
    is ApiResult.Success -> try {
        ApiResult.Success(parse(value), httpStatus = httpStatus, businessCode = businessCode)
    } catch (_: ContractParseException) {
        ApiResult.Failure(
            error = DomainError.ProtocolFailure(
                message = "数据解析失败",
                diagnosticId = "contract-parse",
            ),
            layer = FailureLayer.Protocol,
            httpStatus = httpStatus,
            businessCode = businessCode,
            diagnostic = "contract-parse",
        )
    }
}

internal fun contractFailure(
    message: String,
    diagnostic: String,
): ApiResult.Failure = ApiResult.Failure(
    error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
    layer = FailureLayer.Protocol,
    diagnostic = diagnostic,
)
