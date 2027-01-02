package com.userimp.gkeyboard

import android.widget.Toast
import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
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
import android.view.ViewGroup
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

data class NavigatorItem(val order: Int, val name: String)
data class NavigatorGroup(val number: Int, val name: String, val items: List<NavigatorItem>)

object NavigatorStorage {
    private const val PREFS = "gkeyboard_settings"
    private const val KEY = "navigator_template_text"

    fun loadRaw(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    fun saveRaw(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value).apply()
    }

    fun parse(context: Context): List<NavigatorGroup> {
        val groups = linkedMapOf<Int, Pair<String, MutableList<NavigatorItem>>>()
        var currentGroup: Int? = null
        loadRaw(context).lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isBlank()) return@forEach
            val child = Regex("""^(\d+)\.(\d+)\.?\s+(.+)$""").matchEntire(line)
            if (child != null) {
                val parentNumber = child.groupValues[1].toIntOrNull() ?: return@forEach
                val childNumber = child.groupValues[2].toIntOrNull() ?: return@forEach
                val name = child.groupValues[3].trim()
                val parent = groups[parentNumber]
                if (parent != null && name.isNotBlank()) parent.second.add(NavigatorItem(childNumber, name))
                return@forEach
            }
            val heading = Regex("""^(\d+)\.\s+(.+)$""").matchEntire(line)
            if (heading != null) {
                val number = heading.groupValues[1].toIntOrNull() ?: return@forEach
                val name = heading.groupValues[2].trim()
                if (name.isNotBlank() && !groups.containsKey(number)) {
                    groups[number] = name to mutableListOf()
                    currentGroup = number
                }
            }
        }
        return groups.entries.sortedBy { it.key }.map { entry ->
            NavigatorGroup(entry.key, entry.value.first, entry.value.second.sortedBy { it.order })
        }
    }
}

data class AdminCommand(val command: String, val description: String, val level: Int)

object AdminCommandStorage {
    private const val PREFS = "gkeyboard_settings"
    private const val KEY = "admin_commands"
    private val defaults = listOf(
        "/alic" to "Просмотр лицензий игрока по ID.", "/flip" to "Перевернуть транспорт по ID игрока.",
        "/fixcar" to "Починить транспорт по ID игрока.", "/getinfo" to "Просмотр активных наказаний игрока.",
        "/spawn" to "Телепортировать игрока на место его захода в игру.", "/freeze" to "Заморозить игрока.",
        "/tp" to "Телепорт по навигатору (GPS).", "/stats" to "Просмотр статистики игрока.",
        "/slap" to "Подбросить игрока.", "/mark" to "Установка маркера для телепортации.",
        "/gotomark" to "Телепорт на маркер.", "/weap" to "Просмотр имеющегося оружия у игрока.",
        "/skills" to "Просмотр навыков владения оружием игрока.", "/kick" to "Отключить игрока от сервера.",
        "/mute" to "Выдать блокировку игрового и голосового чатов.", "/unmute" to "Снять блокировку игрового и голосового чатов.",
        "/offmute" to "Выдать блокировку игрового и голосового чатов игроку, который находится не в онлайне.",
        "/jail" to "Выдать Деморган игроку.", "/unjail" to "Выпустить игрока из Деморгана.",
        "/offjail" to "Выдать Деморган игроку, который находится не в онлайне.",
        "/offunjail" to "Выпустить игрока из Деморгана, который находится не в онлайне.",
        "/rmute" to "Выдать игроку блокировку на написание в репорт.", "/runmute" to "Снять игроку блокировку на написание в репорт.",
        "/gotocar" to "Телепортироваться по ID транспортного средства.", "/getcar" to "Телепортировать транспорт к себе по его ID.",
        "/goto" to "Телепортироваться к игроку по его ID.",
        "/checkpunish" to "Проверка истории наказаний за n-ый промежуток времени игрока.",
        "/heal" to "Поднимает игрока, который находится в состоянии нокдауна (Knock Down).",
        "/deadlist" to "Показывает последние 10 смертей игрока на аккаунте.",
        "/ban" to "Выдать блокировку игрового аккаунта игроку.", "/warn" to "Выдать предупреждение игроку.",
        "/offwarn" to "Выдать предупреждение игроку, который находится не в онлайне.",
        "/unwarn" to "Снять предупреждение игроку, который находится в онлайне.",
        "/offunwarn" to "Снять предупреждение игроку, который находится не в онлайне.",
        "/skick" to "Отключить игрока от сервера без уведомления в чате.",
        "/veh_find" to "Просмотр загруженного транспорта по критериям.",
        "/gethere" to "Телепортировать игрока к себе по его ID.",
        "/hpall" to "Выдать игрокам уровень здоровья в радиусе (Heatpoints).",
        "/weapall" to "Отобрать оружие у игроков в радиусе 100 метров.",
        "/uncuff" to "Снять наручники или верёвку с игрока по его ID.",
        "/untie" to "Снять мешок с головы игрока по его ID.",
        "/find" to "Просмотр списков людей, которые находятся в той или иной фракции.",
        "/acceptgnews" to "Одобрить государственную волну.",
        "/as" to "Отправляет сообщение игрокам в радиусе 100 метров.",
        "/tempfrac" to "Тайно добавляет игрока во фракцию на первый ранг.",
        "/sban" to "Выдать блокировку игрового аккаунта без уведомления в чате.",
        "/unban" to "Снять игроку блокировку игрового аккаунта.",
        "/offban" to "Выдать блокировку игрового аккаунта игроку, который не находится в онлайне.",
        "/house" to "Телепортация к дому по его ID.", "/biz" to "Телепортация к бизнесу по его ID.",
        "/setskin" to "Выдать временный скин игроку по его ID.",
        "/rgun" to "Отобрать всё оружие у игрока по его ID.",
        "/setfuel" to "Установить количество бензина в транспорте по его ID.",
        "/getname" to "Узнать Nick_Name игрока по номеру его аккаунта.",
        "/spcar" to "Заспавнить транспорт по его ID.", "/spcars" to "Заспавнить транспорт по критериям.",
        "/history" to "Узнать историю смены Nick_Name игрока.", "/lip" to "Проверить игрока на твинки.",
        "/leaders" to "Просмотреть список лидеров, находящихся на своих постах.",
        "/arm" to "Выдать бронежилет игроку."
    )
    fun load(context: Context): MutableList<AdminCommand> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null)
        if (raw == null) {
            val initial = defaults.map { AdminCommand(it.first, it.second, 0) }.toMutableList()
            save(context, initial)
            return initial
        }
        val result = mutableListOf<AdminCommand>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                result.add(AdminCommand(item.optString("command"), item.optString("description"), item.optInt("level", 0).coerceIn(0, 5)))
            }
        } catch (_: Exception) { }
        return result
    }
    fun save(context: Context, items: List<AdminCommand>) {
        val array = JSONArray()
        items.forEach { item -> array.put(JSONObject().apply {
            put("command", item.command); put("description", item.description); put("level", item.level.coerceIn(0, 5))
        }) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }
}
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

