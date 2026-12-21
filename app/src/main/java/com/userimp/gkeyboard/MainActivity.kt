package com.userimp.gkeyboard

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import android.graphics.Typeface
import android.graphics.Color
import android.content.res.ColorStateList
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.content.res.Configuration
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

data class PunishmentTemplate(val category: String, val name: String, val command: String, val time: String, val reason: String)
data class QuickResponse(val name: String, val command: String, val text: String)
object QuickResponseStorage {
    private const val KEY = "quick_responses"
    fun load(context: Context): MutableList<QuickResponse> {
        val raw = context.getSharedPreferences("gkeyboard_settings", Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val out = mutableListOf<QuickResponse>()
        try { val a = JSONArray(raw); for (i in 0 until a.length()) { val o = a.getJSONObject(i); out.add(QuickResponse(o.optString("name"), o.optString("command"), o.optString("text"))) } } catch (_: Exception) { }
        return out
    }
    fun save(context: Context, items: List<QuickResponse>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().apply { put("name", it.name); put("command", it.command); put("text", it.text) }) }
        context.getSharedPreferences("gkeyboard_settings", Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply()
    }
}

object PunishmentStorage {
    private const val PREFS = "gkeyboard_settings"
    private const val KEY = "punishment_templates"
    fun load(context: Context): MutableList<PunishmentTemplate> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val result = mutableListOf<PunishmentTemplate>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                result.add(PunishmentTemplate(item.optString("category"), item.optString("name"), item.optString("command"), item.optString("time"), item.optString("reason")))
            }
        } catch (_: Exception) { }
        return result
    }
    fun save(context: Context, templates: List<PunishmentTemplate>) {
        val array = JSONArray()
        templates.forEach { item -> array.put(JSONObject().apply {
            put("category", item.category); put("name", item.name); put("command", item.command)
            put("time", item.time); put("reason", item.reason)
        }) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }
}


/** Лёгкая фиолетовая дымка для альбомной ориентации. Не использует bitmap и не перекрывает элементы интерфейса. */
private class KsgFogView(context: Context) : View(context) {
    private val fogPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 24000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
            }
        }
        animator?.start()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val p = phase * (Math.PI * 2.0).toFloat()
        drawMist(canvas, w * (0.18f + 0.12f * kotlin.math.sin(p)), h * (0.82f + 0.08f * kotlin.math.cos(p)), w * 0.48f, 0.18f)
        drawMist(canvas, w * (0.78f + 0.10f * kotlin.math.cos(p * 0.7f)), h * (0.22f + 0.12f * kotlin.math.sin(p * 0.7f)), w * 0.42f, 0.13f)
        drawMist(canvas, w * (0.52f + 0.16f * kotlin.math.sin(p * 0.45f)), h * (0.95f + 0.04f * kotlin.math.cos(p)), w * 0.55f, 0.10f)
    }

    private fun drawMist(canvas: Canvas, x: Float, y: Float, radius: Float, strength: Float) {
        fogPaint.shader = RadialGradient(
            x, y, radius,
            intArrayOf(Color.argb((255 * strength).toInt(), 120, 45, 190), Color.argb((100 * strength).toInt(), 75, 25, 125), Color.TRANSPARENT),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fogPaint)
        fogPaint.shader = null
    }
}

class MainActivity : Activity() {
    private val categories = listOf("Кик", "Мут репорта", "Мут", "Деморган", "Warn", "Ban")
    private var selectedCategory = "Деморган"
    private var editingIndex = -1
    private var editingQuickIndex = -1
    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var navBar: LinearLayout
    private lateinit var statusPanel: LinearLayout
    private var homeVisible = false

