 package com.akhilx.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AkhilXAccessibilityService : AccessibilityService() {

    companion object {
        var instance: AkhilXAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Real-time events automatically handled
    }

    override fun onInterrupt() {
        instance = null
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    /**
     * 1. AANKH (Read Screen): Screen par dikh rahe saare buttons aur text ki list nikalta hai
     */
    fun dumpScreenElements(): String {
        val root = rootInActiveWindow ?: return "SCREEN_EMPTY"
        val sb = StringBuilder()
        traverseNode(root, sb, 0)
        val result = sb.toString()
        return if (result.isBlank()) "SCREEN_NO_TEXT" else result
    }

    private fun traverseNode(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (node == null || depth > 25) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val isClickable = node.isClickable
        val isEditable = node.isEditable
        val viewId = node.viewIdResourceName?.substringAfterLast("/") ?: ""

        if (text.isNotEmpty() || desc.isNotEmpty() || isEditable) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val label = when {
                text.isNotEmpty() -> text
                desc.isNotEmpty() -> desc
                else -> "input_field"
            }
            sb.append("[$label]")
            if (isEditable) sb.append("(EDITABLE)")
            if (isClickable) sb.append("(CLICK)")
            if (viewId.isNotEmpty()) sb.append("{id:$viewId}")
            sb.append("@(${rect.centerX()},${rect.centerY()})\n")
        }

        for (i in 0 until node.childCount) {
            traverseNode(node.getChild(i), sb, depth + 1)
        }
    }

    /**
     * 2. HAATH (Click by Text/Description): Kisi bhi app mein text ya description se click karta hai
     */
    fun clickByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findNodeByText(root, targetText.trim()) ?: return false
        return performClickOnNodeOrParent(node)
    }

    private fun findNodeByText(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()

        if (text.equals(target, ignoreCase = true) ||
            desc.equals(target, ignoreCase = true) ||
            text.contains(target, ignoreCase = true) ||
            desc.contains(target, ignoreCase = true)
        ) {
            return node
        }

        for (i in 0 until node.childCount) {
            val found = findNodeByText(node.getChild(i), target)
            if (found != null) return found
        }
        return null
    }

    private fun performClickOnNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var levels = 0
        while (current != null && levels < 5) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            levels++
        }
        // Fallback: Center coordinate par tap karein
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return tapCoordinates(rect.centerX().toFloat(), rect.centerY().toFloat())
    }

    /**
     * 3. HAATH (Tap Coordinates): Seedha screen ke X, Y point par tap karta hai
     */
    fun tapCoordinates(x: Float, y: Float): Boolean {
        if (x < 0 || y < 0) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    /**
     * 4. HAATH (Type Text): Kisi bhi khule hue EditText/Search box mein text type karta hai
     */
    fun typeText(textToType: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val editable = findEditableNode(root) ?: return false
        editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        editable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToType)
        }
        return editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun findEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i))
            if (found != null) return found
        }
        // Second pass: koi bhi editable field
        if (node.isEditable) return node
        return null
    }

    /**
     * 5. SYSTEM ACTIONS: Back, Home, Scroll
     */
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    fun scrollDown(): Boolean {
        val metrics = resources.displayMetrics
        val startX = metrics.widthPixels / 2f
        val startY = metrics.heightPixels * 0.75f
        val endY = metrics.heightPixels * 0.25f
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(startX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
            .build()
        return dispatchGesture(gesture, null, null)
    }
}
