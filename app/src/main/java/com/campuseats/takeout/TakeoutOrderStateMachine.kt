package com.campuseats.takeout

/**
 * 状态机对一条新通知的处理结果。
 *
 * - [Created]：本地规则识别出接单 / 配送 / 入柜证据，新建一笔待办；
 * - [Updated]：既有待办状态推进或时间线补全；
 * - [NoChange]：重复回执、终态后迟到消息、不可识别信号，不写库；
 * - [MealRecordSuggested]：首见仅有「已送达」字样，只给记餐建议，不补建待办。
 */
sealed interface TakeoutApplyResult {
    data class Created(val order: TakeoutOrder) : TakeoutApplyResult
    data class Updated(val order: TakeoutOrder) : TakeoutApplyResult
    /**
     * 缺可靠订单号时，一条回执疑似匹配到一笔人工登记单（同店 + 近似时间）；
     * 此时不强行合并，保留人工记录，等待用户确认是否为同一笔（B34）。
     */
    data class AmbiguousMatch(val manualId: String, val order: TakeoutOrder) : TakeoutApplyResult
    data class NoChange(val reason: String) : TakeoutApplyResult
    data class MealRecordSuggested(val reason: String) : TakeoutApplyResult
}

/**
 * 外卖待办纯状态机。零 Android 依赖，不直接碰库；仓储层按结果落库 / 跳过。
 *
 * 规则口径（spec 54–59）：
 * - 明确接单且可区分时建待送达；遗漏接单但有明确配送证据可补建；
 * - 首次仅收到「已送达」不建单，只给记餐建议；
 * - 入柜 / 放架后从待送达转为待取餐，全程最多一条待办；
 * - 取消 / 取走为终态，迟到消息不得复活；乱序到达只做安全更新，不回退终态。
 */
object TakeoutOrderStateMachine {