    private val ink = Color.rgb(15, 10, 24)
    private val violet = Color.rgb(174, 105, 255)
    private val silver = Color.rgb(231, 218, 248)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(9, 7, 16))
        }
        // В портретном режиме — фирменная иллюстрация, в альбомном — спокойная анимированная дымка.
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            root.addView(KsgFogView(this), FrameLayout.LayoutParams(-1, -1))
        } else {
            root.addView(ImageView(this).apply {
                setImageResource(R.drawable.ksg_hero)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = null
            }, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(View(this).apply {
            setBackgroundColor(Color.argb(112, 8, 3, 16))
        }, FrameLayout.LayoutParams(-1, -1))
        val foreground = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 22, 22, 12)
            setBackgroundColor(Color.TRANSPARENT)
        }
        foreground.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        statusPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 0, 8, 8)
            visibility = View.GONE
            setBackgroundColor(Color.TRANSPARENT)
        }
        foreground.addView(statusPanel, LinearLayout.LayoutParams(-1, -2))
        navBar = buildBottomNavigation()
        foreground.addView(navBar, LinearLayout.LayoutParams(-1, -2))
        root.addView(foreground, FrameLayout.LayoutParams(-1, -1))
        showHome()
        setContentView(root)
    }
    override fun onResume() {
        super.onResume()
        if (homeVisible && ::content.isInitialized) showHome()
    }

    private fun base(title: String) {
        homeVisible = false
        if (::statusPanel.isInitialized) statusPanel.visibility = View.GONE
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        content.setPadding(if (landscape) 14 else 22, if (landscape) 4 else 22, if (landscape) 14 else 22, 8)
        window.statusBarColor = ink
        window.decorView.systemUiVisibility = 0
        content.removeAllViews()
        content.addView(TextView(this).apply {
            text = "KSG"
            textSize = if (landscape) 27f else 42f
            gravity = Gravity.CENTER
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setShadowLayer(14f, 0f, 0f, violet)
            setPadding(0, 8, 0, 0)
        })
        content.addView(TextView(this).apply {
            text = "KeyboarD"
            textSize = if (landscape) 18f else 29f
            gravity = Gravity.CENTER
            typeface = Typeface.create("serif", Typeface.NORMAL)
            setTextColor(Color.rgb(205, 170, 244))
            setPadding(0, 0, 0, 14)
        })
        content.addView(TextView(this).apply {
            text = "✧  $title  ✧"
            textSize = if (landscape) 16f else 19f
            gravity = Gravity.CENTER
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setPadding(0, 10, 0, 20)
        })
    }
    private fun button(label: String, action: () -> Unit) = buttonIn(content, label, action)

    private fun buttonIn(parent: LinearLayout, label: String, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = "$label   ›"
            isAllCaps = false
            textSize = 17f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f
                setColor(Color.rgb(34, 17, 52))
                setStroke(2, Color.rgb(132, 73, 190))
            }
            elevation = 8f
            setPadding(12, 14, 12, 14)
            val params = LinearLayout.LayoutParams(-1, -2)
            params.setMargins(0, 8, 0, 8)
            layoutParams = params
            setOnClickListener { action() }
        })
    }
    private fun buildBottomNavigation(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(4, 8, 4, 8)
            background = GradientDrawable().apply {
                setColor(Color.rgb(16, 9, 27))
                setStroke(1, Color.rgb(104, 62, 145))
            }
            val items = listOf(
                Triple("⌂", "Главная", { showHome() }),
                Triple("⚖", "Наказания", { showCategories() }),
                Triple("⌨", "Клавиатура", { showKeyboardPage() }),
                Triple("⚙", "Настройки", { showSettingsPage() })
            )
            items.forEach { item ->
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(2, 5, 2, 5)
                    isClickable = true
                    isFocusable = true
                    addView(TextView(this@MainActivity).apply {
                        text = item.first
                        textSize = 22f
                        gravity = Gravity.CENTER
                        setTextColor(Color.rgb(218, 185, 255))
                    })
                    addView(TextView(this@MainActivity).apply {
                        text = item.second
                        textSize = 10f
                        gravity = Gravity.CENTER
                        typeface = Typeface.create("serif", Typeface.BOLD)
                        setTextColor(silver)
                    })
                    setOnClickListener { item.third() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
    }
    private fun showKeyboardPage() {
        base("Клавиатура")
        val enabled = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getBoolean("t9_enabled", false)
        button("Т9: " + if (enabled) "Включён" else "Выключен") {
            getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).edit().putBoolean("t9_enabled", !enabled).apply()
            showKeyboardPage()
        }
    }
    private fun showSettingsPage() {
        base("Настройки")
        button("Настройки клавиатуры") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        button("Выбрать KSG KeyboarD") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }
    }
    private fun showHome() {
        homeVisible = true
        window.statusBarColor = Color.TRANSPARENT
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        content.removeAllViews()
        content.setPadding(10, 14, 10, 12)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val ourImeId = android.content.ComponentName(this, GKeyboardService::class.java).flattenToString()
        val serviceName = GKeyboardService::class.java.name
        val isEnabled = imm.enabledInputMethodList.any {
            it.packageName == packageName && it.serviceInfo.name == serviceName
        }
        val currentIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val selectedComponent = android.content.ComponentName.unflattenFromString(currentIme ?: "")
        val isSelected = selectedComponent?.packageName == packageName &&
            selectedComponent.className == serviceName
        statusPanel.removeAllViews()
        statusPanel.visibility = View.VISIBLE
        fun statusLine(label: String, ok: Boolean) {
            statusPanel.addView(TextView(this).apply {
                text = (if (ok) "🟢 " else "🔴 ") + label
                textSize = 15f
                gravity = Gravity.CENTER
                typeface = Typeface.create("serif", Typeface.BOLD)
                setTextColor(silver)
                setPadding(6, 9, 6, 9)
            })
        }
        statusLine("Доступная экранная клавиатура", isEnabled)
        statusLine("Выбранный способ ввода", isSelected)
    }
    private fun showCategories() {
        base("Наказания и ответы")
        button("Список наказаний") { showPunishmentCategories() }
        button("Быстрые ответы") { showQuickResponseMenu() }
        button("← Назад") { showHome() }
    }
    private fun showPunishmentCategories() {
        base("Наказания")
        categories.forEach { category -> button(category) { selectedCategory = category; showCategoryActions() } }
        button("← Назад") { showCategories() }
    }
    private fun showQuickResponseMenu() {
        base("Быстрые ответы")
        button("Добавить") { editingQuickIndex = -1; showQuickResponseEditor(null) }
        button("Просмотр списка") { showQuickResponseList() }
        button("← Назад") { showCategories() }
    }
    private fun showQuickResponseEditor(existing: QuickResponse?) {
        base("Быстрый ответ")
        val form = createEditorForm()
        val name = field("Название", existing?.name.orEmpty(), form)
        val command = field("Команда (если нужна)", existing?.command.orEmpty(), form)
        val message = field("Текст", existing?.text.orEmpty(), form)
        buttonIn(form, "Сохранить") {
            val n = name.text.toString().trim()
            val cmd = command.text.toString().trim()
            val t = message.text.toString().trim()
            if (n.isEmpty() || t.isEmpty()) {
                if (n.isEmpty()) name.error = "Укажите название"
                if (t.isEmpty()) message.error = "Укажите текст"
                return@buttonIn
            }
            val items = QuickResponseStorage.load(this)
            val item = QuickResponse(n, cmd, t)
            if (editingQuickIndex in items.indices) items[editingQuickIndex] = item else items.add(item)
            QuickResponseStorage.save(this, items)
            showQuickResponseList()
        }
        buttonIn(form, "Отменить") { showQuickResponseMenu() }
    }
    private fun showQuickResponseList() {
        base("Список быстрых ответов")
        val items = QuickResponseStorage.load(this)
        if (items.isEmpty()) content.addView(TextView(this).apply { text = "Список пока пуст."; setTextColor(silver) })
        items.forEachIndexed { index, item ->
            val card = templateCard()
            card.addView(TextView(this).apply {
                text = "Название: ${item.name}\nКоманда: ${item.command.ifBlank { "—" }}\nТекст: ${item.text}"
                textSize = 16f
                setTextColor(Color.WHITE)
                setPadding(4, 4, 4, 14)
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(actionButton("Редактировать") { editingQuickIndex = index; showQuickResponseEditor(item) }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(actionButton("Удалить") {
                val latest = QuickResponseStorage.load(this@MainActivity)
                if (index in latest.indices) latest.removeAt(index)
                QuickResponseStorage.save(this@MainActivity, latest)
                showQuickResponseList()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(row)
            val params = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 12) }
            content.addView(card, params)
        }
        button("← Назад") { showQuickResponseMenu() }
    }
    private fun showCategoryActions() {
        base(selectedCategory)
        button("Добавить") { editingIndex = -1; showEditor(null) }
        button("Просмотр списка") { showList() }
        button("← Назад") { showCategories() }
    }
    private fun showEditor(existing: PunishmentTemplate?) {
        base("$selectedCategory:")
        val form = createEditorForm()
        val name = field("Название", existing?.name.orEmpty(), form)
        val command = field("Команда", existing?.command.orEmpty(), form)
        val time = field("Время (если нужно)", existing?.time.orEmpty(), form)
        val reason = field("Причина", existing?.reason.orEmpty(), form)
        buttonIn(form, "Сохранить") {
            val n = name.text.toString().trim()
            val c = command.text.toString().trim()
            if (n.isEmpty() || c.isEmpty()) {
                if (n.isEmpty()) name.error = "Укажите название"
                if (c.isEmpty()) command.error = "Укажите команду"
                return@buttonIn
            }
            val items = PunishmentStorage.load(this)
            val value = PunishmentTemplate(selectedCategory, n, c, time.text.toString().trim(), reason.text.toString().trim())
            if (editingIndex >= 0 && editingIndex < items.size) items[editingIndex] = value else items.add(value)
            PunishmentStorage.save(this, items)
            showList()
        }
        buttonIn(form, "← Назад") { showCategoryActions() }
    }

    private fun createEditorForm(): LinearLayout {
        if (resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) return content

        // В альбомной ориентации форма становится двухколоночной:
        // слева — отдельная композиция с Хранителем, справа — поля и действия.
        content.removeAllViews()
        content.setPadding(10, 6, 10, 6)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }

        val emblem = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = 22f
                setColor(Color.rgb(18, 8, 30))
                setStroke(2, Color.rgb(132, 73, 190))
            }
        }
        val emblemText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
            addView(TextView(this@MainActivity).apply {
                text = "KSG"
                textSize = 42f
                gravity = Gravity.CENTER
                typeface = Typeface.create("serif", Typeface.BOLD)
                setTextColor(silver)
                setShadowLayer(16f, 0f, 0f, violet)
            })
            addView(TextView(this@MainActivity).apply {
                text = "KeyboarD"
                textSize = 23f
                gravity = Gravity.CENTER
                typeface = Typeface.create("serif", Typeface.NORMAL)
                setTextColor(Color.rgb(225, 195, 255))
            })
            addView(TextView(this@MainActivity).apply {
                text = "✧  ХРАНИТЕЛЬ  ✧"
                textSize = 12f
                gravity = Gravity.CENTER
                typeface = Typeface.create("serif", Typeface.BOLD)
                setTextColor(silver)
                setPadding(0, 12, 0, 0)
            })
        }
        emblem.addView(emblemText, FrameLayout.LayoutParams(-1, -1))

        body.addView(emblem, LinearLayout.LayoutParams(0, -1, 0.34f))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(12, 0, 2, 0)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4, 0, 4, 2)
        }
        column.addView(TextView(this).apply {
            text = "✧  ФОРМА НАКАЗАНИЯ  ✧"
            textSize = 19f
            gravity = Gravity.CENTER
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setShadowLayer(8f, 0f, 0f, violet)
            setPadding(0, 2, 0, 8)
        })
        scroll.addView(column)
        body.addView(scroll, LinearLayout.LayoutParams(0, -1, 0.66f))
        content.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        return column
    }

    private fun field(label: String, value: String, parent: LinearLayout = content): EditText {
        parent.addView(TextView(this).apply {
            text = label
            textSize = 17f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            setPadding(6, 5, 6, 2)
        })
        val input = EditText(this).apply {
            setText(value)
            textSize = 17f
            setSingleLine(true)
            // Название поля вынесено над вводом: внутри поля не показываем дублирующую подсказку.
            hint = null
            setTextColor(Color.WHITE)
            setPadding(11, 5, 11, 5)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(Color.rgb(24, 13, 35))
                setStroke(2, Color.rgb(164, 105, 224))
            }
            backgroundTintList = null
        }
        parent.addView(input, LinearLayout.LayoutParams(-1, if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 34 else -2))
        return input
    }
    private fun templateCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(14, 12, 14, 12)
        background = GradientDrawable().apply {
            cornerRadius = 18f
            setColor(Color.rgb(34, 17, 52))
            setStroke(2, Color.rgb(132, 73, 190))
        }
    }

    private fun actionButton(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.create("serif", Typeface.BOLD)
        setTextColor(silver)
        backgroundTintList = null
        background = GradientDrawable().apply {
            cornerRadius = 14f
            setColor(Color.rgb(47, 24, 68))
            setStroke(2, violet)
        }
        setPadding(6, 8, 6, 8)
        setOnClickListener { action() }
    }

    private fun showList() {
        base("Список · $selectedCategory")
        val items = PunishmentStorage.load(this)
        val matching = items.withIndex().filter { it.value.category == selectedCategory }
        if (matching.isEmpty()) {
            content.addView(TextView(this).apply { text = "Пока нет сохранённых наказаний."; gravity = Gravity.CENTER; setTextColor(silver); setPadding(0, 16, 0, 16) })
        } else {
            val scroll = ScrollView(this)
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            matching.forEach { indexed ->
                val item = indexed.value
                val card = templateCard()
                card.addView(TextView(this).apply {
                    text = "Название: ${item.name}\nКоманда: ${item.command}\nВремя: ${item.time.ifBlank { "—" }}\nПричина: ${item.reason.ifBlank { "—" }}"
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    setPadding(4, 4, 4, 14)
                })
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(actionButton("Редактировать") {
                    editingIndex = indexed.index
                    showEditor(item)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                actions.addView(actionButton("Удалить") {
                    val latest = PunishmentStorage.load(this@MainActivity)
                    if (indexed.index in latest.indices) latest.removeAt(indexed.index)
                    PunishmentStorage.save(this@MainActivity, latest)
                    showList()
                }, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(actions)
                val params = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 12) }
                list.addView(card, params)
            }
            scroll.addView(list)
            content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        button("← Назад") { showCategoryActions() }
    }
}
