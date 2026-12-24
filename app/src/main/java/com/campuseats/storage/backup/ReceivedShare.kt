package com.campuseats.storage.backup

import com.campuseats.update.AppVersion

/**
 * B15 · 微信文件类型识别（spec 107、137、142–143）。
 *
 * 收到分享文件时先区分「个人全量备份」与「同校清单规则包」：两者入口与处理方式独立，
 * 个人备份不能进入清单预览；无法识别或损坏的文件标为无效，可由用户清理，不自动写入。
 * 版本与格式兼容性在预览阶段再校验，需要升级的规则包会被保留并稍后续接。
 */
internal sealed interface ReceivedShare {
    /** 可作为同校清单继续进入差异预览；兼容性尚未校验，可能需要升级。 */
    data class CampusList(val pack: RulePack) : ReceivedShare

    /** 个人全量备份（ZIP 或 FULL 模式）：只能从备份入口恢复或增量合并，不进入清单导入。 */
    data object PersonalBackup : ReceivedShare

    /** 无法识别、损坏或版本不支持：展示原因并允许清理，不进入预览。 */
    data class Invalid(val message: String) : ReceivedShare
}

/** 识别收到的文件字节；不抛异常，把各类解析失败归一为 [ReceivedShare.Invalid]。 */
internal fun classifyReceivedShare(bytes: ByteArray): ReceivedShare =
    try {
        ReceivedShare.CampusList(decodePublicFile(bytes))
    } catch (error: RulePackFileError) {
        when {
            error.message == PERSONAL_BACKUP_MESSAGE -> ReceivedShare.PersonalBackup
            else -> ReceivedShare.Invalid(error.message ?: BAD_FILE)
        }
    } catch (_: Exception) {
        ReceivedShare.Invalid(BAD_FILE)
    }

/** 规则包与本机版本 / 格式的兼容性结论；预览与续接共用同一判定。 */
internal sealed interface ShareCompat {
    /** 版本与格式兼容，可以进入差异预览。 */
    data object Compatible : ShareCompat

    /** 分享者版本高于本机，需要升级今吃；现有内容保留，升级后重新校验，不自动写入。 */
    data class NeedsUpgrade(val sender: AppVersion) : ShareCompat

    /** 格式不受支持或文件损坏，不能继续导入。 */
    data class Blocked(val message: String) : ShareCompat
}

/** 按本机版本校验规则包兼容性；升级要求与格式损坏分开归类，供「稍后处理 / 清理」分支使用。 */
internal fun RulePack.compatStatus(receiver: AppVersion): ShareCompat =
    try {
        checkCompatibility(receiver)
        ShareCompat.Compatible
    } catch (error: RulePackUpgradeRequired) {
        ShareCompat.NeedsUpgrade(error.sender)
    } catch (error: RulePackFileError) {
        ShareCompat.Blocked(error.message ?: BAD_VERSION)
    }