    fun apply(
        current: TakeoutOrder?,
        signal: TakeoutParsedSignal,
        nowEpochMillis: Long,
        idGenerator: () -> String,
    ): TakeoutApplyResult {
        // 终态守卫：取消 / 取走之后的任何迟到消息都不复活。
        if (current?.isTerminal == true) {
            return TakeoutApplyResult.NoChange("终态订单不复活：${current.status.name}")
        }
        val existingActive = current?.takeIf { it.isActive }

        return when (signal.kind) {
            TakeoutSignalKind.ORDER_ACCEPTED -> {
                if (existingActive != null) {
                    TakeoutApplyResult.Updated(
                        existingActive.copy(
                            // 人工登记单的商家名不被回执覆盖；非人工单保持旧的空值回填。
                            merchantName = if (existingActive.manual) {
                                existingActive.merchantName
                            } else {
                                existingActive.merchantName ?: signal.merchantName
                            },
                            platformOrderId = existingActive.platformOrderId ?: signal.platformOrderId,
                            acceptedAtEpochMillis = existingActive.acceptedAtEpochMillis ?: nowEpochMillis,
                            updatedAtEpochMillis = nowEpochMillis,
                        ),
                    )
                } else {
                    TakeoutApplyResult.Created(
                        TakeoutOrder(
                            id = idGenerator(),
                            platform = signal.platform,
                            platformOrderId = signal.platformOrderId,
                            merchantName = signal.merchantName,
                            status = TakeoutOrderStatus.PENDING_DELIVERY,
                            acceptedAtEpochMillis = nowEpochMillis,
                            createdAtEpochMillis = nowEpochMillis,
                            updatedAtEpochMillis = nowEpochMillis,
                        ),
                    )
                }
            }

            TakeoutSignalKind.DELIVERY_IN_TRANSIT -> {
                // 遗漏接单但有明确配送证据：补建待送达，不补造订单号 / 商家名。
                if (existingActive != null) {
                    val backfilledOrderId = existingActive.platformOrderId ?: signal.platformOrderId
                    val backfilledMerchant = if (existingActive.manual) {
                        existingActive.merchantName
                    } else {
                        existingActive.merchantName ?: signal.merchantName
                    }
                    if (backfilledOrderId != existingActive.platformOrderId ||
                        backfilledMerchant != existingActive.merchantName
                    ) {
                        TakeoutApplyResult.Updated(
                            existingActive.copy(
                                platformOrderId = backfilledOrderId,
                                merchantName = backfilledMerchant,
                                updatedAtEpochMillis = nowEpochMillis,
                            ),
                        )
                    } else {
                        TakeoutApplyResult.NoChange("配送回执不改变既有待办状态")
                    }
                } else {
                    TakeoutApplyResult.Created(
                        TakeoutOrder(
                            id = idGenerator(),
                            platform = signal.platform,
                            platformOrderId = signal.platformOrderId,
                            merchantName = signal.merchantName,
                            status = TakeoutOrderStatus.PENDING_DELIVERY,
                            createdAtEpochMillis = nowEpochMillis,
                            updatedAtEpochMillis = nowEpochMillis,
                        ),
                    )
                }
            }

            TakeoutSignalKind.DROPPED_AT_PICKUP -> {
                val base = existingActive ?: TakeoutOrder(
                    id = idGenerator(),
                    platform = signal.platform,
                    platformOrderId = signal.platformOrderId,
                    merchantName = signal.merchantName,
                    status = TakeoutOrderStatus.PENDING_DELIVERY,
                    createdAtEpochMillis = nowEpochMillis,
                    updatedAtEpochMillis = nowEpochMillis,
                )
                val updated = base.copy(
                    status = TakeoutOrderStatus.AWAITING_PICKUP,
                    pickupPointRaw = base.pickupPointRaw ?: signal.pickupPointRaw,
                    droppedAtEpochMillis = base.droppedAtEpochMillis ?: nowEpochMillis,
                    platformOrderId = base.platformOrderId ?: signal.platformOrderId,
                    merchantName = if (base.manual) {
                        base.merchantName
                    } else {
                        base.merchantName ?: signal.merchantName
                    },
                    updatedAtEpochMillis = nowEpochMillis,
                )
                if (existingActive == null) {
                    TakeoutApplyResult.Created(updated)
                } else {
                    TakeoutApplyResult.Updated(updated)
                }
            }

            TakeoutSignalKind.DELIVERED_NOTICE -> {
                // 校园最常见路径：直接放到对应取餐点并收到「外卖已送达/已到达」。
                // 命中进行中待办时推进至待取餐，等待用户手动点「我拿到了」；首见孤立送达仍不盲建。
                if (existingActive != null) {
                    TakeoutApplyResult.Updated(
                        existingActive.copy(
                            status = TakeoutOrderStatus.AWAITING_PICKUP,
                            pickupPointRaw = existingActive.pickupPointRaw ?: signal.pickupPointRaw,
                            droppedAtEpochMillis = existingActive.droppedAtEpochMillis ?: nowEpochMillis,
                            platformOrderId = existingActive.platformOrderId ?: signal.platformOrderId,
                            merchantName = if (existingActive.manual) {
                                existingActive.merchantName
                            } else {
                                existingActive.merchantName ?: signal.merchantName
                            },
                            updatedAtEpochMillis = nowEpochMillis,
                        ),
                    )
                } else {
                    TakeoutApplyResult.MealRecordSuggested(
                        "首见孤立送达通知，不盲建待办；可手动记一餐",
                    )
                }
            }

            TakeoutSignalKind.CANCELLED -> {
                if (existingActive == null) {
                    TakeoutApplyResult.NoChange("无既有订单可取消")
                } else {
                    TakeoutApplyResult.Updated(
                        existingActive.copy(
                            status = TakeoutOrderStatus.CANCELLED,
                            cancelledAtEpochMillis = nowEpochMillis,
                            updatedAtEpochMillis = nowEpochMillis,
                        ),
                    )
                }
            }

            TakeoutSignalKind.PICKED_UP -> {
                // ADR-0030：任何平台通知永不自动置为本人已拿到终态，避免误消未取走的待办。
                TakeoutApplyResult.NoChange("取餐终态由用户在首页手动点击我拿到了确认")
            }

            TakeoutSignalKind.UNKNOWN -> TakeoutApplyResult.NoChange("不可识别信号")
        }
    }
}
