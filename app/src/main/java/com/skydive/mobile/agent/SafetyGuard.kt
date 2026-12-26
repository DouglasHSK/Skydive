package com.skydive.mobile.agent

import com.skydive.mobile.data.SafetyPolicy

object SafetyGuard {

    private val highRiskKeywords = listOf(
        // English
        "send", "submit", "post", "publish", "delete", "remove", "erase", "uninstall",
        "pay", "purchase", "buy", "checkout", "order", "transfer", "confirm payment",
        "place order", "wire", "format", "factory reset", "allow all", "grant",
        "password", "passcode", "otp", "verify code", "credit card",
        // Traditional & Simplified Chinese
        "傳送", "發送", "发送", "送出", "提交", "發布", "发布", "刪除", "删除",
        "移除", "清除", "卸載", "卸载", "付款", "支付", "購買", "购买", "結帳", "结账",
        "下單", "下单", "轉帳", "转账", "匯款", "汇款", "確認付款", "确认付款",
        "密碼", "密码", "驗證碼", "验证码", "授權", "授权"
    )

    data class RiskAssessment(
        val needsConfirmation: Boolean,
        val reason: String,
        val targetLabel: String
    )

    fun evaluate(
        action: AgentAction,
        snapshot: ScreenSnapshot,
        policy: SafetyPolicy
    ): RiskAssessment {
        // Non-mutating / informational actions never require approval
        if (action.type in setOf(
                ActionType.WAIT,
                ActionType.ANNOTATE,
                ActionType.ASK_USER,
                ActionType.DONE
            )
        ) {
            return RiskAssessment(false, "", "")
        }

        val targetNode = resolveTargetNode(action, snapshot)
        val targetLabel = buildTargetLabel(action, targetNode)

        if (policy == SafetyPolicy.AUTO) {
            return RiskAssessment(false, "", targetLabel)
        }

        if (policy == SafetyPolicy.ASK_EVERY_STEP) {
            return RiskAssessment(
                needsConfirmation = true,
                reason = "Step-by-step confirmation enabled",
                targetLabel = targetLabel
            )
        }

        // ASK_HIGH_RISK
        if (action.requiresConfirmation) {
            return RiskAssessment(
                needsConfirmation = true,
                reason = action.riskReason?.takeIf { it.isNotBlank() }
                    ?: "Model flagged this action for your review",
                targetLabel = targetLabel
            )
        }

        val inspectText = buildString {
            append(targetNode?.text.orEmpty()).append(' ')
            append(targetNode?.contentDesc.orEmpty()).append(' ')
            append(targetNode?.resourceId.orEmpty()).append(' ')
            append(action.message).append(' ')
            append(action.thought)
        }.lowercase()

        val matched = highRiskKeywords.firstOrNull { kw -> inspectText.contains(kw) }
        if (matched != null && action.type in setOf(
                ActionType.TAP,
                ActionType.DOUBLE_TAP,
                ActionType.LONG_PRESS,
                ActionType.TYPE
            )
        ) {
            return RiskAssessment(
                needsConfirmation = true,
                reason = "High-risk action detected (\"$matched\")",
                targetLabel = targetLabel
            )
        }

        return RiskAssessment(false, "", targetLabel)
    }

    private fun resolveTargetNode(action: AgentAction, snapshot: ScreenSnapshot): UiNodeInfo? {
        action.elementId?.let { id ->
            snapshot.nodes.firstOrNull { it.id == id }?.let { return it }
        }
        val x = action.x ?: return null
        val y = action.y ?: return null
        return snapshot.nodes.firstOrNull { node ->
            x in node.leftNorm..node.rightNorm && y in node.topNorm..node.bottomNorm
        }
    }

    private fun buildTargetLabel(action: AgentAction, node: UiNodeInfo?): String {
        val nodeDesc = node?.let {
            it.text.ifBlank { it.contentDesc }.ifBlank { it.className.substringAfterLast('.') }
        }
        return when (action.type) {
            ActionType.TAP -> "Tap ${nodeDesc ?: "(${action.x}, ${action.y})"}"
            ActionType.DOUBLE_TAP -> "Double-tap ${nodeDesc ?: "(${action.x}, ${action.y})"}"
            ActionType.LONG_PRESS -> "Long-press ${nodeDesc ?: "(${action.x}, ${action.y})"}"
            ActionType.TYPE -> "Type \"${action.text.orEmpty().take(32)}\""
            ActionType.SWIPE -> "Swipe (${action.x},${action.y}) → (${action.x2},${action.y2})"
            ActionType.SCROLL -> "Scroll ${action.direction ?: "down"}"
            ActionType.OPEN_APP -> "Open ${action.appName.orEmpty()}"
            ActionType.BACK -> "Press Back"
            ActionType.HOME -> "Go Home"
            ActionType.RECENTS -> "Open Recents"
            ActionType.NOTIFICATIONS -> "Open Notifications"
            else -> action.type.wireName
        }
    }
}
