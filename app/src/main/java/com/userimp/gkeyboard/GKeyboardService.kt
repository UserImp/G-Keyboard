package com.userimp.gkeyboard

import android.inputmethodservice.InputMethodService
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout

/**
 * Minimal working IME shell. Game commands and category panels will be added
 * in separate components after the base keyboard is tested on-device.
 */
class GKeyboardService : InputMethodService() {
    private var caps = false

    override fun onCreateInputView(): View = buildKeyboard()

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        caps = info?.inputType == EditorInfo.TYPE_CLASS_TEXT
    }

    private fun buildKeyboard(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4, 6, 4, 6)
            setBackgroundColor(Color.rgb(28, 25, 35))
        }

        val categories = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        categories.addView(keyButton("Админ") { currentInputConnection?.commitText("", 1) })
        categories.addView(keyButton("Телепорт") { currentInputConnection?.commitText("", 1) })
        root.addView(categories)

        listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю").forEach { line ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEach { char ->
                row.addView(keyButton(char.toString()) {
                    currentInputConnection?.commitText(
                        if (caps) char.uppercase() else char.toString(), 1
                    )
                }, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
            root.addView(row)
        }

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(keyButton("?123") { })
        bottom.addView(keyButton("EN/RU") { })
        bottom.addView(keyButton("⌫") { currentInputConnection?.deleteSurroundingText(1, 0) })
        bottom.addView(keyButton("Пробел") { currentInputConnection?.commitText(" ", 1) },
            LinearLayout.LayoutParams(0, dp(48), 3f))
        bottom.addView(keyButton("↵") { currentInputConnection?.sendKeyEvent(
            android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER)
        ) })
        root.addView(bottom)
        return root
    }

    private fun keyButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setPadding(2, 0, 2, 0)
            setOnClickListener { action() }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
