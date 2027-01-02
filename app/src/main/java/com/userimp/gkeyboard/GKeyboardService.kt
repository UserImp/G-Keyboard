package com.userimp.gkeyboard

// KSG Keyboard: use the refreshed drawable-nodpi PNG icon set.

import android.inputmethodservice.InputMethodService
import android.content.ClipboardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ClipData
import android.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.PopupWindow

data class ClipboardEntry(val text: String, val pinned: Boolean, val timestamp: Long)

/** KSG Keyboard with base typing and the first agreed admin workflows. */
class GKeyboardService : InputMethodService() {
    private var antiMpCommandReceiver: BroadcastReceiver? = null
    private companion object {
        const val ACTION_ANTI_MP_SEND = "com.userimp.gkeyboard.action.ANTI_MP_SEND"
        const val ACTION_ANTI_MP_RESULT = "com.userimp.gkeyboard.action.ANTI_MP_RESULT"
        const val EXTRA_ANTI_MP_COMMAND = "anti_mp_command"
        const val EXTRA_ANTI_MP_SUCCESS = "anti_mp_success"
    }
    private var english = false
    private var symbols = false
    private var capsLocked = false
    private var shiftOnce = false
    private var lastShiftTap = 0L
    private var keyboardRoot: LinearLayout? = null
    private var lastKeyboardHeightPx = 0
    private var keyboardBaseHeightPx = 0
    private var renderedScreen: Screen? = null
    private var suggestionsRow: LinearLayout? = null
    private val characterButtons = mutableListOf<Pair<Button, Char>>()
    private var screen = Screen.KEYBOARD
    private var pendingFormAuthor = ""
    private var playerId = ""
    private var coordinatePlayerId = ""
    private var coordinateVehicleId = ""
    private var selectedCoordinateIndex = -1
    private var adminHelpId = ""
    private var commandInputTitle = ""
    private var commandInputBackScreen = Screen.ADMIN_COMMANDS
    private var commandInputHint = ""
    private var commandInputNumeric = false
    private var commandInputSecondNumeric = false
    private var commandInputSecondOptional = false
    private var commandInputValidator: ((String) -> String?)? = null
    private var commandInputTwoValidator: ((String, String) -> String?)? = null
    private var commandInputValue = ""
    private var commandInputSecondHint: String? = null
    private var commandInputSecondValue = ""
    private var commandInputDisplay: TextView? = null
    private var commandInputStep = 0
    private var commandInputSubmit: ((String) -> Unit)? = null
    private var commandInputSubmitTwo: ((String, String) -> Unit)? = null
    private var suspectId = ""
    private var activeSpecIsSender = true
    private var activeSpecId = ""
    private var returnToSpecId = ""
    private var specReturnAvailable = false
    private var lastSpecId = ""
    private var lastSpecIsSender = true
    private var pendingSpecGotoId = ""
    private var specReturnScreen = Screen.SPEC_ACTIVE
    private var reportContextActive = false
    private var reportReturnScreen = Screen.REPORT_ACTIONS
    private var navigatorReportTime = ""
    private var navigatorReportNick = ""
    private var navigatorReportAuthorId = ""
    private var navigatorReportMessage = ""
    private var navigatorSelectedGroup: NavigatorGroup? = null
    private var navigatorSelectedItem: NavigatorItem? = null
    private var punishmentReturnScreen = Screen.PUNISHMENT_ID
    private var quickResponseReportTime = ""
    private var quickResponseReportNick = ""
    private var quickResponseReportAuthorId = ""
    private var quickResponseReportMessage = ""
    private var quickResponseFromObserverReport = false
    private var punishmentFromObserverReport = false
    private var punishmentReportTime = ""
    private var punishmentReportNick = ""
    private var punishmentReportAuthorId = ""
    private var punishmentReportMessage = ""
    private var selectedPunishmentCategory = "Деморган"
    private var chatMode = ChatMode.OFF
    private var idModeIndicator = false
    private var chatModePopup: PopupWindow? = null
    private var modeIndicatorButton: Button? = null
    private var clipboardPopup: PopupWindow? = null
    private var clipboardConfirmPopup: PopupWindow? = null
    private var clipboardListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var showingPinnedClipboard = true
    private var clipboardScreenVisible = false
    private var observerTextView: LinearLayout? = null
    private var observerClearFirstTapAt = 0L
    private var observerButton: Button? = null
    private var observerRenderedRaw: String? = null
    private var observerRenderedTarget: LinearLayout? = null
    private var formsRenderedRaw: String? = null
    private val deliveryIssued = mutableSetOf<String>()
    private val observerRefreshOnDataChange = Runnable {
        updateObserverButtonCount()
        if (screen == Screen.TELEPORT && observerTextView != null) renderObserverEntries()
    }
    private val formsRefreshOnDataChange = Runnable {
        if (screen != Screen.FORMS_MENU || keyboardRoot == null) return@Runnable
        val latest = observerPrefs.getString("captured_forms", "[]") ?: "[]"
        if (latest != formsRenderedRaw) refreshKeyboard()
    }
    private val observerPrefs by lazy { getSharedPreferences("ksg_observer", MODE_PRIVATE) }
    private val observerPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "captured_player_lines") {
            observerHandler.removeCallbacks(observerRefreshOnDataChange)
            observerHandler.post(observerRefreshOnDataChange)
        } else if (key == "captured_forms") {
            observerHandler.removeCallbacks(formsRefreshOnDataChange)
            observerHandler.postDelayed(formsRefreshOnDataChange, 80L)
        } else if (activeSpecId.isNotBlank() && (key == "spec_nick_$activeSpecId" || key == "spec_nick_seen_$activeSpecId")) {
            observerHandler.post { if (screen == Screen.SPEC_ACTIVE) refreshKeyboard() }
        }
    }
    private val observerHandler = Handler(Looper.getMainLooper())
    private val clipboardPrefs by lazy { getSharedPreferences("ksg_clipboard", MODE_PRIVATE) }
    private val russianWords = """
        привет приветствую добрый доброе доброго здравствуйте спасибо пожалуйста сейчас хорошо
        понял сделаю готово можно нужно будет если почему потому тогда время игрок жалоба нарушение
        наказание администратор проверка наблюдаю ожидайте минуту секунду вердикт отказано одобрено
        доказательства предоставьте уточните рассмотрено закрыто работает ошибка аккуратно активно
        администрация админы адрес автомобиль автоматически абсолютно анализ апелляция архив баг баланс
        бан бесплатно быстрый будьте важно ваш ваша ваше ваши верно вернуться вечер вместе внимание
        вопрос возможно войти выйти всё всегда временно восстановить встреча выбор вывод гарантия готов
        господи государственный доказательство добавить дополнительно доступ доверие жалобы жалобщик завтра
        здесь изменить информация исправить исправление история каждый календарь качество клавиатура
        команда комментарий конечно контроль корректно красиво личный лучше максимум мороз Москва набрать
        написать необходимо нельзя новый номер нормально обновить обновление одобрено ожидание ожидайте
        окончательно описание ответ ответы отправитель отправить оставить отлично открыть отказ очередь
        полностью повторно подтвердить подтверждение понятно правильно предоставить проверить проверка
        проблема продолжить просмотр прошу работает работа результат русский сегодня согласен сообщение
        сообщить состояние спокойно срок сроки сразу старший статус стараюсь сейчас сделать сделано следить
        следующий случай список тогда только точно требование требуется уточнить хорошо через
        частично человек число чтобы шаг это
    """.split(Regex("\\s+")).filter { it.isNotBlank() }
    private val englishWords = """
        hello hi thanks thank please sorry yes no okay good morning evening night player admin report done
        wait check ready welcome understand about above accept account action active actually administrator
        after again against all allow already also always answer any app application around ask available back
        because before begin better between build button can change choose clear click close code command
        complete confirm connect continue correct current date day default delete detail different download
        edit end error every example file find first fix follow form from function game get give go great had
        has have help here hold how import input install into item keyboard know language last later launch
        leave let like list load local long look made make manage many may message more most move much name
        need new next now number off on one online only open order other page pass people personal phone press
        preview problem process profile provide quick read receive remove reply request reset restart result
        return save screen search see select send service settings should show sign simple start status stop
        success support switch system take tell test text than that their them then there these they thing
        think this time today together tool try turn type under update upload use user using version want was
        way we welcome well what when where which who why will with without word work working write your
    """.split(Regex("\\s+")).filter { it.isNotBlank() }
    private val backspaceHandler = Handler(Looper.getMainLooper())
    private var backspaceRunnable: Runnable? = null

    private enum class ChatMode { OFF, A, N, F }

    private enum class Screen {
        KEYBOARD, FORMS_MENU, FORM_CONFIRM, ADMIN, ADMIN_COMMANDS, MOVEMENT, TELEPORTS, UTILITIES, COMMAND_INPUT, SPEC_ADMIN, TELEPORT, SPEC_ID, SPEC_ACTIVE, SPEC_WALK, REPORT_ID, REPORT_ACTIONS,
        REPORT_EXTRA, REPORT_SUSPECT_ID, REPORT_SPEC_CHOICES, NAVIGATOR_GROUPS, NAVIGATOR_ITEMS, NAVIGATOR_CONFIRM, COORDINATE_MAP, COORDINATE_CONFIRM, DELIVERY_COMMANDS, PUNISHMENT_ID, PUNISHMENT_TYPES, PUNISHMENT_TEMPLATES, QUICK_RESPONSE_ID, QUICK_RESPONSE_TEMPLATES, ACTIVITY
    }

    override fun onEvaluateFullscreenMode(): Boolean = false
    override fun onCreateInputView(): View = buildKeyboard()

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting && screen == Screen.KEYBOARD) {
            capsLocked = false
            shiftOnce = true
        }
        // Send the queued vehicle-position command on the next KSG Keyboard
        // opening in any app, not only Grand Mobile. Keep it queued if sending fails.
        val coordinatePrefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val queuedVehicleCommand = coordinatePrefs.getString("coordinate_pending_getcarpos", "").orEmpty()
        if (queuedVehicleCommand.isNotBlank() && currentInputConnection != null &&
            sendCommandResult(queuedVehicleCommand)) {
            coordinatePrefs.edit().remove("coordinate_pending_getcarpos").apply()
        }
        startClipboardMonitoring()
        val formPrefs = getSharedPreferences("ksg_observer", MODE_PRIVATE)
        val pendingAuthor = formPrefs.getString("pending_form_confirmation", "").orEmpty()
        if (pendingAuthor.isNotBlank()) {
            pendingFormAuthor = pendingAuthor
            screen = Screen.FORM_CONFIRM
        }
        refreshKeyboard()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stopClipboardMonitoring()
        clipboardPopup?.dismiss()
        clipboardPopup = null
        clipboardScreenVisible = false
        super.onFinishInputView(finishingInput)
    }

    private fun refreshKeyboard() {
        keyboardRoot?.let { root ->
            // Never use the currently rendered height as the next baseline:
            // it may already include the 28dp suggestions expansion.
            if (lastKeyboardHeightPx > 0) {
                // Standard panels match the normal keyboard height.
                // Expanded panels: Commands and text-entry input, which needs
                // extra room above the on-screen text keyboard.
                val targetHeight = when (screen) {
                    Screen.KEYBOARD -> if (pendingSpecGotoId.isNotBlank()) ViewGroup.LayoutParams.WRAP_CONTENT else
                        (if (keyboardBaseHeightPx > 0) keyboardBaseHeightPx else lastKeyboardHeightPx) +
                        if (!symbols && suggestionsRow?.visibility == View.VISIBLE) dp(28) else 0
                    Screen.ADMIN_COMMANDS, Screen.SPEC_ACTIVE, Screen.FORMS_MENU, Screen.PUNISHMENT_TEMPLATES, Screen.QUICK_RESPONSE_TEMPLATES, Screen.NAVIGATOR_GROUPS, Screen.NAVIGATOR_ITEMS -> minOf(
                        lastKeyboardHeightPx + dp(55),
                        (resources.displayMetrics.heightPixels * 0.72f).toInt()
                    )
                    Screen.ACTIVITY -> minOf(
                        lastKeyboardHeightPx + dp(145),
                        (resources.displayMetrics.heightPixels * 0.78f).toInt()
                    )
                    // The numeric ID panel should use its compact natural height,
                    // matching the existing report-ID keypad rather than expanding
                    // to the taller command-entry layout.
                    Screen.COMMAND_INPUT -> ViewGroup.LayoutParams.WRAP_CONTENT
                    // Ordinary panels wrap their content instead of inheriting
                    // the full keyboard height, eliminating unused bottom space.
                    else -> ViewGroup.LayoutParams.WRAP_CONTENT
                }
                root.layoutParams = (root.layoutParams ?: ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, targetHeight
                )).apply { height = targetHeight }
            }
            root.removeAllViews()
            observerButton = null
            // The coordinate map is an overlay on the game: keep its surrounding
            // area fully transparent while preserving the title and Back button.
            root.setPadding(if (screen == Screen.COORDINATE_MAP) 0 else dp(3),
                if (screen == Screen.COORDINATE_MAP) 0 else dp(3),
                if (screen == Screen.COORDINATE_MAP) 0 else dp(3),
                if (screen == Screen.COORDINATE_MAP) 0 else dp(3))
            root.gravity = Gravity.NO_GRAVITY
            root.background = if (screen == Screen.COORDINATE_MAP) {
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            } else GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(15, 13, 23), Color.rgb(25, 19, 35), Color.rgb(12, 11, 18))
            ).apply { setStroke(dp(1), Color.rgb(75, 54, 98)); cornerRadius = dp(14).toFloat() }
            if (clipboardScreenVisible) {
                renderClipboardPanel(root)
                return@let
            }
            // Ordinary panels use natural top-to-bottom content flow.
            // No weighted spacer is inserted above, between, or below their controls.
            when (screen) {
                Screen.KEYBOARD -> populateKeyboard(root)
                Screen.FORMS_MENU -> showFormsMenu(root)
                Screen.DELIVERY_COMMANDS -> showDeliveryCommands(root)
                Screen.FORM_CONFIRM -> showFormConfirmation(root)
                Screen.ADMIN -> showAdmin(root, Screen.KEYBOARD)
                Screen.ADMIN_COMMANDS -> showAdminCommands(root)
                Screen.MOVEMENT -> showMovement(root)
                Screen.TELEPORTS -> showTeleports(root)
                Screen.UTILITIES -> showUtilities(root)
                Screen.ACTIVITY -> showActivityPanel(root)
                Screen.COMMAND_INPUT -> showCommandInputPanel(root)
                Screen.SPEC_ADMIN -> showAdmin(root, specReturnScreen)
                Screen.TELEPORT -> showObserver(root)
                Screen.SPEC_ID -> showIdPad(
                    root,
                    "Спек · введите ID",
                    if (reportContextActive && (playerId.isNotBlank() || suspectId.isNotBlank())) Screen.REPORT_SPEC_CHOICES else Screen.KEYBOARD
                )
                Screen.SPEC_ACTIVE -> showSpecActive(root)
                Screen.SPEC_WALK -> showSpecWalk(root)
                Screen.REPORT_ID -> showIdPad(root, "Ответ на репорт", Screen.ADMIN)
                Screen.REPORT_ACTIONS -> showReportActions(root)
                Screen.REPORT_EXTRA -> showReportExtra(root)
                Screen.REPORT_SUSPECT_ID -> showIdPad(root, "Следить за нарушителем · ID", Screen.REPORT_ACTIONS)
                Screen.REPORT_SPEC_CHOICES -> showReportSpecChoices(root)
                Screen.NAVIGATOR_GROUPS -> showNavigatorGroups(root)
                Screen.NAVIGATOR_ITEMS -> showNavigatorItems(root)
                Screen.NAVIGATOR_CONFIRM -> showNavigatorConfirm(root)
                Screen.COORDINATE_MAP -> showCoordinateMap(root)
                Screen.COORDINATE_CONFIRM -> showCoordinateConfirm(root)
                Screen.PUNISHMENT_ID -> showIdPad(root, "Наказание игроку", Screen.ADMIN)
                Screen.PUNISHMENT_TYPES -> showPunishmentTypes(root)
                Screen.PUNISHMENT_TEMPLATES -> showPunishmentTemplates(root)
                Screen.QUICK_RESPONSE_ID -> showIdPad(root, "Быстрый ответ · введите ID", Screen.KEYBOARD)
                Screen.QUICK_RESPONSE_TEMPLATES -> showQuickResponseTemplates(root)
            }
            renderedScreen = screen
        }
    }

    private val coordinatePoints = listOf(
        Triple(-2381.92, 2506.64, 42.81), Triple(2711.45, -2684.55, 24.76),
        Triple(2796.01, -2526.60, 21.67), Triple(2799.89, -2320.20, 19.37),
        Triple(2801.30, -2157.08, 19.02), Triple(2719.60, -1508.57, 23.53),
        Triple(2366.81, -1532.23, 23.54), Triple(2306.01, -1764.47, 21.96),
        Triple(2506.04, -778.75, 11.87), Triple(2763.47, -551.49, 23.19),
        Triple(2776.27, -420.69, 23.98), Triple(2917.16, -194.37, 23.59),
        Triple(2921.50, 5.02, 23.18), Triple(2884.25, 387.40, 23.99),
        Triple(2892.32, 624.93, 32.88), Triple(2748.71, 760.20, 30.36),
        Triple(2751.14, 959.34, 25.50), Triple(2685.89, 1167.52, 20.99),
        Triple(2534.86, 1427.85, 11.35), Triple(2690.71, 1657.03, 16.35),
        Triple(2736.81, 1894.48, 16.18), Triple(2743.12, 2110.98, 17.55),
        Triple(2750.98, 2392.17, 15.66), Triple(2711.74, 2602.24, 16.14),
        Triple(2701.72, 2674.65, 16.71), Triple(2574.43, 2899.47, 23.49),
        Triple(2461.60, 2946.86, 23.72), Triple(2304.53, 2966.09, 16.71),
        Triple(2202.84, 2948.52, 11.43), Triple(2058.20, 2948.75, 12.04),
        Triple(1856.93, 2945.37, 11.57), Triple(1704.48, 2944.45, 12.00),
        Triple(1578.15, 2942.60, 12.00), Triple(1428.40, 2942.79, 12.00),
        Triple(1310.06, 2826.73, 12.00), Triple(1114.74, 2740.81, 12.00),
        Triple(1017.14, 2687.66, 12.18), Triple(789.35, 2553.48, 12.18),
        Triple(619.33, 2392.46, 12.19), Triple(534.85, 2257.31, 12.00),
        Triple(444.50, 2075.81, 10.48), Triple(443.19, 1927.40, 8.02),
        Triple(368.22, 1815.29, 12.00), Triple(321.68, 1695.24, 12.15),
        Triple(312.14, 1590.73, 12.00), Triple(302.03, 1505.99, 12.00),
        Triple(272.78, 1118.32, 12.18), Triple(280.09, 955.73, 12.34),
        Triple(237.45, 807.84, 12.00), Triple(141.46, 841.28, 12.15),
        Triple(11.08, 864.26, 12.15), Triple(-162.76, 954.66, 12.15),
        Triple(-310.45, 982.14, 12.15), Triple(-391.05, 995.92, 12.15),
        Triple(-392.96, 1068.31, 12.18), Triple(-398.97, 1186.69, 14.18),
        Triple(-548.95, 1224.53, 20.54), Triple(-768.63, 1475.20, 22.57),
        Triple(-880.08, 1501.25, 26.09), Triple(-1249.29, 1656.68, 35.49),
        Triple(-1277.00, 1827.53, 48.37), Triple(-1133.37, 1908.47, 45.86),
        Triple(-1328.34, 2016.39, 11.01), Triple(-1395.58, 2262.34, 45.85),
        Triple(-1536.08, 2456.55, 42.67), Triple(-1884.28, 2499.68, 45.73),
        Triple(-2125.21, 2507.79, 39.07), Triple(-2277.37, 2511.71, 36.95),
        Triple(-2577.33, 2380.00, 53.20), Triple(-2611.80, 2212.72, 53.20),
        Triple(-2623.93, 1936.45, 53.22), Triple(-2394.37, 1784.05, 53.22),
        Triple(-2522.36, 1664.83, 53.02), Triple(-2305.42, 1627.03, 50.65),
        Triple(-2304.17, 1347.05, 27.13), Triple(-2583.27, 1187.06, 9.89),
        Triple(-2612.60, 1030.05, 9.61), Triple(-2648.74, 611.48, 8.95),
        Triple(-2648.74, 491.78, 9.02), Triple(-2673.75, 295.19, 10.59),
        Triple(-2677.60, 98.11, 10.59), Triple(-2649.94, -79.68, 11.18),
        Triple(-2669.74, -360.19, 21.96), Triple(-2587.51, -620.43, 29.43),
        Triple(-2609.27, -927.87, 29.43), Triple(-2580.87, -1069.87, 27.51),
        Triple(-2659.33, -1338.47, 8.90), Triple(-2519.45, -1553.26, 7.76),
        Triple(-2300.40, -1834.83, 7.82), Triple(-2021.40, -2116.67, 7.66),
        Triple(-1757.24, -2429.55, 12.11), Triple(-1607.21, -2589.61, 9.49),
        Triple(-1451.84, -2678.53, 3.74), Triple(-1254.74, -2712.85, 17.53),
        Triple(-951.31, -2741.15, 31.24), Triple(-593.71, -2577.55, 29.83),
        Triple(245.56, -2538.55, 35.35), Triple(414.35, -2692.70, 33.81),
        Triple(795.23, -2680.48, 38.15), Triple(909.65, -2573.06, 37.94),
        Triple(1633.28, -2668.62, 22.28), Triple(1939.82, -2674.55, 11.24),
        Triple(2304.13, -2674.81, 25.17), Triple(2527.10, -2673.50, 25.09),
        Triple(2253.50, -2172.77, 21.96), Triple(2280.71, -2322.25, 21.97),
        Triple(2578.70, -2344.09, 21.97), Triple(2127.22, -1889.51, 18.81),
        Triple(-664.94, -1954.30, 40.58), Triple(-312.48, -1695.86, 40.91),
        Triple(-1974.06, -1219.60, 49.11), Triple(-2119.23, -382.94, 25.96),
        Triple(-2077.64, -91.78, 25.95), Triple(-2217.73, 208.83, 24.36),
        Triple(-2428.00, 240.83, 16.26), Triple(-1851.41, -57.86, 51.63),
        Triple(-1916.43, 1629.12, 117.28), Triple(-2065.08, 2019.28, 116.52),
        Triple(-1727.46, 2035.65, 117.08), Triple(-2370.56, 2685.69, 37.87),
        Triple(59.03, 1084.19, 12.00), Triple(99.00, 1262.44, 12.00),
        Triple(182.33, 1530.30, 12.00), Triple(285.36, 452.84, 12.22),
        Triple(576.60, 422.42, 11.90), Triple(633.60, 1089.60, 12.00),
        Triple(1488.23, 463.83, 5.20), Triple(945.39, 482.08, 4.75),
        Triple(-141.03, 321.67, 12.10), Triple(32.36, 323.84, 12.09),
        Triple(195.36, 323.75, 12.09), Triple(92.87, 43.36, 10.21),
        Triple(94.28, -562.86, 8.90), Triple(1958.62, -287.10, 2.83),
        Triple(839.44, -397.65, 9.29), Triple(877.29, -838.97, 38.94),
        Triple(2327.77, 1228.81, 19.82), Triple(2369.84, 1911.15, 15.74),
        Triple(1959.01, 1931.46, 15.47), Triple(1754.92, 2494.02, 15.44),
        Triple(-1730.64, -2720.86, 5.31), Triple(-2620.72, -2656.11, 11.40),
        Triple(-1185.29, 884.76, 52.05), Triple(-1048.95, 1349.96, 31.43),
        Triple(-925.60, 1965.96, 45.30), Triple(-90.13, 2613.00, 12.76),
        Triple(951.85, -1412.91, 40.73), Triple(361.46, -1235.66, 40.72),
        Triple(2086.75, -839.19, 15.59), Triple(187.91, 1722.43, 12.00),
        Triple(-890.26, -709.98, 55.15)
    )
    private fun showCoordinateMap(root: LinearLayout) {
        val mapTitle = TextView(this).apply {
            text = "Выберите одну из точек"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(255, 211, 112))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        root.addView(mapTitle, LinearLayout.LayoutParams(-1, dp(28)))
        val mapView = object : View(this) {
            init { setBackgroundColor(Color.TRANSPARENT); clipToOutline = false }
            private val bitmap = android.graphics.BitmapFactory.decodeStream(assets.open("ksg_winter_map.webp"))
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
            private val markerPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(205, 35, 48); style = android.graphics.Paint.Style.FILL
            }
            private val textPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setShadowLayer(2f, 0f, 1f, Color.BLACK)
            }
            private var zoom = 1f
            private var offsetX = 0f
            private var offsetY = 0f
            private var initialized = false
            private var lastX = 0f
            private var lastY = 0f
            private var downX = 0f
            private var downY = 0f
            private var moving = false

            private fun fitScale(): Float = minOf(width / bitmap.width.toFloat(), height / bitmap.height.toFloat())
            private fun totalScale() = fitScale() * zoom
            private fun clampOffsets() {
                val w = bitmap.width * totalScale()
                val h = bitmap.height * totalScale()
                offsetX = if (w <= width) (width - w) / 2f else offsetX.coerceIn(width - w, 0f)
                offsetY = if (h <= height) (height - h) / 2f else offsetY.coerceIn(height - h, 0f)
            }
            private val detector = android.view.ScaleGestureDetector(this@GKeyboardService,
                object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                        val oldScale = totalScale()
                        val mapX = (d.focusX - offsetX) / oldScale
                        val mapY = (d.focusY - offsetY) / oldScale
                        zoom = (zoom * d.scaleFactor).coerceIn(1f, 6f)
                        val newScale = totalScale()
                        offsetX = d.focusX - mapX * newScale
                        offsetY = d.focusY - mapY * newScale
                        clampOffsets()
                        invalidate()
                        return true
                    }
                })

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                initialized = false
            }
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                if (!initialized && width > 0 && height > 0) {
                    zoom = 1f
                    val s = fitScale()
                    offsetX = (width - bitmap.width * s) / 2f
                    offsetY = (height - bitmap.height * s) / 2f
                    initialized = true
                }
                clampOffsets()
                canvas.save()
                canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())
                canvas.translate(offsetX, offsetY)
                canvas.scale(totalScale(), totalScale())
                canvas.drawBitmap(bitmap, 0f, 0f, paint)
                // The numbered red markers are already printed on the source map.
                // Do not draw a second set over them; their native size stays readable when zoomed.
                canvas.restore()
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                detector.onTouchEvent(e)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastX = e.x; lastY = e.y; downX = e.x; downY = e.y; moving = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!detector.isInProgress) {
                            val dx = e.x - lastX; val dy = e.y - lastY
                            if (kotlin.math.abs(e.x - downX) + kotlin.math.abs(e.y - downY) > dp(8)) moving = true
                            if (moving) {
                                offsetX += dx; offsetY += dy
                                clampOffsets()
                                invalidate()
                            }
                            lastX = e.x; lastY = e.y
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moving && !detector.isInProgress) {
                            val s = totalScale()
                            val ix = (e.x - offsetX) / s
                            val iy = (e.y - offsetY) / s
                            // Hitboxes are positioned from the in-game grid, not image recognition.
                            // The center of each invisible 2.2%-diameter circle is the mapped XYZ.
                            val hitRadius = bitmap.width * 0.011f
                            val hit = coordinatePoints.indexOfFirst { point ->
                                val centerX = ((point.first + 3000.0) / 6000.0 * bitmap.width).toFloat()
                                val centerY = ((3000.0 - point.second) / 6000.0 * bitmap.height).toFloat()
                                kotlin.math.hypot((ix - centerX).toDouble(), (iy - centerY).toDouble()) <= hitRadius
                            }
                            if (hit >= 0) { selectedCoordinateIndex = hit; screen = Screen.COORDINATE_CONFIRM; refreshKeyboard() }
                        }
                        performClick()
                        return true
                    }
                }
                return true
            }
            override fun performClick(): Boolean { super.performClick(); return true }
        }
        root.addView(mapView, LinearLayout.LayoutParams(-1, 0, 1f))
        addAction(root, "← Назад") { screen = Screen.ADMIN_COMMANDS; refreshKeyboard() }
    }

    private fun showCoordinateConfirm(root: LinearLayout) {
        val p = coordinatePoints.getOrNull(selectedCoordinateIndex) ?: run { screen=Screen.COORDINATE_MAP; refreshKeyboard(); return }
        addHeading(root, "Хьюстон на связи!")
        addHeading(root, "Точка №${selectedCoordinateIndex + 1}")
        addAction(root, "Полетели", success = true) {
            val id = coordinatePlayerId
            val vehicleId = coordinateVehicleId
            screen = Screen.KEYBOARD
            refreshKeyboard()
            sendCommand("/getplayerpos $id ${p.first} ${p.second} ${p.third}")
            if (vehicleId.isNotBlank()) {
                getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).edit()
                    .putString("coordinate_pending_getcarpos", "/getcarpos $vehicleId ${p.first} ${p.second} ${p.third}")
                    .apply()
            }
        }
        addAction(root, "У нас проблемы!", danger = true) { screen=Screen.COORDINATE_MAP; refreshKeyboard() }
    }

    private fun observerButtonLabel(): String {
        val count = try {
            org.json.JSONArray(observerPrefs.getString("captured_player_lines", "[]") ?: "[]").length()
        } catch (_: Exception) { 0 }
        return if (count > 0) "Наблюдатель · $count" else "Наблюдатель"
    }

    private fun updateObserverButtonCount() {
        val button = observerButton ?: return
        val label = observerButtonLabel()
        if (button.text.toString() != label) {
            button.text = label
            button.contentDescription = label
        }
    }

    private fun buildKeyboard(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(15, 13, 23), Color.rgb(25, 19, 35), Color.rgb(12, 11, 18))
            ).apply { setStroke(dp(1), Color.rgb(75, 54, 98)); cornerRadius = dp(14).toFloat() }
        }
        keyboardRoot = root
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            if (screen == Screen.KEYBOARD && bottom > top) {
                val measured = bottom - top
                // Capture the natural keyboard height once, while it is first laid out.
                // Later layout changes may include the suggestions expansion and must not
                // become a new baseline (otherwise each layout switch shifts the IME upward).
                if (keyboardBaseHeightPx <= 0 && suggestionsRow?.visibility != View.VISIBLE) {
                    keyboardBaseHeightPx = measured
                }
                if (keyboardBaseHeightPx > 0) lastKeyboardHeightPx = keyboardBaseHeightPx
                else lastKeyboardHeightPx = measured
            }
        }
        refreshKeyboard()
        return root
    }

    private fun isObserverAccessibilityEnabled(): Boolean {
        val enabled = android.provider.Settings.Secure.getString(
            contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val expected = "$packageName/.ReportChatAccessibilityService"
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) ||
            it.contains("ReportChatAccessibilityService", ignoreCase = true) }
    }


    private fun sendDeliveryCommand(command: String): Boolean {
        val connection = currentInputConnection ?: return false
        val before = connection.getTextBeforeCursor(4096, 0)?.length ?: 0
        val after = connection.getTextAfterCursor(4096, 0)?.length ?: 0
        connection.beginBatchEdit()
        try {
            connection.deleteSurroundingText(before, after)
            connection.commitText(command, 1)
        } finally { connection.endBatchEdit() }
        return pressEnter()
    }

    private fun showDeliveryCommands(root: LinearLayout) {
        addHeading(root, "Команды для выдачи")
        val commands = DeliveryCommandStorage.load(this)
        if (commands.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Список команд пуст. Добавьте команды в Наказания → Команды для выдачи."
                gravity = Gravity.CENTER; setTextColor(Color.LTGRAY); textSize = 13f
                setPadding(dp(8), dp(14), dp(8), dp(14))
            }
            root.addView(empty, LinearLayout.LayoutParams(-1, dp(70)))
        }
        val scroll = android.widget.ScrollView(this).apply { isFillViewport = false; overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(2), dp(2), dp(4)) }
        commands.forEach { raw ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(7), dp(8), dp(7))
                background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(Color.rgb(34, 27, 43)); setStroke(dp(1), Color.rgb(118, 83, 145)) }
            }
            card.addView(TextView(this).apply {
                text = raw; textSize = 12f; setTextColor(Color.WHITE)
                setPadding(dp(2), dp(2), dp(2), dp(7))
            })
            if (raw !in deliveryIssued) {
                card.addView(actionTile("Выдать", azure = false) {
                    if (sendDeliveryCommand(raw)) {
                        deliveryIssued.add(raw)
                        refreshKeyboard()
                    } else android.widget.Toast.makeText(this, "Не удалось отправить команду", android.widget.Toast.LENGTH_SHORT).show()
                }, LinearLayout.LayoutParams(-1, dp(36)))
            } else {
                val actions = horizontal()
                actions.addView(actionTile("Найди", action = {
                    val parts = raw.trim().split(Regex("\\s+"))
                    val nick = parts.getOrNull(1).orEmpty()
                    if (nick.isBlank()) {
                        android.widget.Toast.makeText(this, "Не удалось определить никнейм", android.widget.Toast.LENGTH_SHORT).show()
                        return@actionTile
                    }
                    if (!sendDeliveryCommand("/id $nick")) {
                        android.widget.Toast.makeText(this, "Не удалось отправить поиск", android.widget.Toast.LENGTH_SHORT).show()
                        return@actionTile
                    }
                    val idInput = android.widget.EditText(this).apply {
                        hint = "ID игрока"; inputType = android.text.InputType.TYPE_CLASS_NUMBER
                        setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(Color.LTGRAY)
                    }
                    val dialog = AlertDialog.Builder(this)
                        .setTitle("ID игрока · $nick")
                        .setView(idInput)
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Подтвердить", null)
                        .create()
                    dialog.setOnShowListener {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            val id = idInput.text.toString().trim()
                            if (id.isBlank()) { idInput.error = "Введите ID"; return@setOnClickListener }
                            val tokens = raw.trim().split(Regex("\\s+"), limit = 2)
                            val command = tokens[0].removePrefix("/off").let { if (tokens[0] == "/unban") "/unban" else "/$it" }
                            val tail = tokens.getOrNull(1).orEmpty()
                            val rest = tail.substringAfter(' ', "")
                            val finalCommand = if (rest.isBlank()) "$command $id" else "$command $id $rest"
                            dialog.dismiss()
                            if (!sendDeliveryCommand(finalCommand)) android.widget.Toast.makeText(this, "Не удалось отправить итоговую команду", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    dialog.show()
                }), weightedParams(1f, 36))
                actions.addView(actionTile("Удачно", success = true) {
                    val latest = DeliveryCommandStorage.load(this)
                    val index = latest.indexOf(raw)
                    if (index >= 0) latest.removeAt(index)
                    DeliveryCommandStorage.saveRaw(this, latest.joinToString("\n"))
                    deliveryIssued.remove(raw)
                    screen = Screen.DELIVERY_COMMANDS
                    refreshKeyboard()
                }, weightedParams(1f, 36))
                card.addView(actions)
            }
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, minOf(dp(190), (resources.displayMetrics.heightPixels * 0.32f).toInt())))
        addAction(root, "Назад") { deliveryIssued.clear(); screen = Screen.KEYBOARD; refreshKeyboard() }
    }

    private fun showFormsMenu(root: LinearLayout) {
        val prefs = getSharedPreferences("ksg_observer", MODE_PRIVATE)
        prefs.edit().putBoolean("forms_unread", false).apply()
        addHeading(root, "Формы")
        val settings = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val source = try { JSONArray(prefs.getString("captured_forms", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val active = mutableListOf<JSONObject>()
        for (i in 0 until source.length()) {
            val item = source.optJSONObject(i) ?: continue
            if (item.optLong("expires_at", 0L) > now) active.add(item)
        }
        if (active.size != source.length()) {
            val cleaned = JSONArray()
            active.forEach { cleaned.put(it) }
            prefs.edit().putString("captured_forms", cleaned.toString()).apply()
        }
        // Keep the exact queue snapshot used for this render. The preference
        // listener refreshes this panel only when a later capture changes it.
        formsRenderedRaw = prefs.getString("captured_forms", "[]") ?: "[]"
        val level = currentAdminLevel()
        val allowed = active.filter { item ->
            val token = item.optString("command").trim().substringBefore(' ').lowercase(java.util.Locale.ROOT)
            val raw = settings.getString("admin_commands", "[]") ?: "[]"
            val minimum = try {
                val commands = JSONArray(raw)
                var found: Int? = null
                for (i in 0 until commands.length()) {
                    val entry = commands.optJSONObject(i) ?: continue
                    if (entry.optString("command").equals(token, true)) { found = entry.optInt("level", 0); break }
                }
                found
            } catch (_: Exception) { null }
            minimum != null && minimum > 0 && level >= minimum
        }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(3), dp(2), dp(3)) }
        if (allowed.isEmpty()) {
            val empty = TextView(this).apply {
                text = if (active.isEmpty()) "Ожидающих форм нет" else "Нет форм, доступных по вашему уровню"
                gravity = Gravity.CENTER; setTextColor(Color.LTGRAY); textSize = 13f
                setPadding(dp(8), dp(18), dp(8), dp(18))
            }
            content.addView(empty, LinearLayout.LayoutParams(-1, dp(70)))
        }
        allowed.forEach { item ->
            val nick = item.optString("nick")
            val command = item.optString("command")
            val token = command.trim().substringBefore(' ').lowercase(java.util.Locale.ROOT)
            val punishment = token in setOf("/mute", "/jail", "/warn", "/ban", "/kick", "/rmute")
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; minimumHeight = dp(104)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat(); setColor(Color.rgb(34, 27, 43))
                    setStroke(dp(1), Color.rgb(118, 83, 145))
                }
            }
            val details = TextView(this).apply {
                text = "${item.optString("time")} · ${nick}[${item.optString("author_id")}]\n$command"
                setTextColor(Color.WHITE); textSize = 12f
            }
            card.addView(details, LinearLayout.LayoutParams(-1, 0, 1f))
            val actions = horizontal()
            actions.addView(actionTile("Принять", true) {
                val nameParts = nick.split('_', limit = 2)
                val attribution = if (nameParts.size == 2 && nameParts[0].isNotBlank() && nameParts[1].isNotBlank())
                    "${nameParts[0].take(1)}.${nameParts[1]}." else ""
                if (punishment && attribution.isBlank()) {
                    android.widget.Toast.makeText(this, "Не удалось определить автора формы", android.widget.Toast.LENGTH_SHORT).show()
                    return@actionTile
                }
                val outgoing = if (punishment) "$command | $attribution" else command
                screen = Screen.KEYBOARD
                refreshKeyboard()
                val sent = sendCommandResult(outgoing)
                if (!sent) {
                    android.widget.Toast.makeText(this, "Команда не отправлена — форма оставлена в очереди", android.widget.Toast.LENGTH_SHORT).show()
                    screen = Screen.FORMS_MENU
                    refreshKeyboard()
                    return@actionTile
                }
                // Mark this exact visible chat form as handled. The Accessibility
                // scanner must not recreate it while its original chat line remains visible.
                val handled = prefs.getStringSet("handled_admin_form_fingerprints", emptySet())?.toMutableSet() ?: mutableSetOf()
                handled.add(item.optString("fingerprint"))
                prefs.edit().putStringSet("handled_admin_form_fingerprints", handled).apply()

                // Remove only the accepted card, from the latest queue snapshot.
                // If sending failed, it remains available for another attempt.
                val latest = try { JSONArray(prefs.getString("captured_forms", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
                val remaining = JSONArray()
                for (i in 0 until latest.length()) {
                    val entry = latest.optJSONObject(i) ?: continue
                    if (entry.optString("fingerprint") != item.optString("fingerprint")) remaining.put(entry)
                }
                prefs.edit().putString("captured_forms", remaining.toString()).apply()
                if (punishment) prefs.edit().putString("pending_form_confirmation", nick).apply()
            }, weightedParams(1f, 34))
            actions.addView(actionTile("Отказаться") {
                val remaining = JSONArray()
                for (i in 0 until source.length()) {
                    val entry = source.optJSONObject(i) ?: continue
                    if (entry.optString("fingerprint") != item.optString("fingerprint")) remaining.put(entry)
                }
                prefs.edit().putString("captured_forms", remaining.toString()).apply()
                refreshKeyboard()
            }, weightedParams(1f, 34))
            card.addView(actions, LinearLayout.LayoutParams(-1, dp(36)))
            content.addView(card, LinearLayout.LayoutParams(-1, dp(104)).apply { setMargins(0, 0, 0, dp(6)) })
        }
        scroll.addView(content, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, dp(165)))
        addAction(root, "← Назад") { screen = Screen.KEYBOARD; refreshKeyboard() }
    }

    private fun showFormConfirmation(root: LinearLayout) {
        addHeading(root, "Подтверждение формы")
        val author = pendingFormAuthor
        val feminine = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getString("admin_gender", "М") == "Ж"
        val command = "/a ${if (feminine) "Приняла" else "Принял"} форму от: $author"
        val note = TextView(this).apply {
            text = "Подтвердить принятие формы от $author?"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        root.addView(note, LinearLayout.LayoutParams(-1, dp(105)))
        addAction(root, "Подтвердить", true) {
            if (pendingFormAuthor == author) {
                getSharedPreferences("ksg_observer", MODE_PRIVATE).edit().remove("pending_form_confirmation").apply()
                pendingFormAuthor = ""
                screen = Screen.KEYBOARD
                refreshKeyboard()
                sendCommand(command)
            }
        }
        addAction(root, "Закрыть") {
            getSharedPreferences("ksg_observer", MODE_PRIVATE).edit().remove("pending_form_confirmation").apply()
            pendingFormAuthor = ""
            screen = Screen.KEYBOARD
            refreshKeyboard()
        }
    }

    private fun populateKeyboard(root: LinearLayout) {
        if (pendingSpecGotoId.isNotBlank()) {
            val pendingId = pendingSpecGotoId
            // A dedicated compact panel: only these two vertically stacked actions
            // are shown while the player target is waiting for confirmation.
            val pendingPanel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(5), dp(5), dp(5), dp(5))
                background = GradientDrawable().apply {
                    cornerRadius = dp(11).toFloat()
                    setColor(Color.rgb(25, 19, 35))
                    setStroke(dp(1), Color.rgb(139, 92, 190))
                }
            }
            pendingPanel.addView(actionTile("К игроку", true) {
                if (pendingSpecGotoId == pendingId) {
                    sendCommand("/goto $pendingId")
                    pendingSpecGotoId = ""
                    activeSpecId = ""
                    screen = Screen.KEYBOARD
                    refreshKeyboard()
                }
            }, LinearLayout.LayoutParams(-1, dp(42)).apply { setMargins(0, 0, 0, dp(5)) })
            pendingPanel.addView(actionTile("Вернуться к клавиатуре") {
                pendingSpecGotoId = ""
                activeSpecId = ""
                screen = Screen.KEYBOARD
                refreshKeyboard()
            }, LinearLayout.LayoutParams(-1, dp(42)))
            root.addView(pendingPanel, LinearLayout.LayoutParams(-1, -2))
            return
        }
        if (specReturnAvailable && returnToSpecId.isNotBlank()) {
            val specBar = horizontal()
            specBar.addView(actionTile("Вернуться в слежку", true) {
                activeSpecId = returnToSpecId
                sendCommand("/sp $returnToSpecId")
                screen = Screen.SPEC_ACTIVE
                refreshKeyboard()
            }, weightedParams(2f, 34))
            // While returning from an active spec, keep only the return-to-spec action.
            root.addView(specBar)
        }
        val categories = horizontal()
        categories.addView(iconActionTile("Админ", R.drawable.ic_admin) { screen = Screen.ADMIN; refreshKeyboard() }, weightedParams(1f, 31))
        categories.addView(iconActionTile("Ответы", R.drawable.ic_responses) { quickResponseFromObserverReport = false; playerId = ""; screen = Screen.QUICK_RESPONSE_ID; refreshKeyboard() }, weightedParams(1f, 31))
        val observerTile = iconActionTile(observerButtonLabel(), R.drawable.ic_observer) {
            screen = Screen.TELEPORT
            refreshKeyboard()
        }
        observerButton = observerTile
        categories.addView(observerTile, weightedParams(1f, 31))
        categories.addView(iconActionTile("Спек", R.drawable.ic_spec, true) {
            specReturnAvailable = false
            returnToSpecId = ""
            playerId = ""
            screen = Screen.SPEC_ID
            refreshKeyboard()
        }, weightedParams(1f, 31))
        val formsPrefs = getSharedPreferences("ksg_observer", MODE_PRIVATE)
        val formCount = try {
            val forms = JSONArray(formsPrefs.getString("captured_forms", "[]") ?: "[]")
            var count = 0
            for (i in 0 until forms.length()) if ((forms.optJSONObject(i)?.optLong("expires_at") ?: 0L) > System.currentTimeMillis()) count++
            count
        } catch (_: Exception) { 0 }
        val formsUnread = formsPrefs.getBoolean("forms_unread", formCount > 0)
        val formsTile = iconActionTile(if (formCount > 0) "Формы · $formCount" else "Формы", R.drawable.ic_responses) {
            formsPrefs.edit().putBoolean("forms_unread", false).apply()
            screen = Screen.FORMS_MENU
            refreshKeyboard()
        }
        formsTile.setTextColor(if (formsUnread && formCount > 0) Color.rgb(255, 207, 105) else Color.WHITE)
        formsTile.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            setColor(if (formsUnread && formCount > 0) Color.rgb(74, 35, 29) else Color.rgb(43, 36, 52))
            setStroke(dp(1), if (formsUnread && formCount > 0) Color.rgb(205, 91, 55) else Color.rgb(85, 72, 98))
        }
        categories.addView(formsTile, weightedParams(1f, 31))
        val antiMpPrefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        lateinit var antiMpButton: Button
        fun updateAntiMpButton() {
            val enabled = antiMpPrefs.getBoolean("anti_mp_enabled", false)
            antiMpButton.text = "МП"
            antiMpButton.contentDescription = if (enabled) "Анти-МП включён" else "Анти-МП выключен"
            antiMpButton.setTextColor(if (enabled) Color.rgb(145, 225, 160) else Color.rgb(190, 180, 195))
            antiMpButton.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(if (enabled) Color.rgb(25, 55, 37) else Color.rgb(43, 36, 52))
                setStroke(dp(1), if (enabled) Color.rgb(75, 165, 100) else Color.rgb(85, 72, 98))
            }
        }
        antiMpButton = keyButton("МП") {
            val enabled = antiMpPrefs.getBoolean("anti_mp_enabled", false)
            antiMpPrefs.edit()
                .putLong("anti_mp_enabled_since", if (!enabled) System.currentTimeMillis() else 0L)
                .putBoolean("anti_mp_enabled", !enabled)
                .apply()
            updateAntiMpButton()
        }.apply { textSize = 16f }
        updateAntiMpButton()
        categories.addView(antiMpButton, weightedParams(0.48f, 34))
        lateinit var chatModeButton: Button
        chatModeButton = keyButton("◈") { showChatModeMenu(chatModeButton) }.apply {
            textSize = 22f
            setTextColor(Color.rgb(255, 211, 105))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(Color.rgb(55, 39, 18))
                setStroke(dp(1), Color.rgb(215, 157, 48))
            }
        }
        modeIndicatorButton = chatModeButton
        updateModeIndicator()
        categories.addView(chatModeButton, weightedParams(0.48f, 34))
        root.addView(categories)
        addAction(root, "Команды для выдачи") { screen = Screen.DELIVERY_COMMANDS; refreshKeyboard() }
        characterButtons.clear()
        suggestionsRow = null
        addT9Suggestions(root)
        if (symbols) {
            addSymbolsAndNumbers(root)
        } else {
            val rows = if (english) listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
                else listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")
            rows.forEachIndexed { index, value ->
                addCharacterRow(root, value, includeBackspace = index == rows.lastIndex)
            }
        }
        val bottom = horizontal()
        bottom.addView(keyButton(if (symbols) "ABC" else "?123") { symbols = !symbols; refreshKeyboard() }, weightedParams(1.2f))
        bottom.addView(keyButton(if (english) "EN" else "RU") { english = !english; symbols = false; refreshKeyboard() }, weightedParams(1.0f))
        bottom.addView(keyButton("▤") { showClipboardPopup() }.apply { contentDescription = "Буфер обмена"; setTextColor(Color.rgb(210, 166, 255)) }, weightedParams(0.8f))
        bottom.addView(keyButton(if (capsLocked) "⇧●" else if (shiftOnce) "⇧↑" else "⇧") {
            val now = SystemClock.uptimeMillis()
            if (capsLocked) {
                capsLocked = false
                shiftOnce = false
            } else if (shiftOnce && now - lastShiftTap <= 350L) {
                capsLocked = true
                shiftOnce = false
            } else if (shiftOnce && now - lastShiftTap <= 350L) {
                capsLocked = true
                shiftOnce = false
            } else if (shiftOnce) {
                shiftOnce = false
            } else {
                shiftOnce = true
            }
            lastShiftTap = now
            refreshKeyboard()
        }, weightedParams(0.9f))
        bottom.addView(keyButton(",") { commitKeyboardText(",") }, weightedParams(0.65f))
        bottom.addView(spaceButton(if (english) "English" else "Русский") {
            val word = currentWord()
            val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
            if (word.isNotEmpty() && prefs.getBoolean("t9_enabled", false) &&
                prefs.getBoolean("t9_autocorrect", false)) {
                val candidate = suggestionsFor(word).firstOrNull()
                if (candidate != null && !candidate.equals(word, ignoreCase = true)) {
                    currentInputConnection?.deleteSurroundingText(word.length, 0)
                    currentInputConnection?.commitText(candidate, 1)
                }
            }
            currentInputConnection?.commitText(" ", 1)
            updateT9Suggestions()
        }, weightedParams(3.2f))
        bottom.addView(keyButton(".") { commitKeyboardText(".") }, weightedParams(0.65f))
        bottom.addView(enterButton(), weightedParams(1f))
        root.addView(bottom)
    }

    private fun showAdmin(root: LinearLayout, back: Screen) {
        // The shared panel layout already anchors this content group.
        addHeading(root, "Админ")
        val adminTiles = listOf(
            Triple("Команды", R.drawable.ic_commands) { screen = Screen.ADMIN_COMMANDS; refreshKeyboard() },
            Triple("Ответ на репорт", R.drawable.ic_report) { playerId = ""; suspectId = ""; reportContextActive = false; screen = Screen.REPORT_ID; refreshKeyboard() },
            Triple("Наказание игроку", R.drawable.ic_punishment) { playerId = ""; screen = Screen.PUNISHMENT_ID; refreshKeyboard() },
            Triple("Перемещения", R.drawable.ic_movement) { screen = Screen.MOVEMENT; refreshKeyboard() },
            Triple("Телепорты", R.drawable.ic_teleports) { screen = Screen.TELEPORTS; refreshKeyboard() },
            Triple("Утилиты", R.drawable.ic_utilities) { screen = Screen.UTILITIES; refreshKeyboard() }
        )
        adminTiles.chunked(2).forEach { group ->
            val row = horizontal()
            group.forEach { (label, icon, action) ->
                row.addView(iconActionTile(label, icon, action = action), weightedParams(1f, 40))
            }
            if (group.size == 1) row.addView(View(this), weightedParams(1f, 40))
            root.addView(row)
        }
        if (back == Screen.KEYBOARD) addBack(root, back)
        else addAction(root, "Вернуться к репорту") { screen = back; refreshKeyboard() }
    }

    private fun showMovement(root: LinearLayout) {
        addHeading(root, "Перемещения")
        val items = listOf(
            Triple("АЗ", "/az") { sendMovementCommand("/az") },
            Triple("Поставить маркер", "/mark") { sendMovementCommand("/mark") },
            Triple("Переместиться к маркеру", "/gotomark") { sendMovementCommand("/gotomark") },
            Triple("Заспавниться", "/spawn") {
                beginCommandInput("Заспавниться", "ID игрока", true,
                    validate = { value -> if (value.toIntOrNull() != null) null else "Введите корректный ID игрока" },
                    backScreen = Screen.MOVEMENT
                ) { value ->
                    sendCommand("/spawn $value")
                    screen = Screen.KEYBOARD
                    refreshKeyboard()
                }
            }
        )
        items.chunked(2).forEach { group ->
            val row = horizontal()
            group.forEach { (label, command, action) ->
                val icon = when (label) {
                    "АЗ" -> 25
                    "Поставить маркер" -> 26
                    "Переместиться к маркеру" -> 27
                    else -> 28
                }
                row.addView(commandTile(label, icon, command, action), weightedParams(1f, 40))
            }
            if (group.size == 1) row.addView(View(this), weightedParams(1f, 40))
            root.addView(row)
        }
        addAction(root, "⌨ Вернуться к клавиатуре") { screen = Screen.KEYBOARD; refreshKeyboard() }
    }

    private fun showObserver(root: LinearLayout) {
        // The feed is the only content in Observer; its cards scroll independently
        // from the keyboard and retain the user's current scroll position on refresh.
        root.background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        val feed = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        observerTextView = feed
        val feedScroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(2))
            addView(feed, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(feedScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        addAction(root, "⌨ Вернуться к клавиатуре") {
            observerTextView = null
            screen = Screen.KEYBOARD
            refreshKeyboard()
        }
        renderObserverEntries()
    }

    private fun renderObserverEntries() {
        val target = observerTextView ?: return
        val raw = getSharedPreferences("ksg_observer", MODE_PRIVATE)
            .getString("captured_player_lines", "[]") ?: "[]"
        // Ignore duplicate preference notifications instead of rebuilding identical cards.
        if (observerRenderedTarget === target && observerRenderedRaw == raw) return
        val oldScroll = (target.parent as? android.widget.ScrollView)?.scrollY ?: 0
        val entries = try { org.json.JSONArray(raw) } catch (_: Exception) { org.json.JSONArray() }
        target.removeAllViews()
        observerRenderedTarget = target
        observerRenderedRaw = raw
        val headingRow = horizontal().apply { gravity = Gravity.CENTER_VERTICAL }
        val heading = TextView(this).apply {
            text = "Наблюдатель  ·  Репорты: ${entries.length()}"
            textSize = 16f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(Color.WHITE)
            setPadding(dp(2), dp(3), dp(2), dp(9))
        }
        headingRow.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val clearButton = TextView(this).apply {
            text = "🗑"
            textSize = 19f
            gravity = Gravity.CENTER
            contentDescription = "Очистить все карточки репортов: нажать дважды"
            setPadding(dp(10), dp(2), dp(6), dp(8))
            setOnClickListener {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - observerClearFirstTapAt in 1L..2000L) {
                    observerClearFirstTapAt = 0L
                    getSharedPreferences("ksg_observer", MODE_PRIVATE)
                        .edit().putString("captured_player_lines", "[]").apply()
                    android.widget.Toast.makeText(this@GKeyboardService,
                        "Все карточки Наблюдателя очищены", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    observerClearFirstTapAt = now
                    android.widget.Toast.makeText(this@GKeyboardService,
                        "Нажми ещё раз, чтобы очистить все карточки", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        headingRow.addView(clearButton, LinearLayout.LayoutParams(dp(42), dp(38)))
        target.addView(headingRow, LinearLayout.LayoutParams(-1, -2))

        if (entries.length() == 0) {
            val enabled = isObserverAccessibilityEnabled()
            val empty = TextView(this).apply {
                text = if (enabled) "Ожидание новых репортов…" else
                    "Считывание чата выключено. Включи службу KSG в настройках специальных возможностей."
                textSize = 13f
                setTextColor(Color.rgb(220, 211, 232))
                setPadding(dp(3), dp(8), dp(3), dp(8))
            }
            target.addView(empty, LinearLayout.LayoutParams(-1, -2))
            return
        }

        // Stored order is arrival order: oldest first, every new report is appended below.
        for (i in 0 until entries.length()) {
            val item = entries.optJSONObject(i) ?: continue
            val time = item.optString("time").trim().ifEmpty { "--:--" }
            val nick = item.optString("nick").trim()
            val authorId = item.optString("player_id").trim()
            val message = item.optString("message").trim()
            val reportCount = item.optInt("report_count", 0)
            // The suspect ID is extracted only from the report body, never from the sender header.
            // First numeric sequence anywhere in the report text is treated as the suspect ID.
            val suspectId = Regex("""(\d{1,6})""").find(message)?.groupValues?.getOrNull(1).orEmpty()

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(9))
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.rgb(39, 29, 53), Color.rgb(22, 17, 32))
                ).apply {
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(1), Color.rgb(132, 78, 174))
                }
                elevation = dp(2).toFloat()
            }

            val topLine = horizontal().apply { gravity = Gravity.CENTER_VERTICAL }
            val timeLabel = TextView(this).apply {
                text = "◷  $time"
                textSize = 13f
                setTextColor(Color.rgb(221, 190, 255))
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }
            topLine.addView(timeLabel, LinearLayout.LayoutParams(0, -2, 1f))
            val countLabel = observerInfoPill("РЕПОРТ · $reportCount", Color.rgb(255, 218, 137),
                Color.rgb(67, 49, 28), Color.rgb(157, 117, 55))
            topLine.addView(countLabel)
            card.addView(topLine)

            val identityRow = horizontal().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(3))
            }
            val identity = android.text.SpannableStringBuilder()
            val nickStart = identity.length
            identity.append(nick)
            identity.setSpan(android.text.style.ForegroundColorSpan(Color.rgb(255, 164, 91)),
                nickStart, identity.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            identity.append("  [ID: ").append(authorId).append("]")
            identityRow.addView(TextView(this).apply {
                text = identity
                textSize = 14f
                setTextColor(Color.rgb(218, 211, 230))
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (suspectId.isNotBlank()) {
                val suspectPill = observerInfoPill("Подозреваемый: ID $suspectId",
                    Color.rgb(255, 211, 105), Color.rgb(62, 35, 77), Color.rgb(151, 69, 190)).apply {
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Ответить и выбрать, за кем следить: подозреваемый ID $suspectId"
                    setOnClickListener {
                        if (authorId.isBlank()) {
                            showObserverActionPending("Не удалось ответить: отсутствует ID отправителя")
                        } else {
                            // Keep the sender and suspect IDs separate for /ans and the shared /sp choice panel.
                            playerId = authorId
                            this@GKeyboardService.suspectId = suspectId
                            activeSpecId = ""
                            activeSpecIsSender = true
                            reportContextActive = true
                            reportReturnScreen = Screen.TELEPORT
                            sendCommand("/ans $authorId Доброго времени суток. Вы указали игрока с ID: $suspectId. Наблюдаю за ним.")
                            removeObserverEntry(time, nick, authorId, message)
                            screen = Screen.REPORT_SPEC_CHOICES
                            refreshKeyboard()
                        }
                    }
                }
                identityRow.addView(suspectPill)
            }
            card.addView(identityRow)

            card.addView(TextView(this).apply {
                text = message
                textSize = 14f
                setTextColor(Color.WHITE)
                setLineSpacing(dp(1).toFloat(), 1f)
                setPadding(0, dp(3), 0, dp(8))
            }, LinearLayout.LayoutParams(-1, -2))

            // Actions are scoped to this card. Actions whose command semantics have
            // not yet been specified are visibly present but do not send anything.
            val firstActions = horizontal()
            firstActions.addView(observerActionButton("Принять", "accept") {
                if (authorId.isNotBlank()) {
                    // Accept only answers the report. Starting /sp is a separate,
                    // explicit action on the "Следить за отправителем" tile.
                    playerId = authorId
                    activeSpecId = ""
                    activeSpecIsSender = true
                    this@GKeyboardService.suspectId = ""
                    reportContextActive = true
                    reportReturnScreen = Screen.REPORT_EXTRA
                    sendCommand("/ans $authorId Доброго времени суток. Наблюдаю за Вами.")
                    removeObserverEntry(time, nick, authorId, message)
                    screen = Screen.REPORT_EXTRA
                    refreshKeyboard()
                } else {
                    showObserverActionPending("Не удалось принять репорт: отсутствует ID отправителя")
                }
            }, weightedParams(1f, 36))
            firstActions.addView(observerActionButton("Отказаться", "decline") {
                // Declining affects only this report: remove it without sending a reply.
                removeObserverEntry(time, nick, authorId, message)
                refreshKeyboard()
            }, weightedParams(1f, 36))
            firstActions.addView(observerActionButton("Ответы", "normal") {
                playerId = authorId
                quickResponseFromObserverReport = true
                quickResponseReportTime = time
                quickResponseReportNick = nick
                quickResponseReportAuthorId = authorId
                quickResponseReportMessage = message
                screen = Screen.QUICK_RESPONSE_TEMPLATES
                refreshKeyboard()
            }, weightedParams(1f, 36))
            card.addView(firstActions)

            val secondActions = horizontal()
            secondActions.addView(observerActionButton("Мой ответ", "normal") {
                if (authorId.isBlank()) {
                    showObserverActionPending("Не удалось ответить: отсутствует ID отправителя")
                } else {
                    playerId = authorId
                    beginCommandInput(
                        title = "Мой ответ · ID $authorId",
                        hint = "Введите текст ответа",
                        numeric = false,
                        validate = { value ->
                            if (value.isBlank()) "Введите текст ответа" else null
                        },
                        backScreen = Screen.TELEPORT
                    ) { replyText ->
                        // Use the sender ID captured by this exact report card.
                        sendCommand("/ans $authorId $replyText")
                        removeObserverEntry(time, nick, authorId, message)
                        screen = Screen.TELEPORT
                        refreshKeyboard()
                    }
                }
            }, weightedParams(1f, 36))
            secondActions.addView(observerActionButton("Навигатор", "normal") {
                if (authorId.isBlank()) {
                    showObserverActionPending("Не удалось открыть навигатор: отсутствует ID отправителя")
                } else if (NavigatorStorage.parse(this).isEmpty()) {
                    showObserverActionPending("Навигатор не заполнен. Добавьте шаблоны в Настройках приложения.")
                } else {
                    navigatorReportTime = time
                    navigatorReportNick = nick
                    navigatorReportAuthorId = authorId
                    navigatorReportMessage = message
                    navigatorSelectedGroup = null
                    screen = Screen.NAVIGATOR_GROUPS
                    refreshKeyboard()
                }
            }, weightedParams(1f, 36))
            secondActions.addView(observerActionButton("Передать репорт", "normal") {
                if (authorId.isBlank()) {
                    showObserverActionPending("Не удалось передать репорт: отсутствует ID отправителя")
                } else {
                    val gender = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
                        .getString("admin_gender", "М")
                    val replyText = if (gender == "Ж") {
                        "Доброго времени суток. Передала Ваш репорт. Ожидайте."
                    } else {
                        "Доброго времени суток. Передал Ваш репорт. Ожидайте."
                    }
                    sendCommand("/ans $authorId $replyText")
                    removeObserverEntry(time, nick, authorId, message)
                    refreshKeyboard()
                }
            }, weightedParams(1f, 36))
            secondActions.addView(observerActionButton("Наказать", "normal") {
                playerId = authorId
                punishmentFromObserverReport = true
                punishmentReportTime = time
                punishmentReportNick = nick
                punishmentReportAuthorId = authorId
                punishmentReportMessage = message
                punishmentReturnScreen = Screen.TELEPORT
                screen = Screen.PUNISHMENT_TYPES
                refreshKeyboard()
            }, weightedParams(1f, 36))
            card.addView(secondActions)
            target.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        target.post {
            val scroll = target.parent as? android.widget.ScrollView
            if (scroll != null) scroll.scrollTo(0, oldScroll.coerceAtMost(
                (target.height - scroll.height).coerceAtLeast(0)
            ))
        }
    }

    private fun removeObserverEntry(time: String, nick: String, authorId: String, message: String) {
        val prefs = getSharedPreferences("ksg_observer", MODE_PRIVATE)
        val current = try {
            org.json.JSONArray(prefs.getString("captured_player_lines", "[]") ?: "[]")
        } catch (_: Exception) {
            org.json.JSONArray()
        }
        val updated = org.json.JSONArray()
        var removed = false
        for (index in 0 until current.length()) {
            val entry = current.optJSONObject(index) ?: continue
            val matches = !removed &&
                entry.optString("time").trim().ifEmpty { "--:--" } == time &&
                entry.optString("nick").trim() == nick &&
                entry.optString("player_id").trim() == authorId &&
                entry.optString("message").trim() == message
            if (matches) {
                removed = true
            } else {
                updated.put(entry)
            }
        }
        if (removed) {
            prefs.edit().putString("captured_player_lines", updated.toString()).apply()
        }
    }

    private fun observerInfoPill(label: String, textColor: Int, fillColor: Int, strokeColor: Int): TextView =
        TextView(this).apply {
            text = label
            textSize = 11f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(textColor)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(fillColor)
                setStroke(dp(1), strokeColor)
            }
        }

    private fun observerActionButton(label: String, tone: String, action: () -> Unit): Button =
        Button(this).apply {
            val visual = when {
                tone == "accept" -> Triple("✓", Color.rgb(13, 76, 48), Color.rgb(69, 226, 151))
                tone == "decline" -> Triple("✕", Color.rgb(83, 25, 43), Color.rgb(239, 103, 132))
                label.startsWith("Ответы") -> Triple("☏", Color.rgb(48, 34, 72), Color.rgb(183, 126, 255))
                label.startsWith("Мой ответ") -> Triple("✎", Color.rgb(48, 34, 72), Color.rgb(183, 126, 255))
                label.startsWith("Навигатор") -> Triple("⌖", Color.rgb(48, 34, 72), Color.rgb(183, 126, 255))
                label.startsWith("Передать репорт") -> Triple("➜", Color.rgb(48, 34, 72), Color.rgb(183, 126, 255))
                label.startsWith("Наказать") -> Triple("⚒", Color.rgb(67, 48, 36), Color.rgb(230, 177, 105))
                else -> Triple("•", Color.rgb(42, 30, 60), Color.rgb(143, 91, 190))
            }
            text = "${visual.first}  $label"
            textSize = 10f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(2), 0, dp(2), 0)
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(visual.second, Color.rgb(25, 18, 38))
            ).apply {
                cornerRadius = dp(9).toFloat()
                setStroke(dp(2), visual.third)
            }
            setOnClickListener { action() }
        }

    private fun navigatorTile(label: String, action: () -> Unit): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(3), dp(4), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.rgb(38, 29, 52))
                setStroke(dp(1), Color.rgb(155, 91, 211))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        tile.addView(TextView(this).apply {
            text = "⌖"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(202, 132, 255))
        }, LinearLayout.LayoutParams(dp(28), -1).apply { rightMargin = dp(4) })
        tile.addView(TextView(this).apply {
            text = label
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(239, 232, 255))
            maxLines = 3
            includeFontPadding = false
        }, LinearLayout.LayoutParams(0, -1, 1f))
        return tile
    }

    private fun showNavigatorGrid(root: LinearLayout, heading: String, backLabel: String, onBack: () -> Unit,
                                  entries: List<Pair<String, () -> Unit>>) {
        addHeading(root, heading)
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setPadding(0, 0, 0, dp(2))
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        entries.chunked(4).forEach { group ->
            val row = horizontal().apply { weightSum = 4f }
            group.forEach { (label, action) ->
                row.addView(navigatorTile(label, action), LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            repeat(4 - group.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            list.addView(row)
        }
        scroll.addView(list, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        addAction(root, backLabel) { onBack() }
    }

    private fun showNavigatorGroups(root: LinearLayout) {
        val groups = NavigatorStorage.parse(this)
        val entries = groups.map { group ->
            "${group.number}. ${group.name}" to {
                navigatorSelectedGroup = group
                navigatorSelectedItem = null
                screen = if (group.items.isEmpty()) Screen.NAVIGATOR_CONFIRM else Screen.NAVIGATOR_ITEMS
                refreshKeyboard()
            }
        }
        if (entries.isEmpty()) {
            addHeading(root, "Навигатор · разделы")
            addHeading(root, "Шаблоны не найдены. Заполните их в Настройках приложения.")
            addAction(root, "← Назад") { screen = Screen.TELEPORT; refreshKeyboard() }
        } else {
            showNavigatorGrid(root, "Навигатор · разделы", "← Назад",
                { screen = Screen.TELEPORT; refreshKeyboard() }, entries)
        }
    }

    private fun showNavigatorItems(root: LinearLayout) {
        val group = navigatorSelectedGroup
        if (group == null) {
            screen = Screen.NAVIGATOR_GROUPS
            refreshKeyboard()
            return
        }
        val entries = group.items.map { item ->
            "${item.order}. ${item.name}" to {
                navigatorSelectedItem = item
                screen = Screen.NAVIGATOR_CONFIRM
                refreshKeyboard()
            }
        }
        showNavigatorGrid(root, "Навигатор · ${group.number}. ${group.name}", "← Назад к разделам",
            { navigatorSelectedGroup = null; screen = Screen.NAVIGATOR_GROUPS; refreshKeyboard() }, entries)
    }

    private fun showNavigatorConfirm(root: LinearLayout) {
        val group = navigatorSelectedGroup
        if (group == null) {
            screen = Screen.NAVIGATOR_GROUPS
            refreshKeyboard()
            return
        }
        val item = navigatorSelectedItem
        addHeading(root, "Навигатор · подтверждение")
        addHeading(root, if (item == null) "${group.number}. ${group.name}" else "${group.number}. ${group.name} ->> ${item.order}. ${item.name}")
        addAction(root, "Подтвердить") {
            val authorId = navigatorReportAuthorId
            if (authorId.isBlank()) {
                showObserverActionPending("Не удалось отправить навигатор: отсутствует ID отправителя")
            } else {
                val reply = if (item == null) "Навигатор (GPS): ${group.number}. ${group.name}"
                    else "Навигатор (GPS): ${group.number}. ${group.name} ->> ${item.order}. ${item.name}"
                sendCommand("/ans $authorId $reply")
                removeObserverEntry(navigatorReportTime, navigatorReportNick, navigatorReportAuthorId, navigatorReportMessage)
                navigatorReportTime = ""
                navigatorReportNick = ""
                navigatorReportAuthorId = ""
                navigatorReportMessage = ""
                navigatorSelectedGroup = null
                navigatorSelectedItem = null
                screen = Screen.TELEPORT
                refreshKeyboard()
            }
        }
        addAction(root, "← Назад") {
            screen = if (item == null) Screen.NAVIGATOR_GROUPS else Screen.NAVIGATOR_ITEMS
            navigatorSelectedItem = if (item == null) null else item
            refreshKeyboard()
        }
    }

    private fun showObserverActionPending(actionName: String) {
        android.widget.Toast.makeText(this,
            "$actionName: действие подключим после согласования команды.",
            android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun showTeleports(root: LinearLayout) {
        addHeading(root, "Телепорты")
        val items = listOf(
            Triple("ТП к игроку" to 36, "/goto") {
                beginCommandInput("ТП к игроку", "ID игрока", true,
                    validate = { value -> if (value.toIntOrNull() != null) null else "Введите корректный ID игрока" },
                    backScreen = Screen.TELEPORTS
                ) { value -> sendMovementCommand("/goto $value") }
            },
            Triple("ТП игрока к себе" to 37, "/gethere") {
                beginCommandInput("ТП игрока к себе", "ID игрока", true,
                    validate = { value -> if (value.toIntOrNull() != null) null else "Введите корректный ID игрока" },
                    backScreen = Screen.TELEPORTS
                ) { value -> sendMovementCommand("/gethere $value") }
            },
            Triple("ТП к ТС игрока" to 38, "/gotocar") {
                beginCommandInput("ТП к ТС игрока", "ID транспорта", true,
                    validate = { value -> if (value.toIntOrNull() != null) null else "Введите корректный ID транспорта" },
                    backScreen = Screen.TELEPORTS
                ) { value -> sendMovementCommand("/gotocar $value") }
            },
            Triple("ТП ТС к себе" to 39, "/getcar") {
                beginCommandInput("ТП ТС к себе", "ID транспорта", true,
                    validate = { value -> if (value.toIntOrNull() != null) null else "Введите корректный ID транспорта" },
                    backScreen = Screen.TELEPORTS
                ) { value -> sendMovementCommand("/getcar $value") }
            }
        )
        items.chunked(2).forEach { group ->
            val row = horizontal()
            group.forEach { (entry, command, action) ->
                val (label, icon) = entry
                row.addView(commandTile(label, icon, command, action), weightedParams(1f, 40))
            }
            root.addView(row)
        }
        addAction(root, "⌨ Вернуться к клавиатуре") { screen = Screen.KEYBOARD; refreshKeyboard() }
    }

    private fun showUtilities(root: LinearLayout) {
        addHeading(root, "Утилиты")
        val items = listOf(
            Triple("Неуязвимость" to 29, "/gm") { sendCommand("/gm") },
            Triple("Здоровье" to 30, "/hp") {
                beginTwoCommandInputs(
                    "Здоровье", "ID игрока", "Значение (0–100)",
                    firstNumeric = true, secondNumeric = true,
                    backScreen = Screen.UTILITIES,
                    validate = { id, value ->
                        when {
                            id.toIntOrNull() == null -> "Введите корректный ID игрока"
                            value.toIntOrNull() !in 0..100 -> "Значение должно быть от 0 до 100"
                            else -> null
                        }
                    }
                ) { id, value -> sendCommand("/hp $id $value") }
            },
            Triple("Бронежилет" to 31, "/arm") {
                beginTwoCommandInputs(
                    "Бронежилет", "ID игрока", "Значение (0–100)",
                    firstNumeric = true, secondNumeric = true,
                    backScreen = Screen.UTILITIES,
                    validate = { id, value ->
                        when {
                            id.toIntOrNull() == null -> "Введите корректный ID игрока"
                            value.toIntOrNull() !in 0..100 -> "Значение должно быть от 0 до 100"
                            else -> null
                        }
                    }
                ) { id, value -> sendCommand("/arm $id $value") }
            },
            Triple("ID Транспорта" to 32, "/dl") { sendCommand("/dl") },
            Triple("Маска" to 35, "/clist") { sendCommand("/clist") },
            Triple("Анти-экзорцист" to 33, "/headmove") { sendCommand("/headmove") },
            Triple("Модный приговор" to 34, "/setskin") {
                beginTwoCommandInputs(
                    "Модный приговор", "ID игрока", "ID одежды",
                    firstNumeric = true, secondNumeric = true,
                    backScreen = Screen.UTILITIES,
                    validate = { player, skin ->
                        when {
                            player.toIntOrNull() == null -> "Введите корректный ID игрока"
                            skin.toIntOrNull() == null -> "Введите корректный ID одежды"
                            else -> null
                        }
                    }
                ) { player, skin -> sendCommand("/setskin $player $skin") }
            },
            Triple("Актив" to 40, null as String?) {
                screen = Screen.ACTIVITY
                refreshKeyboard()
            }
        )
        items.chunked(2).forEach { group ->
            val row = horizontal()
            group.forEach { (entry, command, action) ->
                val (label, icon) = entry
                row.addView(commandTile(label, icon, command, action), weightedParams(1f, 40))
            }
            if (group.size == 1) row.addView(View(this), weightedParams(1f, 40))
            root.addView(row)
        }
        addAction(root, "⌨ Вернуться к клавиатуре") { screen = Screen.KEYBOARD; refreshKeyboard() }
    }

    private fun showActivityPanel(root: LinearLayout) {
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(1), 0, dp(1), dp(1))
        }
        scroll.addView(panel, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, -1))

        val stats = ActivityStats.snapshot(this)
        val smartEnabled = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
            .getBoolean("smart_time_enabled", false)
        val primaryPlaytime = if (smartEnabled) stats.weekSmartPlayMillis else stats.weekPlayMillis

        addHeading(panel, "Актив")
        val summary = horizontal()
        summary.addView(activityStatCard("Репорты · неделя", stats.weekReports.toString()), weightedParams(1f, 42))
        summary.addView(activityStatCard(if (smartEnabled) "Игра · учёт" else "Игра · неделя", formatDuration(primaryPlaytime)), weightedParams(1f, 42))
        summary.addView(activityStatCard("Репорты · всего", stats.totalReports.toString()), weightedParams(1f, 42))
        panel.addView(summary)

        val smartLine = TextView(this).apply {
            text = "Игровое время 08:00–00:00 МСК: ${formatDuration(stats.weekSmartPlayMillis)}"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(190, 164, 215))
            setPadding(0, dp(2), 0, dp(3))
        }
        panel.addView(smartLine, LinearLayout.LayoutParams(-1, dp(19)))
        val lifetimeLine = TextView(this).apply {
            text = "За всё время: наиграно ${formatDuration(stats.totalPlayMillis)} · учтено ${formatDuration(stats.totalSmartPlayMillis)}"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(224, 190, 245))
            setPadding(0, 0, 0, dp(3))
        }
        panel.addView(lifetimeLine, LinearLayout.LayoutParams(-1, dp(19)))

        val table = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(Color.rgb(22, 16, 32))
                setStroke(dp(1), Color.rgb(82, 57, 105))
            }
            setPadding(dp(2), dp(1), dp(2), dp(1))
        }
        fun addCellRow(values: List<String>, isHeader: Boolean = false, today: Boolean = false) {
            val row = horizontal()
            values.forEachIndexed { column, value ->
                row.addView(TextView(this).apply {
                    text = value
                    textSize = if (isHeader) 8f else 9f
                    typeface = if (isHeader) android.graphics.Typeface.create("sans-serif-medium", 0) else android.graphics.Typeface.create("sans-serif", 0)
                    gravity = Gravity.CENTER
                    setTextColor(when {
                        isHeader -> Color.rgb(210, 173, 246)
                        today -> Color.rgb(224, 179, 255)
                        else -> Color.WHITE
                    })
                    setPadding(dp(1), dp(1), dp(1), dp(1))
                    if (today && !isHeader) background = android.graphics.drawable.ColorDrawable(Color.rgb(65, 35, 91))
                }, LinearLayout.LayoutParams(0, dp(if (isHeader) 19 else 21), if (column == 0) 1.1f else 1f))
            }
            table.addView(row)
        }
        addCellRow(listOf("День", "Реп.", "Учёт", "Время"), true)
        val dayNames = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
        stats.days.forEachIndexed { index, day ->
            addCellRow(listOf(
                dayNames[index],
                day.reports.toString(),
                formatDuration(day.smartPlayMillis),
                formatDuration(day.playMillis)
            ), today = day.isToday)
        }
        panel.addView(table, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(2)
            bottomMargin = dp(3)
        })

        val actions = horizontal()
        fun compactAction(label: String, action: () -> Unit): Button = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 10f
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(3), 0, dp(3), 0)
            setTextColor(Color.rgb(224, 205, 244))
            backgroundTintList = null
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(Color.rgb(42, 25, 59))
                setStroke(dp(1), Color.rgb(105, 72, 135))
            }
            setOnClickListener { action() }
        }
        actions.addView(compactAction("Очистить неделю") {
            ActivityStats.clearCurrentWeek(this)
            refreshKeyboard()
        }, LinearLayout.LayoutParams(0, dp(29), 1f).apply { setMargins(dp(1), 0, dp(2), 0) })
        actions.addView(compactAction("⌨ Клавиатура") {
            screen = Screen.KEYBOARD
            refreshKeyboard()
        }, LinearLayout.LayoutParams(0, dp(29), 1f).apply { setMargins(dp(2), 0, dp(1), 0) })
        panel.addView(actions)
    }

    private fun activityStatCard(label: String, value: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(4), dp(3), dp(4), dp(3))
        background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(Color.rgb(31, 22, 43)); setStroke(dp(1), Color.rgb(112, 78, 139)) }
        addView(TextView(this@GKeyboardService).apply { text = label; textSize = 9f; gravity = Gravity.CENTER; setTextColor(Color.rgb(211, 188, 231)) })
        addView(TextView(this@GKeyboardService).apply { text = value; textSize = 15f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL); gravity = Gravity.CENTER; setTextColor(Color.rgb(220, 170, 255)) })
    }

    private fun formatDuration(milliseconds: Long): String {
        val totalMinutes = milliseconds.coerceAtLeast(0L) / 60000L
        return "${totalMinutes / 60L} ч ${(totalMinutes % 60L).toString().padStart(2, '0')} мин"
    }

    private fun showAdminCommands(root: LinearLayout) {
        addHeading(root, "Команды")
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val commandItems = mutableListOf<Triple<String, String?, () -> Unit>>()
        fun tile(label: String, command: String? = null, action: () -> Unit) {
            commandItems += Triple(label, command, action)
        }
        fun idCommand(title: String, command: String) {
            tile(title, command) { beginCommandInput(title, "ID игрока", true) { value -> sendCommand("$command $value") } }
        }
        tile("Заспавнить ТС в радиусе", "/spcars") {
            beginCommandInput("Заспавнить ТС в радиусе", "Количество (1–3)", true,
                validate = { value -> if (value.toIntOrNull() in 1..3) null else "Введите число от 1 до 3" }) { value ->
                sendCommand("/spcars ${value.toInt()}")
            }
        }
        tile("Заспавнить ТС", "/spcar") { beginCommandInput("Заспавнить ТС", "ID автомобиля", true) { value -> sendCommand("/spcar $value") } }
        idCommand("Починить ТС", "/fixcar")
        idCommand("Перевернуть ТС", "/flip")
        tile("Госволна", "/acceptgnews") { sendCommand("/acceptgnews") }
        idCommand("Подкинуть", "/slap")
        idCommand("Заспавнить", "/spawn")
        idCommand("Статистика", "/stats")
        tile("Заправить ТС", "/setfuel") {
            beginTwoCommandInputs("Заправить ТС", "ID транспорта", "Бензин (0–150)",
                firstNumeric = true, secondNumeric = true,
                validate = { id, fuel ->
                    when {
                        id.toIntOrNull() == null -> "Введите корректный ID транспорта"
                        fuel.toIntOrNull() !in 0..150 -> "Количество бензина: от 0 до 150"
                        else -> null
                    }
                }) { id, fuel -> sendCommand("/setfuel $id $fuel") }
        }
        idCommand("Лицензии", "/alic")
        tile("Заморозить\nРазморозить", "/freeze") { sendCommand("/freeze") }
        idCommand("Оружие игрока", "/weap")
        idCommand("Забрать оружие", "/rgun")
        idCommand("Снять наручники", "/uncuff")
        idCommand("Снять мешок", "/untie")
        tile("История наказаний", "/checkpunish") {
            beginTwoCommandInputs("История наказаний", "ID игрока или никнейм", "Количество дней",
                firstNumeric = false, secondNumeric = true,
                validate = { target, days ->
                    when {
                        target.isBlank() -> "Укажите ID игрока или никнейм"
                        days.toIntOrNull()?.let { it > 0 } != true -> "Укажите количество дней"
                        else -> null
                    }
                }) { target, days -> sendCommand("/checkpunish $target $days") }
        }
        tile("ТП по координатам", "/getplayerpos") {
            beginTwoCommandInputs(
                "ТП по координатам", "ID игрока", "ID транспорта (необязательно)",
                firstNumeric = true, secondNumeric = true, secondOptional = true,
                backScreen = Screen.ADMIN_COMMANDS,
                validate = { player, vehicle ->
                    when {
                        player.toIntOrNull() == null -> "Введите корректный ID игрока"
                        vehicle.isNotBlank() && vehicle.toIntOrNull() == null -> "Введите корректный ID транспорта"
                        else -> null
                    }
                }
            ) { player, vehicle ->
                coordinatePlayerId = player
                coordinateVehicleId = vehicle
                selectedCoordinateIndex = -1
                screen = Screen.COORDINATE_MAP
                refreshKeyboard()
            }
        }
        idCommand("Активные наказания", "/getinfo")
        idCommand("Поднять игрока", "/heal")
        idCommand("Deaths игрока", "/deadlist")
        tile("Сообщение в радиусе", "/as") { beginCommandInput("Сообщение в радиусе", "Текст сообщения", false) { value -> sendCommand("/as $value") } }
        tile("Инвайт", "/tempfrac") { sendCommand("/tempfrac") }
        tile("Нужна помощь") { showAdminHelpIdDialog() }
        tile("Админы", "/admins") { sendCommand("/admins") }
        tile("Лидеры", "/leaders") { sendCommand("/leaders") }
        // Adaptive compact grid: more columns make each command tile narrower;
        // fewer rows give each tile a little more vertical room.
        val availableWidthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val columns = when {
            availableWidthDp >= 520f -> 6
            availableWidthDp >= 410f -> 5
            else -> 4
        }
        commandItems.chunked(columns).forEach { group ->
            val row = horizontal().apply { weightSum = columns.toFloat() }
            group.forEach { (label, command, action) ->
                row.addView(commandTile(label, commandIcon(label), command, action),
                    LinearLayout.LayoutParams(0, -1, 1f).apply {
                        setMargins(dp(2), dp(3), dp(2), dp(3))
                    })
            }
            repeat(columns - group.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, -1, 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            list.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        addAction(root, "Вернуться к клавиатуре") { screen = Screen.KEYBOARD; refreshKeyboard() }
    }

    private fun commandIcon(label: String): Int = when {
        label.contains("Починить") -> 1
        label.contains("Перевернуть") -> 2
        label.contains("Заспавнить ТС") -> 21
        label == "Заспавнить" -> 22
        label.contains("Заправить") -> 23
        label.contains("ТС") -> 0
        label == "Госволна" -> 3
        label == "Подкинуть" -> 4
        label == "Статистика" -> 6
        label == "Лицензии" -> 7
        label.contains("Заморозить") -> 8
        label == "Забрать оружие" -> 24
        label.contains("Оружие") -> 9
        label.contains("наручники") -> 10
        label.contains("мешок") -> 11
        label.contains("История") -> 12
        label.contains("Активные") -> 13
        label.contains("Поднять") -> 14
        label.contains("Deaths") -> 15
        label.contains("Сообщение") -> 16
        label == "Инвайт" -> 17
        label == "Нужна помощь" -> 18
        label == "Прогул" -> 40
        label == "Админы" -> 19
        label == "Лидеры" -> 20
        else -> 0
    }

    private fun commandIconView(kind: Int): View = object : View(this) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(194, 157, 238)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 1.8f
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        private val path = android.graphics.Path()

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height).toFloat()
            if (side <= 0f) return
            val save = canvas.save()
            canvas.translate((width - side) / 2f, (height - side) / 2f)
            canvas.scale(side / 24f, side / 24f)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) = canvas.drawLine(x1, y1, x2, y2, paint)
            fun circle(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, paint)
            fun oval(l: Float, t: Float, r: Float, b: Float) = canvas.drawOval(l, t, r, b, paint)
            fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float = 2f) =
                canvas.drawRoundRect(l, t, r, b, radius, radius, paint)
            fun poly(vararg points: Float) {
                path.reset()
                path.moveTo(points[0], points[1])
                var i = 2
                while (i < points.size) { path.lineTo(points[i], points[i + 1]); i += 2 }
                canvas.drawPath(path, paint)
            }
            when (kind) {
                0 -> { rect(2.5f, 8f, 21.5f, 17f, 3f); circle(7f, 17f, 2.2f); circle(17f, 17f, 2.2f); line(5f, 8f, 8f, 4.5f); line(8f, 4.5f, 17f, 4.5f); line(17f, 4.5f, 20f, 8f) }
                1 -> { circle(17f, 7f, 3.2f); line(14.7f, 9.3f, 5f, 19f); line(3.5f, 17.5f, 6.5f, 20.5f); line(14.5f, 4.5f, 19.5f, 9.5f) }
                2 -> { poly(18f, 5f, 21f, 9f, 16f, 10f); canvas.drawArc(4f, 4f, 20f, 20f, 215f, 265f, false, paint); poly(6f, 19f, 3f, 15f, 8f, 14f) }
                3 -> { poly(2f, 7f, 6f, 4f, 10f, 7f, 14f, 4f, 18f, 7f, 22f, 4f); poly(2f, 13f, 6f, 10f, 10f, 13f, 14f, 10f, 18f, 13f, 22f, 10f); line(3f, 19f, 21f, 19f) }
                4 -> { line(4f, 18f, 13f, 9f); line(10f, 8f, 14f, 4f); line(14f, 4f, 18f, 8f); line(18f, 8f, 14f, 12f); line(13f, 9f, 18f, 14f); line(18f, 14f, 21f, 11f) }
                5 -> { poly(12f, 2.5f, 14f, 9f, 21f, 12f, 14f, 14f, 12f, 21.5f, 10f, 14f, 3f, 12f, 10f, 9f, 12f, 2.5f); circle(12f, 12f, 2f) }
                6 -> { rect(3f, 3f, 21f, 21f, 2f); line(7f, 17f, 7f, 12f); line(12f, 17f, 12f, 7f); line(17f, 17f, 17f, 10f); line(5f, 19f, 19f, 19f) }
                7 -> { rect(4f, 2.5f, 20f, 21.5f, 2f); poly(8f, 7f, 10f, 5f, 14f, 5f, 16f, 7f, 14f, 9f, 10f, 9f, 8f, 7f); line(8f, 13f, 16f, 13f); line(8f, 17f, 14f, 17f) }
                8 -> { poly(12f, 2f, 5f, 12f, 9f, 12f, 7f, 21f, 19f, 9f, 14f, 9f, 12f, 2f); line(3f, 20f, 6f, 17f); line(18f, 17f, 21f, 20f) }
                9 -> { poly(4f, 20f, 9f, 15f, 7f, 13f, 10f, 10f, 12f, 12f, 17f, 7f, 20f, 10f, 15f, 15f, 17f, 17f, 14f, 20f, 12f, 18f, 9f, 21f); line(16f, 6f, 18f, 4f) }
                10 -> { oval(3f, 3f, 11f, 11f); oval(13f, 13f, 21f, 21f); line(8f, 8f, 16f, 16f); line(7f, 12f, 12f, 7f); line(12f, 17f, 17f, 12f) }
                11 -> { rect(5f, 5f, 19f, 20f, 4f); line(8f, 5f, 10f, 2.5f); line(10f, 2.5f, 14f, 2.5f); line(14f, 2.5f, 16f, 5f); line(9f, 10f, 9f, 16f); line(15f, 10f, 15f, 16f) }
                12 -> { circle(12f, 12f, 9f); line(12f, 6f, 12f, 12f); line(12f, 12f, 16f, 14f); line(6f, 3f, 3f, 6f) }
                13 -> { circle(12f, 12f, 8.5f); circle(12f, 12f, 3f); line(12f, 2f, 12f, 5f); line(12f, 19f, 12f, 22f) }
                14 -> { poly(12f, 3f, 12f, 21f); poly(3f, 12f, 21f, 12f); circle(12f, 12f, 9f) }
                15 -> { poly(12f, 3f, 4f, 18f, 9f, 18f, 8f, 22f, 20f, 7f, 15f, 7f, 16f, 3f); line(12f, 7f, 12f, 14f) }
                16 -> { rect(2.5f, 4f, 21.5f, 19f, 2f); poly(3f, 6f, 12f, 13f, 21f, 6f); line(8f, 17f, 10f, 15f); line(16f, 17f, 14f, 15f) }
                17 -> { circle(12f, 12f, 9f); line(12f, 6f, 12f, 18f); line(6f, 12f, 18f, 12f) }
                18 -> { circle(12f, 12f, 9f); poly(9f, 9f, 9f, 7f, 12f, 5f, 15f, 7f, 15f, 10f, 12f, 13f, 12f, 15f); circle(12f, 18f, 0.7f) }
                19 -> { circle(12f, 8f, 3.5f); poly(5f, 20f, 6f, 16f, 9f, 14f, 15f, 14f, 18f, 16f, 19f, 20f); line(4f, 5f, 2f, 8f); line(20f, 5f, 22f, 8f) }
                20 -> { poly(3f, 20f, 12f, 3f, 21f, 20f, 3f, 20f); line(7f, 15f, 17f, 15f); line(9f, 11f, 15f, 11f); circle(12f, 7f, 1.5f) }
                21 -> { // Tow truck: cab, recovery bed and raised hook.
                    rect(2f, 10f, 10f, 17f, 1.5f); poly(10f, 12f, 15f, 12f, 18f, 15f, 18f, 17f, 10f, 17f)
                    circle(6f, 18f, 2f); circle(15f, 18f, 2f); line(3f, 9f, 9f, 9f)
                    line(13f, 10f, 17f, 5f); line(17f, 5f, 20f, 7f); canvas.drawArc(17f, 6f, 22f, 12f, 270f, 180f, false, paint)
                }
                22 -> { // Teleport: portal ring with a directional jump arrow.
                    oval(3f, 3f, 18f, 21f); canvas.drawArc(6f, 5f, 21f, 19f, 250f, 220f, false, paint)
                    poly(14f, 4f, 21f, 4f, 21f, 11f); line(14f, 4f, 20f, 10f)
                    circle(7f, 12f, 1f)
                }
                23 -> { // Fuel pump.
                    rect(4f, 3f, 15f, 21f, 1.5f); rect(6f, 5f, 13f, 11f, 1f)
                    line(15f, 7f, 19f, 10f); line(19f, 10f, 19f, 17f); line(19f, 17f, 21f, 17f)
                    line(7f, 15f, 12f, 15f); line(7f, 18f, 12f, 18f)
                }
                24 -> { // Weapon pickup: crossed pistol and cartridge.
                    line(3f, 9f, 12f, 9f); line(12f, 9f, 16f, 6f); line(16f, 6f, 21f, 8f)
                    line(8f, 9f, 8f, 14f); line(8f, 14f, 12f, 14f); line(12f, 14f, 14f, 11f)
                    rect(16f, 13f, 20f, 21f, 1f); line(18f, 15f, 18f, 19f)
                }
                25 -> { circle(12f, 12f, 9f); poly(15f, 5f, 13f, 13f, 5f, 16f, 15f, 5f) }
                26 -> { oval(3f, 3f, 17f, 17f); line(10f, 6f, 10f, 14f); line(6f, 10f, 14f, 10f); poly(14f, 14f, 20f, 20f) }
                27 -> { circle(5f, 18f, 2.5f); circle(19f, 6f, 2.5f); poly(7f, 17f, 11f, 12f, 15f, 12f, 18f, 8f); poly(14f, 8f, 18f, 8f, 18f, 12f) }
                28 -> { rect(5f, 3f, 19f, 21f, 2f); line(12f, 6f, 12f, 17f); poly(8f, 13f, 12f, 17f, 16f, 13f) }
                29 -> { // Invincibility: protective aura.
                    circle(12f, 12f, 9f); circle(12f, 12f, 5f); poly(9f, 12f, 11f, 14f, 15f, 9f)
                }
                30 -> { // Medical cross.
                    rect(9f, 3f, 15f, 21f, 1f); rect(3f, 9f, 21f, 15f, 1f)
                }
                31 -> { // Armor shield.
                    poly(12f, 2.5f, 20f, 6f, 19f, 14f, 12f, 21.5f, 5f, 14f, 4f, 6f, 12f, 2.5f)
                    poly(8f, 12f, 11f, 15f, 16f, 9f)
                }
                32 -> { // Vehicle ID plate.
                    rect(2.5f, 5f, 21.5f, 19f, 3f); line(6f, 9f, 18f, 9f); line(6f, 13f, 18f, 13f); line(6f, 16f, 12f, 16f)
                }
                33 -> { // Neck rotation.
                    circle(12f, 7f, 3f); poly(7f, 21f, 7f, 16f, 10f, 12f, 14f, 12f, 17f, 16f, 17f, 21f)
                    canvas.drawArc(2f, 2f, 22f, 22f, 205f, 115f, false, paint); poly(3f, 7f, 3f, 3f, 7f, 4f)
                }
                34 -> { // Shirt.
                    poly(8f, 4f, 12f, 6f, 16f, 4f, 21f, 8f, 18f, 12f, 16f, 10f, 16f, 21f, 8f, 21f, 8f, 10f, 6f, 12f, 3f, 8f, 8f, 4f)
                }
                36 -> { // Teleport to a player: directional portal.
                    oval(3f, 3f, 16f, 21f); poly(12f, 7f, 19f, 12f, 12f, 17f); line(19f, 12f, 8f, 12f)
                }
                37 -> { // Bring a player here: person with inward arrow.
                    circle(8f, 6f, 3f); poly(2f, 20f, 3f, 15f, 6f, 12f, 10f, 12f, 13f, 15f, 14f, 20f)
                    poly(15f, 8f, 21f, 12f, 15f, 16f); line(21f, 12f, 11f, 12f)
                }
                38 -> { // Teleport to a vehicle: car and portal.
                    oval(2f, 3f, 12f, 21f); rect(9f, 10f, 21f, 17f, 2f); circle(12f, 18f, 1.5f); circle(18f, 18f, 1.5f)
                    poly(14f, 10f, 16f, 7f, 19f, 7f, 21f, 10f)
                }
                39 -> { // Bring a vehicle here: car with inward arrow.
                    rect(3f, 10f, 15f, 17f, 2f); circle(6f, 18f, 1.5f); circle(12f, 18f, 1.5f)
                    poly(16f, 5f, 22f, 9f, 16f, 13f); line(22f, 9f, 10f, 9f)
                }
                40 -> { // Walking person: head, moving torso, arms and legs.
                    circle(13f, 4.5f, 2.2f)
                    line(12f, 7f, 10f, 13f); line(10f, 13f, 15f, 15f)
                    line(11f, 9f, 6f, 12f); line(6f, 12f, 4f, 10f)
                    line(12f, 9f, 17f, 11f); line(17f, 11f, 20f, 9f)
                    line(10f, 13f, 6f, 19f); line(6f, 19f, 3f, 21f)
                    line(14f, 14f, 17f, 19f); line(17f, 19f, 21f, 20f)
                }
                35 -> { // Mask.
                    oval(4f, 5f, 20f, 19f)
                    line(8f, 10f, 10f, 10f); line(14f, 10f, 16f, 10f)
                    poly(9f, 14f, 12f, 16f, 15f, 14f)
                }

            }
            canvas.restoreToCount(save)
        }
    }

    private fun commandTile(label: String, iconKind: Int, command: String? = null, action: () -> Unit): View {
        val level = command?.let { listedCommandLevel(it) }
        val blocked = level == 0
        val elevated = level != null && level > currentAdminLevel()
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(when { blocked -> Color.rgb(43, 38, 53); elevated -> Color.rgb(76, 37, 49); else -> Color.rgb(38, 29, 52) })
                setStroke(dp(1), when { blocked -> Color.rgb(105, 91, 119); elevated -> Color.rgb(190, 82, 105); else -> Color.rgb(112, 76, 151) })
            }
            alpha = if (blocked) 0.82f else 1f
            isClickable = !blocked
            isFocusable = !blocked
            setOnClickListener { if (blocked) showCommandLevelMissing() else action() }
        }
        tile.addView(commandIconView(iconKind), LinearLayout.LayoutParams(dp(20), dp(20)).apply {
            rightMargin = dp(5)
        })
        tile.addView(TextView(this).apply {
            text = label.replace("\\n", " ")
            textSize = 9.5f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(239, 232, 255))
            maxLines = 2
            includeFontPadding = false
            setLineSpacing(0f, 0.95f)
        }, LinearLayout.LayoutParams(0, -1, 1f))
        return tile
    }

    private fun beginCommandInput(
        title: String, hint: String, numeric: Boolean,
        validate: ((String) -> String?)? = null,
        backScreen: Screen = Screen.ADMIN_COMMANDS,
        onSubmit: (String) -> Unit
    ) {
        commandInputBackScreen = backScreen
        commandInputTitle = title
        commandInputHint = hint
        commandInputNumeric = numeric
        commandInputSecondNumeric = false
        commandInputValidator = validate
        commandInputTwoValidator = null
        commandInputValue = ""
        commandInputSecondHint = null
        commandInputSecondValue = ""
        commandInputStep = 0
        commandInputSubmit = onSubmit
        commandInputSubmitTwo = null
        screen = Screen.COMMAND_INPUT
        refreshKeyboard()
    }

    private fun beginTwoCommandInputs(
        title: String, firstHint: String, secondHint: String,
        firstNumeric: Boolean = false, secondNumeric: Boolean = false,
        secondOptional: Boolean = false,
        validate: ((String, String) -> String?)? = null,
        backScreen: Screen = Screen.ADMIN_COMMANDS,
        onSubmit: (String, String) -> Unit
    ) {
        commandInputBackScreen = backScreen
        commandInputTitle = title
        commandInputHint = firstHint
        commandInputNumeric = firstNumeric
        commandInputSecondNumeric = secondNumeric
        commandInputSecondOptional = secondOptional
        commandInputValidator = null
        commandInputTwoValidator = validate
        commandInputValue = ""
        commandInputSecondHint = secondHint
        commandInputSecondValue = ""
        commandInputStep = 0
        commandInputSubmit = null
        commandInputSubmitTwo = onSubmit
        screen = Screen.COMMAND_INPUT
        refreshKeyboard()
    }

    private fun showCommandInputPanel(root: LinearLayout) {
        root.removeAllViews()
        commandInputDisplay = null
        root.setPadding(dp(3), dp(3), dp(3), dp(3))
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(15, 13, 23), Color.rgb(25, 19, 35), Color.rgb(12, 11, 18))
        ).apply { setStroke(dp(1), Color.rgb(75, 54, 98)); cornerRadius = dp(14).toFloat() }
        root.gravity = Gravity.CENTER
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(15, 13, 23), Color.rgb(25, 19, 35), Color.rgb(12, 11, 18))).apply {
                setStroke(dp(1), Color.rgb(104, 78, 132)); cornerRadius = dp(14).toFloat()
            }
        }
        val header = horizontal()
        header.addView(TextView(this).apply {
            text = if (commandInputSecondHint != null && commandInputStep == 1) "$commandInputTitle · 2/2" else commandInputTitle
            textSize = 14f; gravity = Gravity.CENTER_VERTICAL; setTextColor(Color.WHITE)
            setPadding(dp(8), 0, dp(4), 0)
        }, LinearLayout.LayoutParams(0, dp(26), 1f))
        header.addView(actionTile("← Назад") {
            if (commandInputSecondHint != null && commandInputStep == 1) {
                commandInputStep = 0
            } else { screen = commandInputBackScreen }
            refreshKeyboard()
        }, LinearLayout.LayoutParams(dp(76), dp(26)))
        panel.addView(header)

        val secondStep = commandInputSecondHint != null && commandInputStep == 1
        val activeNumeric = if (secondStep) commandInputSecondNumeric else commandInputNumeric
        val current = if (secondStep) commandInputSecondValue else commandInputValue
        if (activeNumeric) {
            val display = TextView(this).apply {
                text = if (current.isBlank()) {
                    if (commandInputSecondHint != null && commandInputStep == 1) commandInputSecondHint else commandInputHint
                } else current
                textSize = 22f; gravity = Gravity.CENTER; setTextColor(if (current.isBlank()) Color.LTGRAY else Color.WHITE)
                setPadding(dp(6), dp(3), dp(6), dp(3))
                background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(Color.rgb(27,23,37)); setStroke(dp(1), Color.rgb(104,78,132)) }
            }
            panel.addView(display, LinearLayout.LayoutParams(-1, dp(36)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })

            listOf("1","2","3","4","5","6","7","8","9","0").chunked(5).forEach { digits ->
                val row = horizontal()
                digits.forEach { digit -> row.addView(actionTile(digit) {
                    if (commandInputStep == 1) commandInputSecondValue += digit else commandInputValue += digit
                    refreshKeyboard()
                }, weightedParams(1f, 30)) }
                panel.addView(row)
            }
            val actions = horizontal()
            actions.addView(actionTile("⌫", danger = true) {
                if (commandInputStep == 1) commandInputSecondValue = commandInputSecondValue.dropLast(1)
                else commandInputValue = commandInputValue.dropLast(1)
                refreshKeyboard()
            }, weightedParams(1f, 36))
            actions.addView(actionTile("Очистить") {
                if (commandInputStep == 1) commandInputSecondValue = "" else commandInputValue = ""
                refreshKeyboard()
            }, weightedParams(1.35f, 32))
            actions.addView(actionTile(if (commandInputSecondHint != null && commandInputStep == 0) "Далее" else "Ввод", true) {
                submitCommandInput()
            }, weightedParams(1.35f, 36))
            panel.addView(actions)
        } else {
            val display = TextView(this).apply {
                text = current.ifBlank { if (secondStep) commandInputSecondHint else commandInputHint }
                textSize = 18f
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (current.isBlank()) Color.LTGRAY else Color.WHITE)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(Color.rgb(27,23,37)); setStroke(dp(1), Color.rgb(104,78,132)) }
            }
            commandInputDisplay = display
            panel.addView(display, LinearLayout.LayoutParams(-1, dp(38)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
            val actions = horizontal()
            actions.addView(actionTile("Очистить") {
                if (secondStep) commandInputSecondValue = "" else commandInputValue = ""
                updateCommandInputDisplay()
            }, weightedParams(1f, 36))
            actions.addView(actionTile(if (commandInputSecondHint != null && commandInputStep == 0) "Далее" else "Отправить", true) {
                submitCommandInput()
            }, weightedParams(1.35f, 36))
            panel.addView(actions)
        }
        root.addView(panel, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT))
        if (!activeNumeric) populateCommandTextKeyboard(root)
    }

    private fun populateCommandTextKeyboard(root: LinearLayout) {
        if (symbols) {
            addSymbolsAndNumbers(root)
        } else {
            val rows = if (english) listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
                else listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")
            rows.forEachIndexed { index, value ->
                addCharacterRow(root, value, includeBackspace = index == rows.lastIndex)
            }
        }
        val bottom = horizontal()
        bottom.addView(keyButton(if (symbols) "ABC" else "?123") {
            symbols = !symbols
            refreshKeyboard()
        }, weightedParams(1.2f))
        bottom.addView(keyButton(if (english) "EN" else "RU") {
            english = !english
            symbols = false
            refreshKeyboard()
        }, weightedParams(1f))
        if (!symbols) {
            bottom.addView(keyButton(if (capsLocked) "⇧●" else if (shiftOnce) "⇧↑" else "⇧") {
                val now = SystemClock.uptimeMillis()
                if (capsLocked) {
                    capsLocked = false
                    shiftOnce = false
                } else if (shiftOnce && now - lastShiftTap <= 350L) {
                    capsLocked = true
                    shiftOnce = false
                } else if (shiftOnce) {
                    shiftOnce = false
                } else {
                    shiftOnce = true
                }
                lastShiftTap = now
                updateCharacterButtonLabels()
            }, weightedParams(0.9f))
        }
        bottom.addView(keyButton(",") { commitKeyboardText(",") }, weightedParams(0.65f))
        bottom.addView(spaceButton(if (english) "English" else "Русский") {
            commitKeyboardText(" ")
        }, weightedParams(3.2f))
        bottom.addView(keyButton(".") { commitKeyboardText(".") }, weightedParams(0.65f))
        bottom.addView(keyButton("↵") { commitKeyboardText(" ") }, weightedParams(1f))
        root.addView(bottom)
    }

    private fun commitKeyboardText(value: String) {
        if (screen == Screen.COMMAND_INPUT) {
            if (commandInputSecondHint != null && commandInputStep == 1) commandInputSecondValue += value
            else commandInputValue += value
            updateCommandInputDisplay()
        } else {
            currentInputConnection?.commitText(value, 1)
            updateT9Suggestions()
        }
    }

    private fun updateCommandInputDisplay() {
        val secondStep = commandInputSecondHint != null && commandInputStep == 1
        val current = if (secondStep) commandInputSecondValue else commandInputValue
        commandInputDisplay?.apply {
            text = current.ifBlank { if (secondStep) commandInputSecondHint else commandInputHint }
            setTextColor(if (current.isBlank()) Color.LTGRAY else Color.WHITE)
        }
    }

    private fun submitCommandInput() {
        val first = commandInputValue.trim()
        val second = commandInputSecondValue.trim()
        if (commandInputStep == 0 && first.isBlank()) {
            android.widget.Toast.makeText(this, "Заполните поле", android.widget.Toast.LENGTH_SHORT).show(); return
        }
        if (commandInputSecondHint != null && commandInputStep == 0) {
            commandInputStep = 1; refreshKeyboard(); return
        }
        if (commandInputSecondHint != null && second.isBlank() && !commandInputSecondOptional) {
            android.widget.Toast.makeText(this, "Заполните второе поле", android.widget.Toast.LENGTH_SHORT).show(); return
        }
        val one = commandInputSubmit
        val two = commandInputSubmitTwo
        val validationError = if (two != null) commandInputTwoValidator?.invoke(first, second)
            else commandInputValidator?.invoke(first)
        if (validationError != null) {
            android.widget.Toast.makeText(this, validationError, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        screen = commandInputBackScreen
        refreshKeyboard()
        if (two != null) two(first, second) else one?.invoke(first)
    }

    private fun showAdminHelpIdDialog() {
        beginCommandInput("Нужна помощь", "ID игрока", true) { id ->
            val choices = listOf(
                "Вода" to "Игроку с ID: $id нужна помощь! Находится в воде.",
                "Игрок и машина в воде" to "Игроку с ID: $id нужна помощь! Он и ТС находятся в воде.",
                "Не вижу ТС" to (if (getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getString("admin_gender", "М") == "Ж")
                    "Игроку с ID: $id нужна помощь! Не смогла найти его ТС."
                    else "Игроку с ID: $id нужна помощь! Не смог найти его ТС."),
                "Пропустить" to "Игроку с ID: $id нужна помощь! Давайте же поможем!"
            )
            screen = Screen.ADMIN_COMMANDS
            refreshKeyboard()
            showAdminHelpChoices(choices)
        }
    }

    private fun showAdminHelpChoices(choices: List<Pair<String, String>>) {
        val root = keyboardRoot ?: return
        root.removeAllViews()
        root.setPadding(dp(5), dp(5), dp(5), dp(5))
        root.background = GradientDrawable().apply { setColor(Color.rgb(19,15,26)); setStroke(dp(1), Color.rgb(104,78,132)); cornerRadius = dp(14).toFloat() }
        addHeading(root, "Выберите ситуацию")
        choices.forEach { (label, message) -> root.addView(actionTile(label) { sendCommand("/a $message"); screen = Screen.ADMIN_COMMANDS; refreshKeyboard() }, LinearLayout.LayoutParams(-1, dp(48)).apply { setMargins(dp(2), dp(3), dp(2), dp(4)) }) }
        addBack(root, Screen.ADMIN_COMMANDS)
    }

    private fun showIdPad(root: LinearLayout, heading: String, back: Screen) {
        val isSuspectEntry = heading.startsWith("Следить за нарушителем")
        fun enteredId(): String = if (isSuspectEntry) suspectId else playerId
        fun updateEnteredId(value: String) {
            if (isSuspectEntry) suspectId = value else playerId = value
        }

        // Keep the complete ID panel inside the keyboard surface.
        // Use the available keyboard width/height instead of a fixed display-width fraction.
        root.removeAllViews()
        root.setPadding(dp(3), dp(3), dp(3), dp(3))
        root.background = null
        root.gravity = Gravity.CENTER
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(15, 13, 23), Color.rgb(25, 19, 35), Color.rgb(12, 11, 18))
            ).apply {
                setStroke(dp(1), Color.rgb(104, 78, 132))
                cornerRadius = dp(14).toFloat()
            }
        }
        val header = horizontal()
        val title = TextView(this).apply {
            text = heading
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(Color.WHITE)
            setPadding(dp(8), 0, dp(4), 0)
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(28), 1f))
        if (heading.startsWith("Спек")) {
            if (lastSpecId.isNotBlank()) {
                val returnToSpec = actionTile("Вернуться в спек") {
                    activeSpecId = lastSpecId
                    activeSpecIsSender = lastSpecIsSender
                    sendCommand("/sp $lastSpecId")
                    screen = Screen.SPEC_ACTIVE
                    refreshKeyboard()
                }.apply {
                    textSize = 10f
                    setTextColor(Color.rgb(239, 226, 198))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(8).toFloat()
                        setColor(Color.rgb(67, 49, 31))
                        setStroke(dp(1), Color.rgb(171, 128, 67))
                    }
                }
                header.addView(returnToSpec, LinearLayout.LayoutParams(dp(88), dp(28)).apply {
                    setMargins(dp(2), dp(1), dp(2), dp(1))
                })
            }
            val quickExit = actionTile("Выйти из спека") {
                sendCommand("/spoff")
                activeSpecId = ""
                screen = Screen.KEYBOARD
                refreshKeyboard()
            }.apply {
                setTextColor(Color.rgb(54, 39, 8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(9).toFloat()
                    setColor(Color.rgb(245, 190, 67))
                    setStroke(dp(1), Color.rgb(255, 218, 117))
                }
            }
            header.addView(quickExit, LinearLayout.LayoutParams(dp(82), dp(28)).apply {
                setMargins(dp(2), dp(1), dp(2), dp(1))
            })
        }
        header.addView(actionTile("← Назад") {
            screen = back
            refreshKeyboard()
        }, LinearLayout.LayoutParams(dp(82), dp(28)).apply {
            setMargins(dp(2), dp(1), dp(2), dp(1))
        })
        panel.addView(header)

        val value = TextView(this).apply {
            text = if (enteredId().isEmpty()) "Введите ID игрока" else enteredId()
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(Color.rgb(27, 23, 37))
                setStroke(dp(1), Color.rgb(104, 78, 132))
            }
        }
        panel.addView(value, LinearLayout.LayoutParams(-1, dp(36)).apply {
            setMargins(dp(2), dp(2), dp(2), dp(3))
        })

        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").chunked(5).forEach { digits ->
            val row = horizontal()
            digits.forEach { digit ->
                row.addView(actionTile(digit) {
                    if (enteredId().length < 10) updateEnteredId(enteredId() + digit)
                    refreshKeyboard()
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) })
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        val actions = horizontal()
        actions.addView(actionTile("⌫", danger = true) {
            if (enteredId().isNotEmpty()) updateEnteredId(enteredId().dropLast(1))
            refreshKeyboard()
        }, weightedParams(1f, 36))
        actions.addView(actionTile("Очистить") {
            updateEnteredId("")
            refreshKeyboard()
        }, LinearLayout.LayoutParams(0, -1, 1.35f).apply { setMargins(dp(1), dp(1), dp(1), dp(1)) })
        actions.addView(actionTile("Ввод", true) {
            if (enteredId().isNotBlank()) {
                screen = when {
                    isSuspectEntry -> {
                        sendCommand("/ans $playerId Доброго времени суток. Вы указали игрока с ID: $suspectId. Наблюдаю.")
                        Screen.REPORT_SPEC_CHOICES
                    }
                    heading == "Ответ на репорт" -> {
                        reportContextActive = true
                        reportReturnScreen = Screen.REPORT_ACTIONS
                        Screen.REPORT_ACTIONS
                    }
                    heading.startsWith("Быстрый ответ") -> Screen.QUICK_RESPONSE_TEMPLATES
                    heading.startsWith("Спек") -> {
                        activateSpec(playerId, true)
                        Screen.SPEC_ACTIVE
                    }
                    else -> Screen.PUNISHMENT_TYPES
                }
                refreshKeyboard()
            }
        }, weightedParams(1.35f, 36))
        // Keep the ID window content-sized: fixed-height keypad rows remain
        // comfortable to tap, while unused vertical space is removed.
        actions.getChildAt(1).layoutParams = LinearLayout.LayoutParams(0, dp(36), 1.35f).apply {
            setMargins(dp(1), dp(1), dp(1), dp(1))
        }
        panel.addView(actions, LinearLayout.LayoutParams(-1, dp(36)))
        root.gravity = Gravity.TOP
        root.addView(panel, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        })
    }

    private fun addSpecAdminBar(root: LinearLayout) {
        val categories = horizontal()
        categories.addView(actionTile("Админ", action = {
            // Opening the admin panel from an active report must not leave
            // a "return to surveillance" shortcut on the main keyboard.
            returnToSpecId = ""
            specReturnAvailable = false
            screen = Screen.KEYBOARD
            refreshKeyboard()
        }).apply { isEnabled = true; isClickable = true; isFocusable = true }, weightedParams(1f, 31))
        categories.addView(actionTile("Спек", true, action = {
            // Start a fresh spec target without discarding the unfinished report context.
            // The report return bar and "Закончил" remain available until explicitly closed.
            specReturnScreen = if (reportContextActive) Screen.REPORT_SPEC_CHOICES else Screen.KEYBOARD
            playerId = ""
            suspectId = ""
            activeSpecId = ""
            activeSpecIsSender = true
            screen = Screen.SPEC_ID
            refreshKeyboard()
        }).apply { isEnabled = true; isClickable = true; isFocusable = true }, weightedParams(1f, 31))
        root.addView(categories)
    }

    private fun activeSpecNick(): String {
        if (activeSpecId.isBlank()) return ""
        val nick = observerPrefs.getString("spec_nick_$activeSpecId", "").orEmpty().trim()
        val seenAt = observerPrefs.getLong("spec_nick_seen_$activeSpecId", 0L)
        if (nick.isBlank() || seenAt <= 0L || System.currentTimeMillis() - seenAt > 10 * 60 * 1000L) return ""
        return nick
    }

    // Every entry point (manual ID or a report target) opens the same SPEC_ACTIVE panel.
    private fun activateSpec(targetId: String, isSender: Boolean = true) {
        if (targetId.isBlank()) return
        activeSpecId = targetId
        lastSpecId = targetId
        lastSpecIsSender = isSender
        activeSpecIsSender = isSender
        sendCommand("/sp $targetId")
        screen = Screen.SPEC_ACTIVE
    }

    private fun showSpecActive(root: LinearLayout) {
        addSpecAdminBar(root)
        val observedNick = activeSpecNick()
        val specLabel = if (observedNick.isNotBlank()) "Спек активен · ID $activeSpecId · $observedNick" else "Спек активен · ID $activeSpecId"
        addHeading(root, specLabel)

        val target = activeSpecId
        fun runForTarget(command: String) {
            if (target.isNotBlank()) sendCommand("$command $target")
        }
        val commandItems = mutableListOf<Triple<String, String?, () -> Unit>>()
        fun tile(label: String, command: String? = null, action: () -> Unit) {
            commandItems += Triple(label, command, action)
        }

        if (reportContextActive && activeSpecIsSender && suspectId.isNotBlank()) {
            tile("Следить за нарушителем") {
                activateSpec(suspectId, false)
                refreshKeyboard()
            }
        } else if (reportContextActive && !activeSpecIsSender && playerId.isNotBlank()) {
            tile("Следить за отправителем") {
                activateSpec(playerId, true)
                refreshKeyboard()
            }
        }
        tile("Наказать игрока") {
            playerId = target
            punishmentReturnScreen = Screen.SPEC_ACTIVE
            screen = Screen.PUNISHMENT_TYPES
            refreshKeyboard()
        }
        tile("К игроку", "/goto") {
            if (target.isNotBlank()) {
                pendingSpecGotoId = target
                lastSpecId = target
                sendCommand("/spoff")
                screen = Screen.KEYBOARD
                refreshKeyboard()
            }
        }
        tile("Заспавнить", "/spawn") { runForTarget("/spawn") }
        tile("Починить ТС", "/fixcar") { runForTarget("/fixcar") }
        tile("Перевернуть ТС", "/flip") { runForTarget("/flip") }
        tile("Подкинуть", "/slap") { runForTarget("/slap") }
        tile("Лицензии", "/alic") { runForTarget("/alic") }
        tile("Статистика", "/stats") { runForTarget("/stats") }
        tile("Активные наказания", "/getinfo") { runForTarget("/getinfo") }
        tile("Оружие игрока", "/weap") { runForTarget("/weap") }
        tile("Заморозить / разморозить", "/freeze") { runForTarget("/freeze") }
        tile("Игрока к себе", "/gethere") { runForTarget("/gethere") }
        tile("Отобрать оружие", "/rgun") { runForTarget("/rgun") }
        tile("Снять наручники", "/uncuff") { runForTarget("/uncuff") }
        tile("Снять мешок", "/untie") { runForTarget("/untie") }
        tile("Нужна помощь") {
            beginCommandInput("Нужна помощь", "ID игрока", true, backScreen = Screen.SPEC_ACTIVE) { id ->
                showSpecHelpChoices(id)
            }
        }
        tile("Поднять игрока", "/heal") { runForTarget("/heal") }
        tile("Машину к себе", "/getcar") {
            beginCommandInput("Машину к себе", "ID автомобиля", true,
                backScreen = Screen.SPEC_ACTIVE,
                validate = { vehicle -> if (vehicle.toIntOrNull() != null) null else "Введите корректный ID автомобиля" }
            ) { vehicle -> sendCommand("/getcar $vehicle"); screen = Screen.SPEC_ACTIVE; refreshKeyboard() }
        }
        tile("Заправить", "/setfuel") {
            beginTwoCommandInputs("Заправить ТС", "ID транспорта", "Бензин (0–150)",
                firstNumeric = true, secondNumeric = true, backScreen = Screen.SPEC_ACTIVE,
                validate = { id, fuel -> when {
                    id.toIntOrNull() == null -> "Введите корректный ID транспорта"
                    fuel.toIntOrNull() !in 0..150 -> "Количество бензина: от 0 до 150"
                    else -> null
                } }) { id, fuel -> sendCommand("/setfuel $id $fuel"); screen = Screen.SPEC_ACTIVE; refreshKeyboard() }
        }
        tile("Прогул") { screen = Screen.SPEC_WALK; refreshKeyboard() }
        tile("Телепорт на координаты") {
            if (target.isNotBlank()) {
                beginTwoCommandInputs(
                    "ТП по координатам", "ID игрока", "ID транспорта (необязательно)",
                    firstNumeric = true, secondNumeric = true, secondOptional = true,
                    backScreen = Screen.SPEC_ACTIVE,
                    validate = { player, vehicle ->
                        when {
                            player.toIntOrNull() == null -> "Некорректный ID игрока"
                            vehicle.isNotBlank() && vehicle.toIntOrNull() == null -> "Введите корректный ID транспорта"
                            else -> null
                        }
                    }
                ) { player, vehicle ->
                    coordinatePlayerId = player
                    coordinateVehicleId = vehicle
                    selectedCoordinateIndex = -1
                    screen = Screen.COORDINATE_MAP
                    refreshKeyboard()
                }
                // The active spec already supplies the player ID: skip its field.
                commandInputValue = target
                commandInputStep = 1
                refreshKeyboard()
            }
        }

        // Use the same weighted grid container and tile sizing as Admin -> Commands.
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val availableWidthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val columns = when {
            availableWidthDp >= 520f -> 6
            availableWidthDp >= 410f -> 5
            else -> 4
        }
        commandItems.chunked(columns).forEach { group ->
            val row = horizontal().apply { weightSum = columns.toFloat() }
            group.forEach { (label, command, action) ->
                row.addView(commandTile(label, commandIcon(label), command, action),
                    LinearLayout.LayoutParams(0, -1, 1f).apply {
                        setMargins(dp(2), dp(3), dp(2), dp(3))
                    })
            }
            repeat(columns - group.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, -1, 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            list.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))

    }

    private fun showSpecWalk(root: LinearLayout) {
        addHeading(root, "Выберите организацию")
        val organizations = listOf(
            "Правительство" to "-=[Пра-во]=-",
            "ФСБ" to "-=[УФСБ]=-",
            "Полиция г. Арзамас" to "-=[МВД-А]=-",
            "Полиция г. Южный" to "-=[МВД-Ю]=-",
            "Больница г. Арзамас" to "-=[МЗ-А]=-",
            "Больница г. Южный" to "-=[МЗ-Ю]=-",
            "Воинская часть" to "-=[ВЧ]=-",
            "СМИ" to "-=[СМИ]=-"
        )
        organizations.chunked(4).forEach { group ->
            val row = horizontal().apply { weightSum = 4f }
            group.forEach { (name, tag) ->
                row.addView(commandTile(name, 40) {
                    val id = activeSpecId.trim()
                    if (id.isNotBlank()) {
                        sendCommand("/a Кураторам гос. организаций: Игрок с ID: $id $tag возможно прогуливает р/д!")
                    }
                    screen = Screen.SPEC_ACTIVE
                    refreshKeyboard()
                }, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            repeat(4 - group.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            root.addView(row)
        }
        addBack(root, Screen.SPEC_ACTIVE)
    }

    private fun showSpecHelpChoices(id: String) {
        val choices = listOf(
            "Вода" to "Игроку с ID: $id нужна помощь! Находится в воде.",
            "Игрок и машина в воде" to "Игроку с ID: $id нужна помощь! Он и ТС находятся в воде.",
            "Не вижу ТС" to (if (getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getString("admin_gender", "М") == "Ж")
                "Игроку с ID: $id нужна помощь! Не смогла найти его ТС."
                else "Игроку с ID: $id нужна помощь! Не смог найти его ТС."),
            "Пропустить" to "Игроку с ID: $id нужна помощь! Давайте же поможем!"
        )
        val root = keyboardRoot ?: return
        root.removeAllViews()
        root.setPadding(dp(5), dp(5), dp(5), dp(5))
        addHeading(root, "Выберите ситуацию")
        choices.forEach { (label, message) ->
            addAction(root, label) { sendCommand("/a $message"); screen = Screen.SPEC_ACTIVE; refreshKeyboard() }
        }
        addBack(root, Screen.SPEC_ACTIVE)
    }

    private fun showReportExtra(root: LinearLayout) {
        addHeading(root, "Ответ отправлен · ID $playerId")
        addAction(root, "Следить за отправителем", true) {
            if (playerId.isNotBlank()) {
                activateSpec(playerId, true)
                refreshKeyboard()
            } else {
                showObserverActionPending("Не удалось начать слежение: отсутствует ID отправителя")
            }
        }
        addAction(root, "Вернуться к наблюдателю") {
            screen = Screen.TELEPORT
            refreshKeyboard()
        }
    }

    private fun showReportActions(root: LinearLayout) {
        addHeading(root, "Ответ на репорт · ID $playerId")
        addActionGrid(root, listOf(
            "Ответить и открыть выбор спека" to {
                sendCommand("/ans $playerId Доброго времени суток. Наблюдаю.")
                screen = Screen.REPORT_SPEC_CHOICES
                refreshKeyboard()
            },
            "Указать ID нарушителя" to { suspectId = ""; screen = Screen.REPORT_SUSPECT_ID; refreshKeyboard() }
        ))
        addAction(root, "Вернуться к клавиатуре") {
            reportReturnScreen = Screen.REPORT_ACTIONS
            screen = Screen.KEYBOARD
            refreshKeyboard()
        }
    }

    private fun showReportSpecChoices(root: LinearLayout) {
        addSpecAdminBar(root)
        addHeading(root, "Выберите, за кем следить")
        if (playerId.isNotBlank()) {
            addAction(root, "Следить за отправителем · ID $playerId", true) {
                activateSpec(playerId, true)
                refreshKeyboard()
            }
        }
        if (suspectId.isNotBlank()) {
            addAction(root, "Следить за подозреваемым · ID $suspectId", true) {
                activateSpec(suspectId, false)
                refreshKeyboard()
            }
        }
        addAction(root, "Вернуться к клавиатуре") {
            reportReturnScreen = Screen.REPORT_SPEC_CHOICES
            screen = Screen.KEYBOARD
            refreshKeyboard()
        }
    }
    private fun showPunishmentTypes(root: LinearLayout) {
        addHeading(root, "Наказание игроку · ID $playerId")
        addActionGrid(root, listOf("Кик", "Мут репорта", "Мут", "Деморган", "Warn", "Ban").map { label ->
            label to {
                selectedPunishmentCategory = label
                screen = Screen.PUNISHMENT_TEMPLATES
                refreshKeyboard()
            }
        })
        addBack(root, punishmentReturnScreen)
    }

    // null = command absent from the list; 0 = listed without an assigned level.
    private fun listedCommandLevel(command: String): Int? {
        val token = command.trim().split(Regex("\\s+")).firstOrNull()?.lowercase() ?: return null
        val raw = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getString("admin_commands", "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                if (item.optString("command").equals(token, true)) return item.optInt("level", 0).coerceIn(0, 5)
            }
            null
        } catch (_: Exception) { null }
    }

    private fun showCommandLevelMissing() {
        android.widget.Toast.makeText(this, "У этой команды не задан уровень администратора. Отправка заблокирована.", android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun currentAdminLevel(): Int = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getInt("admin_personal_level", 1).coerceIn(1,5)

    private fun showPunishmentTemplates(root: LinearLayout) {
        addHeading(root, selectedPunishmentCategory)
        val templates = PunishmentStorage.load(this).filter { it.category == selectedPunishmentCategory }
        if (templates.isEmpty()) {
            val note = TextView(this).apply {
                text = "Нет сохранённых шаблонов. Добавьте их в приложении: Наказания → $selectedPunishmentCategory."
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.LTGRAY)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            root.addView(note, LinearLayout.LayoutParams(-1, dp(52)))
        } else {
            // Match the Commands screen: adaptive multi-column command tiles
            // inside an independently scrolling area; the Back action stays fixed.
            val scroll = android.widget.ScrollView(this).apply {
                isFillViewport = false
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                setPadding(0, 0, 0, dp(2))
            }
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val availableWidthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
            val columns = when {
                availableWidthDp >= 520f -> 6
                availableWidthDp >= 410f -> 5
                else -> 4
            }
            templates.forEach { template ->
                val level = listedCommandLevel(template.command)
                val restricted = level != null && level > currentAdminLevel()
                val blocked = level == 0
                val tile = commandTile(template.name, commandIcon(template.name), template.command) {
                    val targetId = if (punishmentFromObserverReport) playerId else if (activeSpecId.isNotBlank()) activeSpecId else playerId
                    val parts = mutableListOf(template.command.trim(), targetId)
                    if (template.time.isNotBlank()) parts.add(template.time.trim())
                    if (template.reason.isNotBlank()) parts.add(template.reason.trim())
                    sendCommand(parts.filter { it.isNotBlank() }.joinToString(" "))
                    val returnToObserver = punishmentFromObserverReport
                    punishmentFromObserverReport = false
                    punishmentReportTime = ""
                    punishmentReportNick = ""
                    punishmentReportAuthorId = ""
                    punishmentReportMessage = ""
                    if (returnToObserver) {
                        screen = Screen.TELEPORT
                        refreshKeyboard()
                    }
                }.apply {
                    // Punishment templates are text-only; keep the shared tile style.
                    (this as? LinearLayout)?.let { tileLayout ->
                        if (tileLayout.childCount > 1) tileLayout.removeViewAt(0)
                        (tileLayout.getChildAt(0) as? TextView)?.gravity = Gravity.CENTER
                    }
                    isEnabled = !blocked
                    alpha = if (blocked) 0.48f else if (restricted) 0.72f else 1f
                }
                list.addView(tile, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            // Build rows after sizing the tiles so every row shares the same grid width.
            val tiles = (0 until list.childCount).map { list.getChildAt(it) }
            list.removeAllViews()
            tiles.chunked(columns).forEach { group ->
                val row = horizontal().apply { weightSum = columns.toFloat() }
                group.forEach { tile ->
                    row.addView(tile, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                        setMargins(dp(2), dp(3), dp(2), dp(3))
                    })
                }
                repeat(columns - group.size) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                        setMargins(dp(2), dp(3), dp(2), dp(3))
                    })
                }
                list.addView(row)
            }
            scroll.addView(list, android.view.ViewGroup.LayoutParams(-1, -2))
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        addBack(root, Screen.PUNISHMENT_TYPES)
    }

    private fun showQuickResponseTemplates(root: LinearLayout) {
        addHeading(root, "Ответы · ID $playerId")
        val items = QuickResponseStorage.load(this)
        if (items.isEmpty()) {
            addHeading(root, "Нет сохранённых ответов. Добавьте их в приложении.")
        } else {
            val scroll = android.widget.ScrollView(this).apply {
                isFillViewport = false
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val availableWidthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
            val columns = when {
                availableWidthDp >= 520f -> 6
                availableWidthDp >= 410f -> 5
                else -> 4
            }
            val tiles = items.map { item ->
                val responseTile = commandTile(item.name, commandIcon(item.name), "/ans") {
                    if (playerId.isBlank()) {
                        showObserverActionPending("Не удалось отправить ответ: отсутствует ID отправителя")
                        return@commandTile
                    }
                    val command = listOf("/ans", playerId, item.text.trim())
                        .filter { it.isNotBlank() }.joinToString(" ")
                    sendCommand(command)
                    val returnToObserver = quickResponseFromObserverReport
                    if (returnToObserver && quickResponseReportAuthorId.isNotBlank()) {
                        removeObserverEntry(quickResponseReportTime, quickResponseReportNick,
                            quickResponseReportAuthorId, quickResponseReportMessage)
                    }
                    quickResponseFromObserverReport = false
                    quickResponseReportTime = ""
                    quickResponseReportNick = ""
                    quickResponseReportAuthorId = ""
                    quickResponseReportMessage = ""
                    screen = if (returnToObserver) Screen.TELEPORT else Screen.KEYBOARD
                    refreshKeyboard()
                } as LinearLayout
                responseTile.removeViewAt(0)
                responseTile.addView(TextView(this).apply {
                    text = "✉"
                    textSize = 19f
                    gravity = Gravity.CENTER
                    setTextColor(Color.rgb(202, 132, 255))
                }, 0, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(5) })
                responseTile
            }
            tiles.chunked(columns).forEach { group ->
                val row = horizontal().apply { weightSum = columns.toFloat() }
                group.forEach { tile ->
                    row.addView(tile, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                        setMargins(dp(2), dp(3), dp(2), dp(3))
                    })
                }
                repeat(columns - group.size) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(44), 1f))
                }
                list.addView(row)
            }
            scroll.addView(list)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        addBack(root, Screen.KEYBOARD)
    }

    private fun showPlaceholder(root: LinearLayout, heading: String, message: String, back: Screen = Screen.KEYBOARD) {
        addHeading(root, heading)
        val note = TextView(this).apply {
            text = message
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        root.addView(note, LinearLayout.LayoutParams(-1, dp(52)))
        addBack(root, back)
    }

    private fun addHeading(root: LinearLayout, value: String) {
        val heading = TextView(this).apply {
            text = value
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        root.addView(heading, LinearLayout.LayoutParams(-1, dp(24)))
    }

    private fun addSpecTargetTile(root: LinearLayout, label: String, id: String, action: () -> Unit) {
        val tile = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(Color.rgb(27, 65, 82))
                setStroke(dp(1), Color.rgb(76, 190, 224))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        val idText = TextView(this).apply {
            text = id
            textSize = 25f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(120, 205, 224))
            alpha = 0.42f
        }
        tile.addView(idText, FrameLayout.LayoutParams(-1, -1))
        val labelText = TextView(this).apply {
            text = label
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(235, 250, 255))
            setShadowLayer(dp(2).toFloat(), 0f, 0f, Color.rgb(12, 24, 32))
            setPadding(dp(4), 0, dp(4), 0)
        }
        tile.addView(labelText, FrameLayout.LayoutParams(-1, -1))
        root.addView(tile, LinearLayout.LayoutParams(-1, dp(36)).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        })
    }
    private fun addAction(root: LinearLayout, label: String, azure: Boolean = false, danger: Boolean = false, success: Boolean = false, action: () -> Unit) {
        root.addView(actionTile(label, azure = azure, danger = danger, success = success, action = action), LinearLayout.LayoutParams(-1, dp(34)).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        })
    }

    // Place tiles left-to-right; when a row is full, continue on the next row.
    private fun addActionGrid(root: LinearLayout, items: List<Pair<String, () -> Unit>>, columns: Int = 2) {
        items.chunked(columns).forEach { group ->
            val row = horizontal()
            group.forEach { (label, action) ->
                row.addView(actionTile(label, action = action), weightedParams(1f, 38))
            }
            repeat(columns - group.size) {
                row.addView(View(this), weightedParams(1f, 38))
            }
            root.addView(row)
        }
    }

    private fun addBack(root: LinearLayout, target: Screen) {
        addAction(root, "← Назад") { screen = target; refreshKeyboard() }
    }

    // Compact dark-purple tiles with a subtle violet shell, matching the G Keyboard theme.
    // Shared compact tile for the illustrated category resources.
    private fun iconActionTile(label: String, iconRes: Int, azure: Boolean = false, action: () -> Unit): Button =
        actionTile(label, azure = azure, action = action).apply {
            textSize = 9.5f
            gravity = Gravity.CENTER
            val icon = getDrawable(iconRes)?.mutate()
            icon?.setBounds(0, 0, dp(19), dp(19))
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(2)
            contentDescription = label
        }

    private fun actionTile(label: String, azure: Boolean = false, danger: Boolean = false, success: Boolean = false, muted: Boolean = false, enabled: Boolean = true, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            // Keep touch targets readable and comfortably sized in every panel.
            minHeight = dp(38)
            minimumHeight = dp(38)
            setTextColor(when { muted -> Color.rgb(196, 187, 207); danger -> Color.rgb(255, 224, 224); success -> Color.rgb(220, 255, 225); azure -> Color.rgb(220, 248, 255); else -> Color.rgb(239, 232, 255) })
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(when { muted -> Color.rgb(43, 38, 53); danger -> Color.rgb(83, 31, 48); success -> Color.rgb(25, 72, 43); azure -> Color.rgb(27, 65, 82); else -> Color.rgb(48, 37, 62) })
                setStroke(dp(1), when { muted -> Color.rgb(105, 91, 119); danger -> Color.rgb(232, 75, 75); success -> Color.rgb(72, 190, 105); azure -> Color.rgb(76, 190, 224); else -> Color.rgb(139, 92, 190) })
            }
            elevation = dp(1).toFloat()
            setPadding(dp(4), 0, dp(4), 0)
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.82f
            setOnClickListener { if (enabled) action() else showCommandLevelMissing() }
        }

    private fun horizontal() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private fun t9Enabled(): Boolean =
        getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getBoolean("t9_enabled", false)

    private fun t9PredictionsEnabled(): Boolean =
        getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getBoolean("t9_predictions", false) &&
            (!english || getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getBoolean("t9_english", true)) &&
            (english || getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getBoolean("t9_russian", true))

    private fun currentWord(): String {
        val before = currentInputConnection?.getTextBeforeCursor(48, 0)?.toString().orEmpty()
        return before.takeLastWhile { it.isLetter() }
    }

    @Volatile private var personalWordsCache: Set<String> = emptySet()
    @Volatile private var russianIndex: List<String> = russianWords
    @Volatile private var englishIndex: List<String> = englishWords
    private val t9Prefs by lazy { getSharedPreferences("gkeyboard_settings", MODE_PRIVATE) }
    private val t9Listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "t9_personal_words") reloadT9Cache()
    }

    override fun onCreate() {
        super.onCreate()
        t9Prefs.registerOnSharedPreferenceChangeListener(t9Listener)
        observerPrefs.registerOnSharedPreferenceChangeListener(observerPrefsListener)
        reloadT9Cache()
        registerAntiMpCommandReceiver()
    }

    override fun onDestroy() {
        unregisterAntiMpCommandReceiver()
        t9Prefs.unregisterOnSharedPreferenceChangeListener(t9Listener)
        observerPrefs.unregisterOnSharedPreferenceChangeListener(observerPrefsListener)
        observerHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun reloadT9Cache() {
        personalWordsCache = t9Prefs.getStringSet("t9_personal_words", emptySet()).orEmpty()
            .map { it.trim().lowercase() }
            .filter { it.length <= 64 && Regex("""[\p{L}]+(?:[- ][\p{L}]+)*""").matches(it) }.toSet()
        russianIndex = (russianWords + personalWordsCache.filter { it.any { ch -> ch in 'а'..'я' || ch == 'ё' } }).distinct()
        englishIndex = (englishWords + personalWordsCache.filter { it.any { ch -> ch in 'a'..'z' } }).distinct()
    }

    private fun suggestionsFor(prefix: String): List<String> {
        if (prefix.length < 2 || !prefix.all { it.isLetter() }) return emptyList()
        val normalized = prefix.lowercase()
        val candidates = if (english) englishIndex else russianIndex
        return candidates.asSequence().map { word ->
            val distance = if (word.startsWith(normalized)) 0
                else if (normalized.length >= 4 && kotlin.math.abs(word.length - normalized.length) <= 1)
                    editDistance(normalized, word.lowercase()) else 2
            word to distance
        }.filter { (word, distance) ->
            word.startsWith(normalized) ||
                (normalized.length >= 4 && distance == 1 && kotlin.math.abs(word.length - normalized.length) <= 1)
        }.sortedWith(compareBy<Pair<String, Int>> { it.second }.thenBy { it.first.length })
            .map { it.first }.take(3).toList()
    }

    private fun editDistance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 1) return 2
        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            for (j in b.indices) {
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + if (a[i] == b[j]) 0 else 1
                )
            }
            previous = current
        }
        return previous[b.length]
    }

    private fun addT9Suggestions(root: LinearLayout) {
        if (!t9Enabled() || !t9PredictionsEnabled() || symbols) return
        // Create the suggestions row even when the input is empty. Otherwise
        // suggestionsRow stays null and typing cannot make the row appear later.
        val row = horizontal()
        // Reserve the suggestion strip's height from the first layout pass.
        // Showing predictions must not push the letter rows downward.
        row.visibility = View.GONE
        suggestionsRow = row
        root.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(28)
        ))
        updateT9Suggestions()
    }

    private fun updateT9Suggestions() {
        val row = suggestionsRow ?: return
        row.removeAllViews()
        if (!t9Enabled() || !t9PredictionsEnabled() || symbols) {
            setSuggestionsVisible(row, false)
            return
        }
        val word = currentWord()
        val suggestions = suggestionsFor(word)
        if (suggestions.isEmpty()) {
            setSuggestionsVisible(row, false)
            return
        }
        setSuggestionsVisible(row, true)
        suggestions.forEach { suggestion ->
            row.addView(actionTile(suggestion) {
                currentInputConnection?.deleteSurroundingText(word.length, 0)
                val autoSpace = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
                    .getBoolean("t9_autospace", false)
                currentInputConnection?.commitText(suggestion + if (autoSpace) " " else "", 1)
                updateT9Suggestions()
            }, weightedParams(1f, 28))
        }
        repeat(3 - suggestions.size) { row.addView(View(this), weightedParams(1f, 28)) }
    }

    /** Expands the IME upward for predictions: category tiles rise, while the bottom-anchored
     * letter rows keep their screen position because the suggestion strip fills the added height. */
    private fun setSuggestionsVisible(row: LinearLayout, visible: Boolean) {
        val wasVisible = row.visibility == View.VISIBLE
        row.visibility = if (visible) View.VISIBLE else View.GONE
        if (wasVisible == visible || screen != Screen.KEYBOARD) return
        val baseHeight = keyboardBaseHeightPx.takeIf { it > 0 } ?: lastKeyboardHeightPx
        if (baseHeight <= 0) return
        keyboardRoot?.let { root ->
            val params = root.layoutParams ?: return@let
            params.height = baseHeight + if (visible) dp(28) else 0
            root.layoutParams = params
            root.requestLayout()
        }
    }

    private fun updateCharacterButtonLabels() {
        characterButtons.forEach { (button, char) ->
            button.text = if (capsLocked || shiftOnce) char.uppercase() else char.toString()
        }
    }

    private fun addSymbolsAndNumbers(root: LinearLayout) {
        val layout = horizontal()
        val symbolsColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val symbolRows = listOf("@#€%&-+", "*/:;!?' ", "()[]{}\\_\"")
        symbolRows.forEach { chars ->
            val row = horizontal()
            chars.filterNot { it.isWhitespace() }.forEach { char ->
                row.addView(keyButton(char.toString()) {
                    commitKeyboardText(char.toString())
                }, weightedParams(1f, 31))
            }
            symbolsColumn.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(31)
            ).apply { bottomMargin = dp(1) })
        }
        layout.addView(symbolsColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 7f))

        val numbersColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf("123", "456", "7890").forEach { digits ->
            val row = horizontal()
            digits.forEach { digit ->
                row.addView(numberKey(digit), weightedParams(1f, 31))
            }
            numbersColumn.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(31)
            ).apply { bottomMargin = dp(1) })
        }
        layout.addView(numbersColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 3f))
        root.addView(layout)
    }

    private fun numberKey(digit: Char): Button =
        keyButton(digit.toString()) {
            commitKeyboardText(digit.toString())
        }.apply {
            setTextColor(Color.rgb(255, 210, 145))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.rgb(65, 43, 24))
                setStroke(dp(1), Color.rgb(190, 130, 65))
            }
        }

    private fun addCharacterRow(root: LinearLayout, characters: String, includeBackspace: Boolean = false) {
        val row = horizontal()
        characters.forEach { char ->
            val upper = capsLocked || shiftOnce
            row.addView(keyButton(if (upper) char.uppercase() else char.toString()) {
                val value = if (capsLocked || shiftOnce) char.uppercase() else char.toString()
                commitKeyboardText(value)
                if (shiftOnce && !capsLocked) {
                    shiftOnce = false
                    updateCharacterButtonLabels()
                }
            }.also { button -> characterButtons.add(button to char) }, weightedParams(1f, 30))
        }
        if (includeBackspace) {
            row.addView(backspaceButton(), weightedParams(1.1f, 30))
        }
        root.addView(row)
    }

    private fun enterButton(): Button =
        keyButton("↵") { pressEnter() }.apply {
            setTextColor(Color.rgb(225, 247, 255))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.rgb(27, 65, 82))
                setStroke(dp(1), Color.rgb(76, 190, 224))
            }
        }

    private fun backspaceButton(): Button {
        val button = keyButton("⌫") {
            deleteOneCharacter()
            updateT9Suggestions()
        }.apply {
            setTextColor(Color.rgb(255, 225, 230))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.rgb(92, 35, 48))
                setStroke(dp(1), Color.rgb(190, 75, 95))
            }
        }
        button.setOnLongClickListener {
            val repeatDelete = object : Runnable {
                override fun run() {
                    deleteOneCharacter()
                    backspaceHandler.postDelayed(this, 40)
                }
            }
            backspaceRunnable = repeatDelete
            deleteOneCharacter()
            backspaceHandler.postDelayed(repeatDelete, 300)
            true
        }
        button.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                backspaceRunnable?.let { backspaceHandler.removeCallbacks(it) }
                backspaceRunnable = null
            }
            false
        }
        return button
    }

    private fun deleteOneCharacter() {
        if (screen == Screen.COMMAND_INPUT) {
            if (commandInputSecondHint != null && commandInputStep == 1) commandInputSecondValue = commandInputSecondValue.dropLast(1)
            else commandInputValue = commandInputValue.dropLast(1)
            updateCommandInputDisplay()
            return
        }
        val connection = currentInputConnection ?: return
        val selected = connection.getSelectedText(0)
        if (!selected.isNullOrEmpty()) connection.commitText("", 1)
        else connection.deleteSurroundingText(1, 0)
    }

    private fun sendMovementCommand(command: String) {
        // Leave the movement submenu immediately after any movement command.
        screen = Screen.KEYBOARD
        refreshKeyboard()
        sendCommand(command)
    }

    private fun sendCommand(command: String) { sendCommandResult(command) }

    private fun sendCommandResult(command: String): Boolean {
        val token = command.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        val level = listedCommandLevel(token)
        if (level == 0) {
            showCommandLevelMissing()
            return false
        }
        val outgoing = if (level != null && level > currentAdminLevel() && !command.trimStart().startsWith("/a ")) "/a $command" else command
        val connection = currentInputConnection
        if (connection != null) {
            // A command replaces the entire current chat draft, including accidental characters
            // before or after the cursor, instead of being appended to it.
            val before = connection.getTextBeforeCursor(4096, 0)?.length ?: 0
            val after = connection.getTextAfterCursor(4096, 0)?.length ?: 0
            connection.beginBatchEdit()
            try {
                connection.deleteSurroundingText(before, after)
                connection.commitText(outgoing, 1)
            } finally {
                connection.endBatchEdit()
            }
            return pressEnter()
        }
        return false
    }

    private fun pressEnter(): Boolean {
        val connection = currentInputConnection ?: return false
        val before = connection?.getTextBeforeCursor(4096, 0)?.toString().orEmpty()
        val after = connection?.getTextAfterCursor(4096, 0)?.toString().orEmpty()
        val enteredText = (before + after).trimStart()
        val isCommand = enteredText.startsWith("/")
        val isAnsweredReport = Regex("^(?:/a\\s+)?/ans(?:\\s|$)", RegexOption.IGNORE_CASE)
            .containsMatchIn(enteredText)
        if (!isCommand) applyChatModePrefix()
        val downSent = connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        val upSent = connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        if (isAnsweredReport) ActivityStats.recordAnsweredReport(this)
        if (idModeIndicator && isCommand) {
            idModeIndicator = false
            refreshKeyboard()
        }
        return downSent && upSent
    }

    private fun registerAntiMpCommandReceiver() {
        if (antiMpCommandReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_ANTI_MP_SEND) return
                val command = intent.getStringExtra(EXTRA_ANTI_MP_COMMAND).orEmpty()
                val connection = currentInputConnection
                var success = false
                if (command.isNotBlank() && connection != null) {
                    val before = connection.getTextBeforeCursor(4096, 0)?.length ?: 0
                    val after = connection.getTextAfterCursor(4096, 0)?.length ?: 0
                    connection.beginBatchEdit()
                    val inserted = try {
                        connection.deleteSurroundingText(before, after)
                        connection.commitText(command, 1)
                    } finally {
                        connection.endBatchEdit()
                    }
                    if (inserted) success = pressEnter()
                }
                sendBroadcast(Intent(ACTION_ANTI_MP_RESULT).setPackage(packageName)
                    .putExtra(EXTRA_ANTI_MP_COMMAND, command)
                    .putExtra(EXTRA_ANTI_MP_SUCCESS, success))
            }
        }
        antiMpCommandReceiver = receiver
        val filter = IntentFilter(ACTION_ANTI_MP_SEND)
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)
    }

    private fun unregisterAntiMpCommandReceiver() {
        antiMpCommandReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        antiMpCommandReceiver = null
    }

    private fun applyChatModePrefix() {
        val prefix = when (chatMode) {
            ChatMode.OFF -> return
            ChatMode.A -> "/a "
            ChatMode.N -> "/n "
            ChatMode.F -> "/f "
        }
        val connection = currentInputConnection ?: return
        val before = connection.getTextBeforeCursor(4096, 0)?.toString() ?: return
        val after = connection.getTextAfterCursor(4096, 0)?.toString() ?: ""
        val fullText = before + after
        // Slash commands (including /ans, /sp, /id and custom admin commands)
        // must never receive the selected chat-mode prefix.
        if (fullText.isBlank() || fullText.trimStart().startsWith("/") || fullText.startsWith(prefix)) return
        connection.beginBatchEdit()
        try {
            connection.deleteSurroundingText(before.length, after.length)
            connection.commitText(prefix + fullText, 1)
        } finally {
            connection.endBatchEdit()
        }
    }

    private fun updateModeIndicator() {
        modeIndicatorButton?.let { button ->
            val label = if (idModeIndicator) "ID" else when (chatMode) {
                ChatMode.OFF -> "Off"
                ChatMode.A -> "A"
                ChatMode.N -> "N"
                ChatMode.F -> "С"
            }
            button.text = label
            button.contentDescription = "Режим чата: $label"
        }
    }

    private fun showChatModeMenu(anchor: View) {
        chatModePopup?.dismiss()
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(11).toFloat()
                setColor(Color.rgb(35, 29, 43))
                setStroke(dp(1), Color.rgb(194, 145, 62))
            }
        }
        fun addMode(label: String, action: () -> Unit) {
            val selectedLabel = when (chatMode) {
                ChatMode.OFF -> "Off"
                ChatMode.A -> "A"
                ChatMode.N -> "N"
                ChatMode.F -> "С"
            }
            menu.addView(keyButton(label) {
                chatModePopup?.dismiss()
                chatModePopup = null
                action()
            }.apply {
                textSize = 15f
                setTextColor(if (label == selectedLabel) Color.rgb(255, 211, 105) else Color.rgb(239, 235, 248))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(7).toFloat()
                    setColor(if (label == chatMode.name) Color.rgb(74, 51, 20) else Color.rgb(43, 36, 52))
                    setStroke(dp(1), if (label == chatMode.name) Color.rgb(215, 157, 48) else Color.rgb(75, 63, 88))
                }
            }, LinearLayout.LayoutParams(dp(82), dp(35)).apply { bottomMargin = dp(3) })
        }
        addMode("ID") {
            idModeIndicator = true
            updateModeIndicator()
            currentInputConnection?.commitText("/id ", 1)
            english = true
            symbols = false
            shiftOnce = false
            refreshKeyboard()
        }
        addMode("С") { idModeIndicator = false; chatMode = ChatMode.F; updateModeIndicator() }
        addMode("A") { idModeIndicator = false; chatMode = ChatMode.A; updateModeIndicator() }
        addMode("N") { idModeIndicator = false; chatMode = ChatMode.N; updateModeIndicator() }
        addMode("Off") { idModeIndicator = false; chatMode = ChatMode.OFF; updateModeIndicator() }
        val popup = PopupWindow(menu, dp(92), dp(5 * 38 + 12), false).apply {
            isOutsideTouchable = true
            elevation = dp(8).toFloat()
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
            })
        }
        chatModePopup = popup
        val location = IntArray(2)
        anchor.getLocationOnScreen(location)
        popup.showAsDropDown(anchor, -dp(5), -popup.height - anchor.height)
    }


    private fun loadClipboardEntries(): MutableList<ClipboardEntry> {
        val raw = clipboardPrefs.getString("entries", "[]") ?: "[]"
        val result = mutableListOf<ClipboardEntry>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                result.add(ClipboardEntry(item.optString("text"), item.optBoolean("pinned"), item.optLong("timestamp")))
            }
        } catch (_: Exception) { }
        return result
    }

    private fun saveClipboardEntries(entries: List<ClipboardEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject().apply {
                put("text", entry.text); put("pinned", entry.pinned); put("timestamp", entry.timestamp)
            })
        }
        clipboardPrefs.edit().putString("entries", array.toString()).apply()
    }

    private fun loadDeletedClipboardEntries(): MutableSet<String> {
        val raw = clipboardPrefs.getString("deleted_entries", "[]") ?: "[]"
        val deleted = mutableSetOf<String>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim()
                if (value.isNotBlank()) deleted.add(value)
            }
        } catch (_: Exception) { }
        return deleted
    }

    private fun saveDeletedClipboardEntries(entries: Set<String>) {
        val array = JSONArray()
        entries.forEach { array.put(it) }
        clipboardPrefs.edit().putString("deleted_entries", array.toString()).apply()
    }

    private fun capturePrimaryClip(manager: ClipboardManager, fromChange: Boolean = false) {
        try {
            val clip = manager.primaryClip ?: return
            val copied = mutableListOf<String>()
            for (index in 0 until clip.itemCount) {
                val value = clip.getItemAt(index).coerceToText(this)?.toString()?.trim().orEmpty()
                if (value.isNotBlank() && value !in copied) copied.add(value)
            }
            if (copied.isEmpty()) return
            // Keep the stale system clipboard from restoring history after an explicit clear.
            val snapshot = copied.joinToString("\u001f")
            val ignoredSnapshot = clipboardPrefs.getString("cleared_clip_snapshot", null)
            if (fromChange) {
                clipboardPrefs.edit().remove("cleared_clip_snapshot").apply()
            } else if (ignoredSnapshot != null && ignoredSnapshot == snapshot) {
                return
            } else if (ignoredSnapshot != null) {
                clipboardPrefs.edit().remove("cleared_clip_snapshot").apply()
            }

            // A removed entry stays suppressed while it remains in Android's system
            // clipboard. Copying that same text again creates a clipboard-change event
            // and intentionally makes it eligible for history again.
            val deletedEntries = loadDeletedClipboardEntries()
            if (fromChange) {
                copied.forEach { deletedEntries.remove(it) }
                saveDeletedClipboardEntries(deletedEntries)
            }
            val acceptedCopies = copied.filterNot { it in deletedEntries }
            if (acceptedCopies.isEmpty()) return

            val entries = loadClipboardEntries()
            val now = System.currentTimeMillis()
            acceptedCopies.asReversed().forEach { value ->
                val pinned = entries.any { it.text == value && it.pinned }
                entries.removeAll { it.text == value }
                entries.add(0, ClipboardEntry(value, pinned, now))
            }
            val pinnedEntries = entries.filter { it.pinned }.distinctBy { it.text }
            val recentEntries = entries.filterNot { it.pinned }.distinctBy { it.text }.take(50)
            saveClipboardEntries(pinnedEntries + recentEntries)
        } catch (_: SecurityException) { }
          catch (_: Exception) { }
    }

    private fun startClipboardMonitoring() {
        if (clipboardListener != null) return
        val manager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        capturePrimaryClip(manager)
        val listener = ClipboardManager.OnPrimaryClipChangedListener { capturePrimaryClip(manager, fromChange = true) }
        clipboardListener = listener
        manager.addPrimaryClipChangedListener(listener)
    }

    private fun stopClipboardMonitoring() {
        val listener = clipboardListener ?: return
        val manager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        try { manager.removePrimaryClipChangedListener(listener) } catch (_: Exception) { }
        clipboardListener = null
    }

    private fun showClipboardPopup() {
        clipboardScreenVisible = !clipboardScreenVisible
        if (clipboardScreenVisible) showingPinnedClipboard = true
        refreshKeyboard()
    }

    private fun showClipboardConfirmation(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit) {
        clipboardConfirmPopup?.dismiss()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(Color.rgb(29, 18, 39))
                setStroke(dp(1), Color.rgb(190, 65, 130))
            }
        }
        panel.addView(TextView(this).apply {
            text = title; textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.rgb(245, 225, 245))
        })
        panel.addView(TextView(this).apply {
            text = message; textSize = 14f
            setTextColor(Color.LTGRAY); setPadding(0, dp(9), 0, dp(14))
        })
        val buttons = horizontal()
        buttons.addView(actionTile("Отмена") {
            clipboardConfirmPopup?.dismiss(); clipboardConfirmPopup = null
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(5) })
        buttons.addView(actionTile(confirmLabel, danger = true) {
            clipboardConfirmPopup?.dismiss(); clipboardConfirmPopup = null
            onConfirm()
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(5) })
        panel.addView(buttons)
        val popup = PopupWindow(panel, (resources.displayMetrics.widthPixels - dp(40)).coerceAtLeast(dp(240)), -2, false).apply {
            // Keep the IME window focused; a focusable confirmation popup makes Android
            // briefly hide and recreate the keyboard when the popup is dismissed.
            isFocusable = false
            isOutsideTouchable = true
            elevation = dp(12).toFloat()
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT) })
        }
        clipboardConfirmPopup = popup
        popup.showAtLocation(keyboardRoot, Gravity.CENTER, 0, 0)
    }

    private fun renderClipboardPanel(root: LinearLayout) {
        
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(7), dp(7), dp(7), dp(7))
        root.gravity = Gravity.NO_GRAVITY
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(15, 13, 23), Color.rgb(25, 19, 35), Color.rgb(12, 11, 18))).apply { setStroke(dp(1), Color.rgb(75, 54, 98)); cornerRadius = dp(14).toFloat() }
        val panel = (root.getChildAt(0) as? LinearLayout) ?: LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(5), dp(3), dp(5), dp(3))
            background = GradientDrawable().apply { cornerRadius = dp(11).toFloat(); setColor(Color.rgb(19, 13, 29)); setStroke(dp(1), Color.rgb(155, 91, 211)) }
        }
        panel.removeAllViews()
        val header = horizontal()
        header.addView(TextView(this).apply { text = "▤  Буфер обмена"; textSize = 15f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(Color.rgb(231, 218, 248)); gravity = Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, dp(32), 1f))
        header.addView(actionTile("✕") { clipboardScreenVisible = false; refreshKeyboard() }, LinearLayout.LayoutParams(dp(42), dp(30)))
        panel.addView(header)
        val tabs = horizontal()
        tabs.addView(actionTile("История") { showingPinnedClipboard = false; keyboardRoot?.let { renderClipboardPanel(it) } }, LinearLayout.LayoutParams(0, dp(32), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(3)) })
        tabs.addView(actionTile("Закреплённые") { showingPinnedClipboard = true; keyboardRoot?.let { renderClipboardPanel(it) } }, LinearLayout.LayoutParams(0, dp(32), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(3)) })
        panel.addView(tabs)
        val all = loadClipboardEntries()
        val entries = if (showingPinnedClipboard) all.filter { it.pinned } else all.filterNot { it.pinned }
        val scroll = android.widget.ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (entries.isEmpty()) {
            list.addView(TextView(this).apply { text = if (showingPinnedClipboard) "Закреплённых записей пока нет." else "История пока пуста. Скопируйте текст."; textSize = 13f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER; setPadding(dp(8), dp(12), dp(8), dp(12)) })
        } else entries.forEach { entry ->
            val card = horizontal().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(2), dp(3), dp(2))
                background = GradientDrawable().apply {
                    cornerRadius = dp(7).toFloat()
                    setColor(Color.rgb(39, 29, 51))
                    setStroke(dp(1), Color.rgb(83, 61, 108))
                }
            }
            card.addView(TextView(this).apply {
                text = entry.text
                textSize = 12f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), dp(2), dp(5), dp(2))
                setOnClickListener {
                    currentInputConnection?.commitText(entry.text, 1)
                    clipboardScreenVisible = false
                    refreshKeyboard()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(actionTile(if (entry.pinned) "◆" else "◇") {
                val latest = loadClipboardEntries()
                val index = latest.indexOfFirst { it.text == entry.text }
                if (index >= 0) latest[index] = latest[index].copy(pinned = !entry.pinned)
                saveClipboardEntries(latest)
                keyboardRoot?.let { renderClipboardPanel(it) }
            }, LinearLayout.LayoutParams(dp(34), dp(28)))
            card.addView(actionTile("×", danger = true) {
                showClipboardConfirmation("Удалить запись?", "Эта запись будет удалена из буфера обмена.", "Удалить") {
                    val deletedEntries = loadDeletedClipboardEntries()
                    deletedEntries.add(entry.text)
                    saveDeletedClipboardEntries(deletedEntries)
                    saveClipboardEntries(loadClipboardEntries().filterNot { it.text == entry.text })
                    keyboardRoot?.let { renderClipboardPanel(it) }
                }
            }, LinearLayout.LayoutParams(dp(34), dp(28)))
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(3) })
        }
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = horizontal()
        footer.addView(actionTile("Очистить историю", danger = true) { if (loadClipboardEntries().any { !it.pinned }) showClipboardConfirmation("Очистить историю?", "Все записи истории будут удалены. Закреплённые записи останутся.", "Очистить") { saveClipboardEntries(loadClipboardEntries().filter { it.pinned }); keyboardRoot?.let { renderClipboardPanel(it) } } }, LinearLayout.LayoutParams(0, dp(30), 1f))
        footer.addView(actionTile("Удалить всё", danger = true) { if (loadClipboardEntries().isNotEmpty()) { showClipboardConfirmation("Удалить все записи?", "Будут удалены и история, и закреплённые записи.", "Удалить") {
            val manager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val clip = manager.primaryClip
            val current = mutableListOf<String>()
            if (clip != null) for (index in 0 until clip.itemCount) {
                val value = clip.getItemAt(index).coerceToText(this)?.toString()?.trim().orEmpty()
                if (value.isNotBlank() && value !in current) current.add(value)
            }
            clipboardPrefs.edit().putString("cleared_clip_snapshot", current.joinToString("\u001f")).apply()
            saveClipboardEntries(emptyList())
            keyboardRoot?.let { renderClipboardPanel(it) }
        } } else { android.widget.Toast.makeText(this, "Буфер уже пуст", android.widget.Toast.LENGTH_SHORT).show() } }, LinearLayout.LayoutParams(0, dp(30), 1f))
        panel.addView(footer)
        if (panel.parent == null) root.addView(panel, LinearLayout.LayoutParams(-1, dp(200)))
    }

    private fun weightedParams(weight: Float, heightDp: Int = 34) =
        LinearLayout.LayoutParams(0, dp(heightDp), weight).apply {
            setMargins(dp(1), dp(1), dp(1), dp(1))
        }

    private fun spaceButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 13f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            setTextColor(Color.rgb(205, 196, 220))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(9).toFloat()
                setColor(Color.rgb(35, 31, 46))
                setStroke(dp(1), Color.rgb(61, 51, 78))
            }
            setPadding(dp(3), 0, dp(3), 0)
            setOnClickListener { action() }
        }

    private fun keyButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 17f
            isAllCaps = false
            minHeight = 0
            minimumHeight = 0
            setTextColor(Color.rgb(239, 235, 248))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.rgb(37, 33, 48))
                setStroke(dp(1), Color.rgb(53, 45, 68))
            }
            elevation = dp(1).toFloat()
            setPadding(dp(1), 0, dp(1), 0)
            setOnClickListener { action() }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}