object DeliveryCommandStorage {
    private const val PREFS = "gkeyboard_settings"
    private const val KEY = "delivery_commands"
    fun loadRaw(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
    fun load(context: Context): MutableList<String> =
        loadRaw(context).lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
    fun saveRaw(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value).apply()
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


// Temporary form-capture diagnostics screen removed; keep this activity free of diagnostic UI.
class MainActivity : Activity() {
    private val categories = listOf("Кик", "Мут репорта", "Мут", "Деморган", "Warn", "Ban")
    private var selectedCategory = "Деморган"
    private var editingIndex = -1
    private var editingQuickIndex = -1
    private var adminCommandScrollY = 0
    private val adminCommandLevelButtons = mutableMapOf<String, Button>()
    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var navBar: LinearLayout
    private lateinit var statusPanel: LinearLayout
    private var homeVisible = false
    private val REQUEST_EXPORT_SETTINGS = 7201
    private val REQUEST_IMPORT_SETTINGS = 7202
    private val REQUEST_IMPORT_T9_WORDS = 7203
    private val REQUEST_EXPORT_T9_WORDS = 7204

    private val ink = Color.rgb(15, 10, 24)
    private val violet = Color.rgb(174, 105, 255)
    private val silver = Color.rgb(231, 218, 248)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // При появлении системной клавиатуры окно уменьшается, а форма остаётся прокручиваемой.
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(9, 7, 16))
        }
        // В альбомной ориентации используем чистый тёмный фон без анимации.
        // Фирменная иллюстрация остаётся только в портретном режиме.
        if (resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) {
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
        // Keep the same fullscreen/inset mode as the home screen.
        // Changing systemUiVisibility here changes the root height and makes CENTER_CROP
        // rescale the background image on every panel navigation.
        window.statusBarColor = Color.TRANSPARENT
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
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
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        fun toggle(key: String, title: String, default: Boolean) {
            val enabled = prefs.getBoolean(key, default)
            button("$title: " + if (enabled) "Включено" else "Выключено") {
                prefs.edit().putBoolean(key, !enabled).apply()
                showKeyboardPage()
            }
        }
        toggle("t9_enabled", "T9", false)
        toggle("t9_predictions", "Предсказание слов", false)
        toggle("t9_autocorrect", "Автозамена", false)
        toggle("t9_autospace", "Автопробел", false)
        button("Языки и словарь") { showT9DictionarySettings() }
    }

    private fun isValidT9Entry(value: String): Boolean =
        value.length <= 64 && Regex("""[\p{L}]+(?:[- ][\p{L}]+)*""").matches(value)

    private fun personalT9Words(): MutableSet<String> =
        getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
            .getStringSet("t9_personal_words", emptySet()).orEmpty()
            .map { it.trim().lowercase() }.filter { isValidT9Entry(it) }.toMutableSet()

