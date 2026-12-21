package com.userimp.gkeyboard

import android.inputmethodservice.InputMethodService
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout

/**
 * Base G Keyboard layout with working language and symbols toggles.
 * Game-specific panels will be added after the base input behavior is verified.
 */
class GKeyboardService : InputMethodService() {
    private var english = false
    private var symbols = false
    private var caps = false
    private var keyboardRoot: LinearLayout? = null

    override fun onCreateInputView(): View = buildKeyboard()

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        symbols = false
        caps = info?.let {
            it.inputType and EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES != 0
        } ?: false
        refreshKeyboard()
    }

    private fun refreshKeyboard() {
        keyboardRoot?.let { root ->
            root.removeAllViews()
            populateKeyboard(root)
        }
    }

    private fun buildKeyboard(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setBackgroundColor(Color.rgb(28, 25, 35))
        }
        keyboardRoot = root
        populateKeyboard(root)
        return root
    }

    private fun populateKeyboard(root: LinearLayout) {
        val categories = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        categories.addView(keyButton("Админ") { })
        categories.addView(keyButton("Телепорт") { })
        root.addView(categories)

        if (symbols) {
            listOf("1234567890", "@#€%&-+()", "*/:;!?'\"").forEach { line ->
                addCharacterRow(root, line)
            }
        } else {
            val rows = if (english) {
                listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            } else {
                listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")
            }
            rows.forEach { addCharacterRow(root, it) }
        }

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        bottom.addView(keyButton(if (symbols) "ABC" else "?123") {
            symbols = !symbols
            refreshKeyboard()
        }, weightedParams(1.2f))
        bottom.addView(keyButton(if (english) "EN" else "RU") {
            english = !english
            symbols = false
            refreshKeyboard()
        }, weightedParams(1.1f))
        bottom.addView(keyButton("⇧") {
            caps = !caps
            refreshKeyboard()
        }, weightedParams(0.9f))
        bottom.addView(keyButton("⌫") {
            currentInputConnection?.deleteSurroundingText(1, 0)
        }, weightedParams(1.1f))
        bottom.addView(spaceButton(if (english) "English" else "Русский") {
            currentInputConnection?.commitText(" ", 1)
        }, weightedParams(3.2f))
        bottom.addView(keyButton("↵") {
            currentInputConnection?.sendKeyEvent(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
            )
            currentInputConnection?.sendKeyEvent(
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)
            )
        }, weightedParams(1.0f))
        root.addView(bottom)
    }

    private fun addCharacterRow(root: LinearLayout, characters: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        characters.forEach { char ->
            row.addView(keyButton(char.toString()) {
                val value = if (caps) char.uppercase() else char.toString()
                currentInputConnection?.commitText(value, 1)
                if (caps) {
                    caps = false
                    refreshKeyboard()
                }
            }, weightedParams(1f))
        }
        root.addView(row)
    }

    private fun weightedParams(weight: Float) =
        LinearLayout.LayoutParams(0, dp(48), weight).apply {
            setMargins(dp(1), dp(2), dp(1), dp(2))
        }

    private fun spaceButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(68, 70, 76)))
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { action() }
        }

    private fun keyButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setPadding(dp(1), 0, dp(1), 0)
            setOnClickListener { action() }
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
