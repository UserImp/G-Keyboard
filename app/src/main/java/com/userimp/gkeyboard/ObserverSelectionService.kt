package com.userimp.gkeyboard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min

/** User-positioned chat-area guide. Border is non-touchable; only handles/buttons receive touches. */
class ObserverSelectionService : Service() {
    private lateinit var wm: WindowManager
    private var border: BorderView? = null
    private val handles = mutableListOf<View>()
    private var confirm: TextView? = null
        private var left = 40
    private var top = 180
    private var right = 760
    private var bottom = 520
    private var startX = 0f
    private var startY = 0f
    private var startL = 0
    private var startT = 0
    private var activeCorner = -1

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = getSharedPreferences("ksg_observer", MODE_PRIVATE)
        left = p.getInt("forms_region_left", 40); top = p.getInt("forms_region_top", 40)
        right = p.getInt("forms_region_right", min(760, resources.displayMetrics.widthPixels - 24))
        bottom = p.getInt("forms_region_bottom", min(260, resources.displayMetrics.heightPixels - 100))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            startForeground(NOTIFICATION_ID, buildNotification())
            showSelection()
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val channel = "ksg_observer_selection"
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(channel, "Выбор области чата", NotificationManager.IMPORTANCE_LOW))
        }
        return if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_observer).setContentTitle("KSG Keyboard · Формы")
            .setContentText("Настройка области форм").setOngoing(true).build()
        else @Suppress("DEPRECATION") (Notification.Builder(this)
            .setSmallIcon(R.drawable.ic_observer).setContentTitle("KSG Keyboard · Наблюдатель")
            .setContentText("Настройка области игрового чата").setOngoing(true).build())
    }

    private fun lp(w: Int, h: Int, x: Int, y: Int, touchable: Boolean): WindowManager.LayoutParams =
        WindowManager.LayoutParams(w, h, if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; this.x = x; this.y = y }

    private fun showSelection() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разреши KSG Keyboard показывать окна поверх приложений", Toast.LENGTH_LONG).show()
            stopSelf(); return
        }
        removeViews()
        border = BorderView().also { wm.addView(it, lp(right-left, bottom-top, left, top, true)) }
        val points = listOf(left to top, right to top, left to bottom, right to bottom)
        points.forEachIndexed { index, point ->
            val v = TextView(this).apply {
                text = ""; textSize = 1f; gravity = Gravity.CENTER
                setBackgroundColor(Color.TRANSPARENT)
                setOnTouchListener { view, e -> handleTouch(index, view, e) }
            }
            handles.add(v); wm.addView(v, lp(48,48,point.first-24,point.second-24,true))
        }
        confirm = TextView(this).apply {
            text = "✓  СОХРАНИТЬ"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setBackgroundColor(Color.rgb(45,135,75))
            setOnClickListener {
                getSharedPreferences("ksg_observer", MODE_PRIVATE).edit()
                    .putInt("forms_region_left",left).putInt("forms_region_top",top)
                    .putInt("forms_region_right",right).putInt("forms_region_bottom",bottom)
                    .putBoolean("forms_region_configured",true).apply()
                sendBroadcast(Intent(ACTION_REGION_SAVED).setPackage(packageName))
                Toast.makeText(this@ObserverSelectionService,"Область чата сохранена",Toast.LENGTH_SHORT).show()
                removeViews(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
            }
        }
        wm.addView(confirm, lp(170,48,right-170,bottom+12,true))
        updateGeometry()
    }

    private fun handleTouch(index:Int, view:View, e:MotionEvent):Boolean {
        when(e.action) {
            MotionEvent.ACTION_DOWN -> { activeCorner=index; startX=e.rawX; startY=e.rawY; return true }
            MotionEvent.ACTION_MOVE -> {
                val dx=(e.rawX-startX).toInt(); val dy=(e.rawY-startY).toInt()
                when(index) {
                    0 -> { left=min(right-120,max(0,left+dx)); top=min(bottom-90,max(0,top+dy)) }
                    1 -> { right=max(left+120,min(resources.displayMetrics.widthPixels,right+dx)); top=min(bottom-90,max(0,top+dy)) }
                    2 -> { left=min(right-120,max(0,left+dx)); bottom=max(top+90,min(resources.displayMetrics.heightPixels,bottom+dy)) }
                    3 -> { right=max(left+120,min(resources.displayMetrics.widthPixels,right+dx)); bottom=max(top+90,min(resources.displayMetrics.heightPixels,bottom+dy)) }
                }
                startX=e.rawX; startY=e.rawY; updateGeometry(); return true
            }
            MotionEvent.ACTION_UP -> { activeCorner=-1; return true }
        }; return true
    }

    private fun moveTouch(view:View,e:MotionEvent):Boolean {
        when(e.action) {
            MotionEvent.ACTION_DOWN -> { startX=e.rawX; startY=e.rawY; startL=left; startT=top; return true }
            MotionEvent.ACTION_MOVE -> {
                val dx=(e.rawX-startX).toInt(); val dy=(e.rawY-startY).toInt()
                val w=right-left; val h=bottom-top
                left=(startL+dx).coerceIn(0,max(0,resources.displayMetrics.widthPixels-w)); top=(startT+dy).coerceIn(0,max(0,resources.displayMetrics.heightPixels-h))
                right=left+w; bottom=top+h; updateGeometry(); return true
            }
            MotionEvent.ACTION_UP -> return true
        }; return true
    }

    private fun updateGeometry() {
        border?.let { (it.layoutParams as WindowManager.LayoutParams).also { p -> p.x=left;p.y=top;p.width=right-left;p.height=bottom-top; wm.updateViewLayout(it,p) }; it.invalidate() }
        val pts=listOf(left to top,right to top,left to bottom,right to bottom)
        handles.forEachIndexed { i,v -> (v.layoutParams as WindowManager.LayoutParams).also { it.x=pts[i].first-24;it.y=pts[i].second-24;wm.updateViewLayout(v,it) } }
        
        confirm?.let { (it.layoutParams as WindowManager.LayoutParams).also { p -> p.x=right-170;p.y=min(resources.displayMetrics.heightPixels-55,bottom+12);wm.updateViewLayout(it,p) } }
    }

    private fun removeViews() {
        (handles + listOfNotNull(border,confirm)).forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        handles.clear(); border=null; confirm=null
    }
    override fun onDestroy() { removeViews(); super.onDestroy() }
    override fun onBind(intent:Intent?):IBinder?=null

    private inner class BorderView:View(this) {
        private val paint=Paint(3).apply { color=Color.rgb(190,120,255);style=Paint.Style.STROKE;strokeWidth=dp(3).toFloat() }
        private var downX=0f
        private var downY=0f
        private var initialLeft=0
        private var initialTop=0
        override fun onDraw(c:Canvas) { super.onDraw(c); c.drawRect(dp(2).toFloat(),dp(2).toFloat(),width-dp(2).toFloat(),height-dp(2).toFloat(),paint) }
        override fun onTouchEvent(e:MotionEvent):Boolean {
            when(e.action) {
                MotionEvent.ACTION_DOWN -> { downX=e.rawX; downY=e.rawY; initialLeft=left; initialTop=top; return true }
                MotionEvent.ACTION_MOVE -> {
                    val w=right-left; val h=bottom-top
                    left=(initialLeft+(e.rawX-downX).toInt()).coerceIn(0,(resources.displayMetrics.widthPixels-w).coerceAtLeast(0))
                    top=(initialTop+(e.rawY-downY).toInt()).coerceIn(0,(resources.displayMetrics.heightPixels-h).coerceAtLeast(0))
                    right=left+w; bottom=top+h; updateGeometry(); return true
                }
                MotionEvent.ACTION_UP -> return true
            }
            return true
        }
        private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()
    }
    companion object { const val ACTION_START="com.userimp.gkeyboard.OBSERVER_SELECT_REGION"; const val ACTION_REGION_SAVED="com.userimp.gkeyboard.FORMS_REGION_SAVED"; private const val NOTIFICATION_ID=8241 }
}