    private fun savePersonalT9Words(words: Set<String>) {
        getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).edit()
            .putStringSet("t9_personal_words", words.toSet()).apply()
    }

    private fun showT9DictionarySettings() {
        base("Языки и словарь")
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val ru = prefs.getBoolean("t9_russian", true)
        val en = prefs.getBoolean("t9_english", true)
        button("Русский: " + if (ru) "Включён" else "Выключен") {
            prefs.edit().putBoolean("t9_russian", !ru).apply(); showT9DictionarySettings()
        }
        button("English: " + if (en) "Включён" else "Выключен") {
            prefs.edit().putBoolean("t9_english", !en).apply(); showT9DictionarySettings()
        }
        button("Добавить слово") { showT9WordEditor("") }
        button("Мой словарь · ${personalT9Words().size} слов") { showT9WordList() }
        settingsTile("Импорт слов", "TXT-файл, одно слово на строку", centerText = true) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"
            }, REQUEST_IMPORT_T9_WORDS)
        }
        settingsTile("Экспорт слов", "Сохранить личный словарь в TXT", centerText = true) {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "GKeyboard-личный-словарь.txt")
            }, REQUEST_EXPORT_T9_WORDS)
        }
        button("Очистить личный словарь") {
            AlertDialog.Builder(this).setTitle("Очистить личный словарь?")
                .setMessage("Все добавленные слова будут удалены.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Очистить") { _, _ -> savePersonalT9Words(emptySet()); showT9DictionarySettings() }
                .create().also { styleGothicDialog(it); it.show() }
        }
        button("← Назад") {
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            showKeyboardPage()
        }
    }

    private fun showT9WordEditor(existing: String) {
        val input = EditText(this).apply {
            hint = "Слово на русском или английском"; setText(existing)
            setTextColor(silver); setHintTextColor(Color.LTGRAY); setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle(if (existing.isBlank()) "Добавить слово" else "Изменить слово")
            .setView(input).setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val word = input.text.toString().trim().lowercase()
                if (isValidT9Entry(word)) {
                    val words = personalT9Words()
                    if (existing.isNotBlank()) words.remove(existing)
                    words.add(word); savePersonalT9Words(words)
                } else {
                    input.error = "Допустимы буквы, внутренние пробелы и дефисы (до 64 символов)"
                    return@setPositiveButton
                }
                showT9WordList()
            }.create().also { styleGothicDialog(it); it.show() }
    }

    private fun showT9WordList() {
        base("Личный словарь")
        val words = personalT9Words().sorted()
        if (words.isEmpty()) content.addView(TextView(this).apply {
            text = "Словарь пока пуст."; setTextColor(silver); setPadding(8, 14, 8, 14)
        }) else {
            val scroll = ScrollView(this)
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            words.forEach { word ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this).apply { text = word; textSize = 17f; setTextColor(Color.WHITE) },
                    LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actionButton("Изменить") { showT9WordEditor(word) }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(actionButton("Удалить") {
                    val latest = personalT9Words(); latest.remove(word); savePersonalT9Words(latest); showT9WordList()
                }, LinearLayout.LayoutParams(0, -2, 1f))
                list.addView(row)
            }
            scroll.addView(list); content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        button("← Назад") { showT9DictionarySettings() }
    }
    private fun showSettingsPage() {
        base("Настройки")
        button("Настройки клавиатуры") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        button("Выбрать KSG KeyboarD") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }
        button("Специальные возможности для Наблюдателя") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Анти-МП") { showAntiMpSettings() }
        button("Умное время") { showSmartTimeSettings() }
        button("Администратор") { showAdministratorSettings() }
        button("Навигатор") { showNavigatorSettings() }
        button("Импорт и экспорт") { showImportExportMenu() }
    }


    private fun showAntiMpSettings() {
        base("Анти-МП")
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        fun field(title: String, key: String, hint: String, multiline: Boolean = false): EditText {
            content.addView(TextView(this).apply {
                text = title
                textSize = 14f
                typeface = Typeface.create("serif", Typeface.BOLD)
                setTextColor(silver)
                setPadding(4, 10, 4, 5)
            })
            val edit = EditText(this).apply {
                this.hint = hint
                setText(prefs.getString(key, "") ?: "")
                setTextColor(Color.WHITE)
                setHintTextColor(Color.LTGRAY)
                textSize = 16f
                if (multiline) {
                    minLines = 2
                    maxLines = 4
                    gravity = Gravity.TOP or Gravity.START
                } else {
                    setSingleLine(true)
                }
                setPadding(12, 10, 12, 10)
                background = GradientDrawable().apply {
                    cornerRadius = 12f
                    setColor(Color.rgb(24, 17, 34))
                    setStroke(1, Color.rgb(132, 73, 190))
                }
            }
            content.addView(edit, LinearLayout.LayoutParams(-1, -2))
            return edit
        }
        val trigger = field("Триггер — точное совпадение", "anti_mp_trigger", "Например: +")
        val reply = field("Ваш ответ — отправится как /ans [текст]", "anti_mp_reply", "Текст ответа", true)
        val action = field("Действие — команда с ID отправителя (необязательно)", "anti_mp_action", "Например: /spec")
        val enabled = prefs.getBoolean("anti_mp_enabled", false)
        button("Анти-МП: " + if (enabled) "Включено" else "Выключено") {
            if (!enabled && trigger.text.toString().isBlank()) {
                trigger.error = "Введи свой триггер"
                return@button
            }
            prefs.edit()
                .putString("anti_mp_trigger", trigger.text.toString().trim())
                .putString("anti_mp_reply", reply.text.toString().trim())
                .putString("anti_mp_action", action.text.toString().trim())
                .putLong("anti_mp_enabled_since", if (!enabled) System.currentTimeMillis() else 0L)
                .putBoolean("anti_mp_enabled", !enabled)
                .apply()
            showAntiMpSettings()
        }
        button("Сохранить") {
            if (trigger.text.toString().isEmpty()) {
                trigger.error = "Укажи триггер"
                return@button
            }
            if (reply.text.toString().isBlank()) {
                reply.error = "Укажи текст ответа"
                return@button
            }
            prefs.edit()
                .putString("anti_mp_trigger", trigger.text.toString())
                .putString("anti_mp_reply", reply.text.toString().trim())
                .putString("anti_mp_action", action.text.toString().trim())
                .apply()
            showAntiMpSettings()
        }
        content.addView(TextView(this).apply {
            text = "При точном совпадении появится один общий крестик. Он обрабатывает по одному самому раннему репорту за нажатие. Отправка выполняется только вручную."
            textSize = 13f
            setTextColor(Color.rgb(205, 190, 220))
            setPadding(8, 12, 8, 8)
        })
        button("← Назад") { showSettingsPage() }
    }

    private fun showSmartTimeSettings() {
        base("Умное время")
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val enabled = prefs.getBoolean("smart_time_enabled", false)
        content.addView(TextView(this).apply {
            text = "Умное время"
            textSize = 18f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setPadding(4, 8, 4, 6)
        })
        button("Умное время: " + if (enabled) "Включено" else "Выключено") {
            prefs.edit().putBoolean("smart_time_enabled", !enabled).apply()
            showSmartTimeSettings()
        }
        content.addView(TextView(this).apply {
            text = "Как работает"
            textSize = 16f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setPadding(4, 14, 4, 5)
        })
        content.addView(TextView(this).apply {
            text = "Если включишь «Умное время», основное игровое время будет считаться только с 08:00 до 00:00 по МСК. Если выключишь — время будет считаться как обычно, без ограничений.\n\nТы в любом случае сможешь посмотреть отдельный показатель за период с 08:00 до 00:00 МСК — даже если играл ночью или после полуночи."
            textSize = 14f
            setTextColor(Color.rgb(220, 210, 235))
            setPadding(10, 10, 10, 12)
            background = GradientDrawable().apply {
                cornerRadius = 10f
                setColor(Color.rgb(24, 17, 34))
                setStroke(1, Color.rgb(93, 68, 117))
            }
        })
        content.addView(TextView(this).apply {
            text = "Период: 08:00–00:00 МСК"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.rgb(205, 185, 225))
            setPadding(4, 8, 4, 8)
        })
        button("← Назад") { showSettingsPage() }
    }

    private var navigatorEditorGroups = mutableListOf<NavigatorGroup>()
    private val navigatorExpandedGroups = mutableSetOf<Int>()
    private var navigatorRawMode = false

    private fun showNavigatorSettings() {
        navigatorEditorGroups = NavigatorStorage.parse(this).map { it.copy(items = it.items.toList()) }.toMutableList()
        navigatorExpandedGroups.clear()
        navigatorRawMode = false
        showNavigatorVisualEditor()
    }

    private fun navigatorSerialize(groups: List<NavigatorGroup>): String = buildString {
        groups.forEachIndexed { groupIndex, group ->
            append(groupIndex + 1).append(". ").append(group.name.trim()).append("\n")
            group.items.forEachIndexed { itemIndex, item ->
                append(groupIndex + 1).append(".").append(itemIndex + 1).append(". ").append(item.name.trim()).append("\n")
            }
        }
    }.trimEnd()

    private fun saveNavigatorDraft() {
        NavigatorStorage.saveRaw(this, navigatorSerialize(navigatorEditorGroups))
    }

    private fun showNavigatorVisualEditor() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        base("Редактор навигатора")
        val scroll = ScrollView(this).apply { clipToPadding = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, 8) }
        list.addView(TextView(this).apply {
            text = "Разделы и пункты нумеруются автоматически. Нажми на раздел, чтобы раскрыть его содержимое."
            textSize = 14f; setTextColor(Color.rgb(220, 210, 235)); setPadding(8, 4, 8, 12)
        })
        if (navigatorEditorGroups.isEmpty()) list.addView(TextView(this).apply {
            text = "Разделов пока нет."; textSize = 15f; setTextColor(silver); setPadding(8, 12, 8, 12)
        })
        navigatorEditorGroups.forEachIndexed { index, group ->
            val card = templateCard()
            val heading = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val title = Button(this).apply {
                text = "${index + 1}. ${group.name}  ${if (index in navigatorExpandedGroups) "▴" else "▾"}"
                isAllCaps = false; textSize = 14f; setTextColor(silver); backgroundTintList = null
                background = GradientDrawable().apply { cornerRadius = 12f; setColor(Color.rgb(47, 24, 68)); setStroke(1, violet) }
                setOnClickListener { if (!navigatorExpandedGroups.add(index)) navigatorExpandedGroups.remove(index); showNavigatorVisualEditor() }
            }
            heading.addView(title, LinearLayout.LayoutParams(-1, dp(52)))
            card.addView(heading)
            val groupActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(4)) }
            fun addEditorActionRow(parent: LinearLayout, actions: List<Pair<String, () -> Unit>>) {
                actions.forEachIndexed { actionIndex, entry ->
                    val gap = dp(4)
                    val params = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        if (actionIndex == 0) setMargins(0, 0, gap, 0) else if (actionIndex == actions.lastIndex) setMargins(gap, 0, 0, 0) else setMargins(gap, 0, gap, 0)
                    }
                    parent.addView(actionButton(entry.first, entry.second), params)
                }
            }
            addEditorActionRow(groupActions, listOf(
                "✎" to { showNavigatorNameEditor("Название раздела", group.name) { value -> navigatorEditorGroups[index] = group.copy(name = value); saveNavigatorDraft(); showNavigatorVisualEditor() } },
                "↑" to { if (index > 0) { val v = navigatorEditorGroups.removeAt(index); navigatorEditorGroups.add(index - 1, v); saveNavigatorDraft(); showNavigatorVisualEditor() } },
                "↓" to { if (index < navigatorEditorGroups.lastIndex) { val v = navigatorEditorGroups.removeAt(index); navigatorEditorGroups.add(index + 1, v); saveNavigatorDraft(); showNavigatorVisualEditor() } },
                "×" to { navigatorEditorGroups.removeAt(index); navigatorExpandedGroups.clear(); saveNavigatorDraft(); showNavigatorVisualEditor() }
            ))
            card.addView(groupActions)
            if (index in navigatorExpandedGroups) {
                group.items.forEachIndexed { itemIndex, item ->
                    val itemBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), 0, 0) }
                    itemBlock.addView(TextView(this).apply { text = "${index + 1}.${itemIndex + 1}. ${item.name}"; textSize = 14f; setTextColor(Color.WHITE); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), dp(4), dp(4)) })
                    val itemActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) }
                    addEditorActionRow(itemActions, listOf(
                        "✎" to { showNavigatorNameEditor("Название пункта", item.name) { value -> val updated = group.items.toMutableList(); updated[itemIndex] = item.copy(name = value); navigatorEditorGroups[index] = group.copy(items = updated); saveNavigatorDraft(); showNavigatorVisualEditor() } },
                        "↑" to { if (itemIndex > 0) { val updated = group.items.toMutableList(); val v = updated.removeAt(itemIndex); updated.add(itemIndex - 1, v); navigatorEditorGroups[index] = group.copy(items = updated); saveNavigatorDraft(); showNavigatorVisualEditor() } },
                        "↓" to { if (itemIndex < group.items.lastIndex) { val updated = group.items.toMutableList(); val v = updated.removeAt(itemIndex); updated.add(itemIndex + 1, v); navigatorEditorGroups[index] = group.copy(items = updated); saveNavigatorDraft(); showNavigatorVisualEditor() } },
                        "×" to { val updated = group.items.toMutableList(); updated.removeAt(itemIndex); navigatorEditorGroups[index] = group.copy(items = updated); saveNavigatorDraft(); showNavigatorVisualEditor() }
                    ))
                    itemBlock.addView(itemActions)
                    card.addView(itemBlock)
                }
                card.addView(actionButton("+ Добавить пункт") { showNavigatorNameEditor("Новый пункт", "") { value -> navigatorEditorGroups[index] = group.copy(items = group.items + NavigatorItem(group.items.size + 1, value)); saveNavigatorDraft(); showNavigatorVisualEditor() } })
            }
            val params = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 6, 0, 8) }; list.addView(card, params)
        }
        scroll.addView(list)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        button("+ Добавить раздел") { showNavigatorNameEditor("Новый раздел", "") { value -> navigatorEditorGroups.add(NavigatorGroup(navigatorEditorGroups.size + 1, value, emptyList())); saveNavigatorDraft(); showNavigatorVisualEditor() } }
        button("Сохранить") {
            val raw = navigatorSerialize(navigatorEditorGroups)
            NavigatorStorage.saveRaw(this, raw)
            showNavigatorSavedDialog("Разделов: ${navigatorEditorGroups.size}\nПунктов: ${navigatorEditorGroups.sumOf { it.items.size }}")
        }
        button("Обычный текстовый редактор") { showNavigatorRawEditor() }
        button("← Назад") { showSettingsPage() }
    }

    private fun showNavigatorNameEditor(title: String, initial: String, onSave: (String) -> Unit) {
        base(title)
        val inset = (8 * resources.displayMetrics.density).toInt()
        content.setPadding(inset, content.paddingTop, inset, content.paddingBottom)
        val form = createEditorForm()
        val name = field("Название", initial, form)
        val compactInputHeight = (40 * resources.displayMetrics.density).toInt()
        name.minHeight = compactInputHeight
        name.maxHeight = compactInputHeight
        name.layoutParams = name.layoutParams.apply { height = compactInputHeight }
        editorActions(form, "Сохранить", "← Назад", {
            val value = name.text.toString().trim()
            if (value.isBlank()) { name.error = "Введите название"; return@editorActions }
            onSave(value)
        }, { showNavigatorVisualEditor() })
    }

    private fun showNavigatorRawEditor() {
        base("Навигатор · текст")
        val editor = EditText(this).apply {
            setText(navigatorSerialize(navigatorEditorGroups).ifBlank { NavigatorStorage.loadRaw(this@MainActivity) })
            hint = "1. Название раздела\n1.1. Название пункта"
            setTextColor(Color.WHITE); setHintTextColor(Color.rgb(155, 137, 174)); textSize = 16f
            gravity = Gravity.TOP or Gravity.START; setSingleLine(false); minLines = 10; maxLines = 18
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(12, 12, 12, 12)
            background = GradientDrawable().apply { cornerRadius = 14f; setColor(Color.rgb(24, 13, 35)); setStroke(2, Color.rgb(164, 105, 224)) }
        }
        editor.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                NavigatorStorage.saveRaw(this@MainActivity, s?.toString().orEmpty())
            }
        })
        fun finishRawEditing() {
            NavigatorStorage.saveRaw(this, editor.text.toString())
            navigatorEditorGroups = NavigatorStorage.parse(this).toMutableList()
            navigatorExpandedGroups.clear()
            showNavigatorVisualEditor()
        }
        val scroll = ScrollView(this).apply { addView(editor) }
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        button("Сохранить текст") { finishRawEditing() }
        button("← К визуальному редактору") { finishRawEditing() }
    }

    private fun showNavigatorSavedDialog(message: String) {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val dialog = AlertDialog.Builder(this).create()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.rgb(24, 13, 35))
                setStroke(dp(1), Color.rgb(164, 105, 224))
            }
        }
        panel.addView(TextView(this).apply {
            text = "Навигатор сохранён"
            textSize = 20f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(silver)
        })
        panel.addView(TextView(this).apply {
            text = message
            textSize = 16f
            setTextColor(Color.rgb(220, 210, 235))
            setPadding(0, dp(12), 0, dp(14))
        })
        panel.addView(Button(this).apply {
            text = "ПОНЯТНО"
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.rgb(205, 170, 244))
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.rgb(48, 27, 67))
                setStroke(dp(1), Color.rgb(132, 73, 190))
            }
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(-1, dp(44)))
        dialog.setView(panel)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private fun isObserverAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return enabled.split(':').any { it.contains("ReportChatAccessibilityService", ignoreCase = true) }
    }


    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }

    private fun showAdministratorSettings(restoreCommandScrollY: Int = 0) {
        base("Администратор")
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val level = prefs.getInt("admin_personal_level", 1).coerceIn(1, 5)
        val gender = prefs.getString("admin_gender", "М") ?: "М"

        content.addView(TextView(this).apply {
            text = "Уровень администратора"
            textSize = 18f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setPadding(4, 8, 4, 6)
        })
        button("Уровень: $level") {
            val choices = (1..5).map { "Уровень $it" }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Уровень администратора")
                .setSingleChoiceItems(choices, level - 1) { dialog, which ->
                    prefs.edit().putInt("admin_personal_level", which + 1).apply()
                    dialog.dismiss()
                    showAdministratorSettings()
                }
                .setNegativeButton("Отмена", null)
                .create().also { styleGothicDialog(it); it.show() }
        }

        content.addView(TextView(this).apply {
            text = "Пол"
            textSize = 16f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setPadding(4, 12, 4, 5)
        })
        val genderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun genderTile(value: String, label: String, color: Int) {
            val selected = gender == value
            genderRow.addView(actionButton((if (selected) "✓ " else "") + label) {
                prefs.edit().putString("admin_gender", value).apply()
                showAdministratorSettings()
            }.apply {
                setTextColor(color)
                background = GradientDrawable().apply {
                    cornerRadius = 16f
                    setColor(if (selected) Color.rgb(54, 35, 72) else Color.rgb(30, 19, 42))
                    setStroke(if (selected) 3 else 1, color)
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(4, 3, 4, 3) })
        }
        genderTile("М", "М", Color.rgb(100, 190, 255))
        genderTile("Ж", "Ж", Color.rgb(255, 125, 190))
        content.addView(genderRow)

        content.addView(TextView(this).apply {
            text = "Команды"
            textSize = 18f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(silver)
            setPadding(4, 18, 4, 6)
        })
        showAdminCommandList(restoreCommandScrollY)
        button("← Назад") { showSettingsPage() }
    }

    private fun showAdminCommandList(restoreScrollY: Int = adminCommandScrollY) {
        adminCommandLevelButtons.clear()
        val items = AdminCommandStorage.load(this)
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEach { item ->
            val card = templateCard().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(12, 8, 8, 8) }
            card.setOnClickListener { showAdminCommandLevelEditor(item) }
            card.setOnLongClickListener { if (item.description == "Пользовательская команда") showAdminCustomCommandMenu(item) else showAdminCommandLevelEditor(item); true }
            card.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply { text = item.command; textSize = 17f; typeface = Typeface.create("serif", Typeface.BOLD); setTextColor(Color.WHITE) })
                addView(TextView(this@MainActivity).apply { text = item.description; textSize = 12f; setTextColor(Color.rgb(195,181,210)); setPadding(0,2,6,0) })
                if (item.description == "Пользовательская команда") addView(TextView(this@MainActivity).apply { text = "Пользовательская"; textSize = 10f; setTextColor(Color.rgb(190,145,235)) })
            }, LinearLayout.LayoutParams(0,-2,1f))
            val levelButton = actionButton(if (item.level == 0) "Ур. —" else "Ур. " + item.level) { showAdminCommandLevelEditor(item) }
            adminCommandLevelButtons[item.command.lowercase()] = levelButton
            card.addView(levelButton)
            list.addView(card, LinearLayout.LayoutParams(-1,-2).apply { setMargins(0,3,0,3) })
        }
        scroll.addView(list)
        scroll.setOnScrollChangeListener { _, _, scrollY, _, _ -> adminCommandScrollY = scrollY }
        content.addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        scroll.post { scroll.scrollTo(0, restoreScrollY.coerceAtLeast(0)) }
        content.addView(actionButton("+") { showAdminCommandEditor() }, LinearLayout.LayoutParams(-1,-2))
    }

    private fun showAdminCommandLevelEditor(item: AdminCommand) {
        val latest = AdminCommandStorage.load(this)
        val index = latest.indexOfFirst { it.command.equals(item.command, true) }
        if (index < 0) return
        val options = listOf("Не задан") + (1..5).map { "Уровень " + it }
        AlertDialog.Builder(this).setTitle("Уровень команды " + item.command)
            .setSingleChoiceItems(options.toTypedArray(), item.level) { dialog, which ->
                latest[index] = latest[index].copy(level = which)
                AdminCommandStorage.save(this, latest)
                adminCommandLevelButtons[item.command.lowercase()]?.text = if (which == 0) "Ур. —" else "Ур. $which"
                dialog.dismiss()
            }.setNegativeButton("Отмена", null).create().also { styleGothicDialog(it); it.show() }
    }

    private fun showAdminCustomCommandMenu(item: AdminCommand) {
        AlertDialog.Builder(this).setTitle(item.command).setItems(arrayOf("Редактировать", "Удалить")) { dialog, which ->
            dialog.dismiss()
            if (which == 0) showAdminCommandEditor(item) else
                AlertDialog.Builder(this).setTitle("Удалить команду?")
                    .setMessage("Команда ${item.command} будет удалена.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        AdminCommandStorage.save(this, AdminCommandStorage.load(this).filterNot { it.command.equals(item.command, true) })
                        showAdministratorSettings()
                    }.create().also { styleGothicDialog(it); it.show() }
        }.create().also { styleGothicDialog(it); it.show() }
    }

    private fun showAdminCommandEditor(existing: AdminCommand? = null) {
        val input = EditText(this).apply { hint = "/command"; setSingleLine(true); setTextColor(silver); setHintTextColor(Color.rgb(150,130,170)); setText(existing?.command.orEmpty()) }
        var level = existing?.level ?: 0
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(8,4,8,4)
            addView(TextView(this@MainActivity).apply { text = "Название команды"; setTextColor(silver) })
            addView(input)
            addView(TextView(this@MainActivity).apply { text = "Требуемый уровень"; setTextColor(silver); setPadding(2,12,2,3) })
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            (0..5).forEach { n ->
                row.addView(actionButton(if (n == level) "✓ " + if (n == 0) "—" else n.toString() else if (n == 0) "—" else n.toString()) {
                    level = n
                    for (i in 0 until row.childCount) (row.getChildAt(i) as? Button)?.text =
                        if (i == level) "✓ " + if (i == 0) "—" else i.toString() else if (i == 0) "—" else i.toString()
                }, LinearLayout.LayoutParams(0,-2,1f).apply { setMargins(2,2,2,2) })
            }
            addView(row)
        }
        val dialogTitle = TextView(this).apply {
            text = if (existing == null) "Добавить команду" else "Редактировать команду"
            textSize = 20f
            typeface = Typeface.create("serif", Typeface.BOLD)
            setTextColor(Color.rgb(235, 215, 255))
            setPadding((24 * resources.displayMetrics.density).toInt(), (18 * resources.displayMetrics.density).toInt(), (24 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt())
        }
        val dialog = AlertDialog.Builder(this).setCustomTitle(dialogTitle)
            .setView(form).setNegativeButton("Отмена", null).setPositiveButton(if (existing == null) "Добавить" else "Сохранить", null).create()
        styleGothicDialog(dialog)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.rgb(190, 150, 235))
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.rgb(190, 150, 235))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val command = input.text.toString().trim()
                if (!Regex("^/[A-Za-z0-9_]+$").matches(command)) { input.error = "Введите команду, начиная с /"; return@setOnClickListener }
                val latest = AdminCommandStorage.load(this)
                if (latest.any { it.command.equals(command,true) && !it.command.equals(existing?.command,true) }) { input.error = "Такая команда уже есть"; return@setOnClickListener }
                if (existing == null) latest.add(AdminCommand(command,"Пользовательская команда",level))
                else {
                    val idx = latest.indexOfFirst { it.command.equals(existing.command,true) }
                    if (idx >= 0) latest[idx] = latest[idx].copy(command=command,level=level)
                }
                AdminCommandStorage.save(this,latest); dialog.dismiss(); showAdministratorSettings()
            }
        }
        dialog.show()
    }

    private fun showImportExportMenu() {
        base("Импорт и экспорт")
        settingsTile("Импорт", "Загрузить настройки из файла", centerText = true) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
            }
            startActivityForResult(intent, REQUEST_IMPORT_SETTINGS)
        }
        settingsTile("Экспорт", "Сохранить настройки в файл", centerText = true) {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "GKeyboard-settings.json")
            }
            startActivityForResult(intent, REQUEST_EXPORT_SETTINGS)
        }
        button("← Назад") { showSettingsPage() }
    }

    private fun settingsTile(title: String, description: String, centerText: Boolean = false, action: () -> Unit) {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (centerText) Gravity.CENTER else Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(12, 10, 12, 10)
            minimumHeight = 0
            background = GradientDrawable().apply {
                cornerRadius = 22f
                setColor(Color.rgb(34, 17, 52))
                setStroke(2, Color.rgb(132, 73, 190))
            }
            elevation = 8f
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 18f
                gravity = if (centerText) Gravity.CENTER else Gravity.START
                typeface = Typeface.create("serif", Typeface.BOLD)
                setTextColor(silver)
            }, LinearLayout.LayoutParams(
                if (centerText) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            if (description.isNotBlank()) {
                addView(TextView(this@MainActivity).apply {
                    text = description
                    textSize = 13f
                    gravity = if (centerText) Gravity.CENTER else Gravity.START
                    setTextColor(Color.rgb(205, 190, 225))
                    setPadding(0, 4, 0, 0)
                }, LinearLayout.LayoutParams(
                    if (centerText) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
            }
            setOnClickListener { action() }
        }
        content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, 8, 0, 8)
        })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            when (requestCode) {
                REQUEST_EXPORT_T9_WORDS -> {
                    val words = personalT9Words().sorted().joinToString("\n")
                    contentResolver.openOutputStream(uri)?.use { it.write((if (words.isEmpty()) "" else "$words\n").toByteArray(Charsets.UTF_8)) }
                        ?: throw IllegalStateException("Не удалось сохранить файл")
                    showT9DictionarySettings(); return
                }
                REQUEST_IMPORT_T9_WORDS -> {
                    val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 1024 * 1024) throw IllegalArgumentException("Файл больше 1 МБ")
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } ?: throw IllegalStateException("Не удалось прочитать файл")
                    val raw = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                    val lines = raw.lineSequence().map { it.trim().lowercase() }.filter { it.isNotBlank() }.toList()
                    if (lines.size > 10000) throw IllegalArgumentException("В файле больше 10 000 непустых строк")
                    val imported = lines.filter { isValidT9Entry(it) }.toSet()
                    val existing = personalT9Words()
                    val added = imported.count { it !in existing }
                    val skipped = lines.size - imported.size
                    existing.addAll(imported)
                    savePersonalT9Words(existing)
                    AlertDialog.Builder(this)
                        .setTitle("Импорт завершён")
                        .setMessage("Добавлено: $added\nУже было в словаре: " + (imported.size - added) +
                            "\nПропущено некорректных строк: $skipped\nВсего записей в личном словаре: " + existing.size)
                        .setPositiveButton("ОК", null)
                        .create().also { styleGothicDialog(it); it.show() }
                    showT9DictionarySettings(); return
                }
                REQUEST_EXPORT_SETTINGS -> {
                    val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).all
                    val json = JSONObject()
                    prefs.forEach { (key, value) ->
                        when (value) {
                            is String -> json.put(key, value)
                            is Boolean, is Int, is Long, is Float, is Double -> json.put(key, value)
                            is Set<*> -> json.put(key, JSONArray(value.filterIsInstance<String>()))
                        }
                    }
                    contentResolver.openOutputStream(uri)?.use { it.write(json.toString(2).toByteArray(Charsets.UTF_8)) }
                }
                REQUEST_IMPORT_SETTINGS -> {
                    val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException("Не удалось прочитать файл")
                    val json = JSONObject(raw)
                    val editor = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).edit().clear()
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        when (val value = json.get(key)) {
                            is String -> editor.putString(key, value)
                            is Boolean -> editor.putBoolean(key, value)
                            is Int -> editor.putInt(key, value)
                            is Long -> editor.putLong(key, value)
                            is Double -> editor.putFloat(key, value.toFloat())
                            is JSONArray -> {
                                val values = mutableSetOf<String>()
                                for (i in 0 until value.length()) values.add(value.getString(i))
                                editor.putStringSet(key, values)
                            }
                        }
                    }
                    editor.apply()
                }
            }
            showImportExportMenu()
        } catch (error: Exception) {
            base("Ошибка импорта/экспорта")
            content.addView(TextView(this).apply {
                text = error.message ?: "Не удалось обработать файл настроек."
                textSize = 15f
                setTextColor(Color.WHITE)
            })
            button("← Назад") { showImportExportMenu() }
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
        statusLine("Работает поверх других приложений", Settings.canDrawOverlays(this))
        statusLine("Специальные возможности", isObserverAccessibilityEnabled())
    }
    private fun showCategories() {
        base("Наказания и ответы")
        button("Список наказаний") { showPunishmentCategories() }
        button("Ответы") { showQuickResponseMenu() }
    }
    private fun showPunishmentCategories() {
        base("Наказания")
        button("Команды для выдачи") { showDeliveryCommandEditor() }
        categories.forEach { category -> button(category) { selectedCategory = category; showCategoryActions() } }
        button("← Назад") { showCategories() }
    }

    private fun showDeliveryCommandEditor() {
        base("Команды для выдачи")
        content.addView(TextView(this).apply {
            text = "Введите разрешённые команды — по одной на строку."
            textSize = 13f; setTextColor(silver); setPadding(4, 4, 4, 10)
        })
        val editor = EditText(this).apply {
            setText(DeliveryCommandStorage.loadRaw(this@MainActivity))
            hint = "/offmute Nick 20 причина"
            minLines = 5; maxLines = 12; gravity = Gravity.TOP or Gravity.START
            textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
            setPadding(12, 12, 12, 12)
            background = GradientDrawable().apply { cornerRadius = 14f; setColor(Color.rgb(25, 19, 35)); setStroke(2, Color.rgb(132, 73, 190)) }
        }
        content.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        buttonIn(content, "Сохранить") {
            val lines = editor.text.toString().lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
            val allowed = setOf("/offmute", "/offunmute", "/offjail", "/offunjail", "/offwarn", "/offunwarn", "/offban", "/unban")
            val invalid = lines.firstOrNull { it.substringBefore(" ").lowercase(java.util.Locale.ROOT) !in allowed }
            if (invalid != null) {
                editor.error = "Недопустимая команда: $invalid"
                return@buttonIn
            }
            DeliveryCommandStorage.saveRaw(this, lines.joinToString("\n"))
            Toast.makeText(this, "Команды сохранены", Toast.LENGTH_SHORT).show()
            showPunishmentCategories()
        }
        buttonIn(content, "← Назад") { showPunishmentCategories() }
    }
    private fun showQuickResponseMenu() {
        base("Ответы")
        button("Добавить") { editingQuickIndex = -1; showQuickResponseEditor(null) }
        button("Просмотр списка") { showQuickResponseList() }
        button("← Назад") { showCategories() }
    }
    private fun showQuickResponseEditor(existing: QuickResponse?) {
        base("Быстрый ответ")
        val form = createEditorForm()
        val name = field("Название", existing?.name.orEmpty(), form, 40)
        val command = field("Команда (если нужна)", existing?.command.orEmpty(), form, 40)
        val message = field("Текст", existing?.text.orEmpty(), form, 40)
        editorActions(form, "Сохранить", "Отменить", {
            val n = name.text.toString().trim()
            val cmd = command.text.toString().trim()
            val t = message.text.toString().trim()
            if (n.isEmpty() || t.isEmpty()) {
                if (n.isEmpty()) name.error = "Укажите название"
                if (t.isEmpty()) message.error = "Укажите текст"
                return@editorActions
            }
            val items = QuickResponseStorage.load(this)
            val item = QuickResponse(n, cmd, t)
            if (editingQuickIndex in items.indices) items[editingQuickIndex] = item else items.add(item)
            QuickResponseStorage.save(this, items)
            showQuickResponseList()
        }) { showQuickResponseMenu() }
    }
    private fun showQuickResponseList() {
        base("Список ответов")
        val items = QuickResponseStorage.load(this)
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 8)
        }
        if (items.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Список пока пуст."
                setTextColor(silver)
                setPadding(8, 12, 8, 12)
            })
        }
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
                confirmDelete("Удалить быстрый ответ?", item.name) {
                    val latest = QuickResponseStorage.load(this@MainActivity)
                    if (index in latest.indices) latest.removeAt(index)
                    QuickResponseStorage.save(this@MainActivity, latest)
                    showQuickResponseList()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(row)
            val params = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 12) }
            list.addView(card, params)
        }
        scroll.addView(list)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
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
        val name = field("Название", existing?.name.orEmpty(), form, 40)
        val command = field("Команда", existing?.command.orEmpty(), form, 40)
        val time = field("Время (если нужно)", existing?.time.orEmpty(), form, 40)
        val reason = field("Причина", existing?.reason.orEmpty(), form, 40)
        editorActions(form, "Сохранить", "← Назад", {
            val n = name.text.toString().trim()
            val c = command.text.toString().trim()
            if (n.isEmpty() || c.isEmpty()) {
                if (n.isEmpty()) name.error = "Укажите название"
                if (c.isEmpty()) command.error = "Укажите команду"
                return@editorActions
            }
            val items = PunishmentStorage.load(this)
            val value = PunishmentTemplate(selectedCategory, n, c, time.text.toString().trim(), reason.text.toString().trim())
            if (editingIndex >= 0 && editingIndex < items.size) items[editingIndex] = value else items.add(value)
            PunishmentStorage.save(this, items)
            showList()
        }) { showCategoryActions() }
    }

    private fun editorActions(parent: LinearLayout, primaryLabel: String, secondaryLabel: String, primaryAction: () -> Unit, secondaryAction: () -> Unit) {
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun action(label: String, callback: () -> Unit): Button = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 16f
                typeface = Typeface.create("serif", Typeface.BOLD)
                setTextColor(silver)
                backgroundTintList = null
                background = GradientDrawable().apply {
                    cornerRadius = 18f
                    setColor(Color.rgb(34, 17, 52))
                    setStroke(2, Color.rgb(132, 73, 190))
                }
                setPadding(8, 8, 8, 8)
                setOnClickListener { callback() }
            }
            val first = action(primaryLabel, primaryAction)
            val second = action(secondaryLabel, secondaryAction)
            row.addView(first, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 6, 5, 6) })
            row.addView(second, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(5, 6, 0, 6) })
            parent.addView(row, LinearLayout.LayoutParams(-1, -2))
        } else {
            buttonIn(parent, primaryLabel, primaryAction)
            buttonIn(parent, secondaryLabel, secondaryAction)
        }
    }

    private fun createEditorForm(): LinearLayout {
        if (resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) return content

        // На узких альбомных экранах используем одну прокручиваемую колонку,
        // чтобы поля не сжимались из-за декоративной панели.
        val availableWidthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        if (availableWidthDp < 600) {
            content.removeAllViews()
            content.setPadding(8, 4, 8, 4)
            val scroll = ScrollView(this).apply {
                isFillViewport = false
                clipToPadding = false
            }
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8, 2, 8, 8)
            }
            column.addView(TextView(this).apply {
                text = "ФОРМА"
                textSize = 18f
                gravity = Gravity.CENTER
                typeface = Typeface.create("serif", Typeface.BOLD)
                setTextColor(silver)
                setShadowLayer(7f, 0f, 0f, violet)
                setPadding(0, 2, 0, 5)
            })
            scroll.addView(column)
            content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            return column
        }

        // На широких экранах — двухколоночная компоновка.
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
            isFillViewport = false
            clipToPadding = false
            // Поля и кнопки можно прокрутить над открытой экранной клавиатурой.
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(12, 0, 2, 8)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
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

    private fun field(label: String, value: String, parent: LinearLayout = content, heightDp: Int = 64): EditText {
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
            // Клавиатура ведёт пользователя последовательно по полям формы.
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
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val widthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        // Единая высота для всех полей; в альбомной ориентации немного компактнее.
        // Фиксируем высоту самого поля, а не рассчитываем её по ширине экрана.
        val inputHeight = (heightDp * resources.displayMetrics.density).toInt()
        input.minHeight = inputHeight
        input.maxHeight = inputHeight
        input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
        parent.addView(input, LinearLayout.LayoutParams(-1, inputHeight))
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

    private fun styleGothicDialog(dialog: AlertDialog) {
        // Apply the window background before show() to avoid the default white flash.
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 22f
            setColor(Color.rgb(22, 13, 34))
            setStroke(2, Color.rgb(132, 73, 190))
        })
        dialog.setOnShowListener {
            fun styleTextViews(view: View, titleStyled: BooleanArray) {
                if (view is EditText) {
                    view.setTextColor(Color.rgb(235, 225, 245))
                    view.setHintTextColor(Color.rgb(160, 140, 180))
                } else if (view is TextView) {
                    if (!titleStyled[0]) {
                        view.setTextColor(Color.rgb(220, 190, 250))
                        view.typeface = Typeface.create("serif", Typeface.BOLD)
                        titleStyled[0] = true
                    } else {
                        view.setTextColor(Color.rgb(218, 205, 235))
                    }
                } else if (view is android.view.ViewGroup) {
                    for (index in 0 until view.childCount) {
                        styleTextViews(view.getChildAt(index), titleStyled)
                    }
                }
            }
            dialog.window?.decorView?.let { styleTextViews(it, booleanArrayOf(false)) }
            listOf(-1, -2, -3).forEach { id ->
                dialog.getButton(id)?.apply {
                    setTextColor(Color.rgb(205, 170, 244))
                    typeface = Typeface.create("serif", Typeface.BOLD)
                }
            }
        }
    }

    private fun confirmDelete(title: String, itemName: String, onConfirm: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("«$itemName» будет удалён без возможности отмены. Продолжить?")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ -> onConfirm() }
            .create().also { styleGothicDialog(it); it.show() }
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
                    confirmDelete("Удалить шаблон наказания?", item.name) {
                        val latest = PunishmentStorage.load(this@MainActivity)
                        if (indexed.index in latest.indices) latest.removeAt(indexed.index)
                        PunishmentStorage.save(this@MainActivity, latest)
                        showList()
                    }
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