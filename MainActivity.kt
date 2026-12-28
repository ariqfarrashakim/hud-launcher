package com.minimal.hudlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

class MainActivity : Activity() {

    private lateinit var homeContainer: View
    private lateinit var drawerContainer: View
    private lateinit var textBattery: TextView
    private lateinit var progressBattery: ProgressBar
    private lateinit var textAppCount: TextView
    private lateinit var textEmpty: TextView
    private lateinit var editSearch: EditText
    private lateinit var dividerSearch: View
    private lateinit var recyclerApps: RecyclerView

    private lateinit var appAdapter: AppAdapter
    private lateinit var gestureDetector: GestureDetector
    private lateinit var inputMethodManager: InputMethodManager

    // Cache daftar aplikasi di memori — hanya diperbarui saat install/uninstall
    @Volatile
    private var cachedApps: List<AppEntry> = emptyList()
    private var isDrawerOpen = false
    private var isBatteryReceiverRegistered = false
    private var isPackageReceiverRegistered = false
    private var backCallback: OnBackInvokedCallback? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            intent ?: return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level < 0 || scale <= 0) return

            val pct = (level * 100f / scale).toInt().coerceIn(0, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            textBattery.text = if (isCharging) "BAT $pct% +" else "BAT $pct%"
            textBattery.setTextColor(if (isCharging) COLOR_ICE else COLOR_PRIMARY)
            progressBattery.progress = pct
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_PACKAGE_ADDED ||
                action == Intent.ACTION_PACKAGE_REMOVED ||
                action == Intent.ACTION_PACKAGE_CHANGED
            ) {
                refreshAppCacheAsync()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureSystemBars()
        setContentView(R.layout.activity_main)

        inputMethodManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

        bindViews()
        setupBatteryBarDrawable()
        setupPrimaryDeck()
        setupAppDrawer()
        setupGestures()
        setupBackNavigation()

        registerReceivers()
        refreshAppCacheAsync()
    }

    private fun configureSystemBars() {
        @Suppress("DEPRECATION")
        window.statusBarColor = COLOR_BG
        @Suppress("DEPRECATION")
        window.navigationBarColor = COLOR_BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0 // Memastikan ikon status bar tetap putih terang
    }

    private fun bindViews() {
        homeContainer = findViewById(R.id.homeContainer)
        drawerContainer = findViewById(R.id.drawerContainer)
        textBattery = findViewById(R.id.textBattery)
        progressBattery = findViewById(R.id.progressBattery)
        textAppCount = findViewById(R.id.textAppCount)
        textEmpty = findViewById(R.id.textEmpty)
        editSearch = findViewById(R.id.editSearch)
        dividerSearch = findViewById(R.id.dividerSearch)
        recyclerApps = findViewById(R.id.recyclerApps)
    }

    /**
     * Membuat progress bar horizontal rata tajam 2dp (tanpa sudut bulat bawaan OEM).
     */
    private fun setupBatteryBarDrawable() {
        val track = ColorDrawable(COLOR_BORDER)
        val fill = ClipDrawable(ColorDrawable(COLOR_PRIMARY), Gravity.START, ClipDrawable.HORIZONTAL)
        val layers = LayerDrawable(arrayOf(track, fill))
        layers.setId(0, android.R.id.background)
        layers.setId(1, android.R.id.progress)
        progressBattery.progressDrawable = layers
    }

    private fun setupPrimaryDeck() {
        findViewById<View>(R.id.btnDeck1).setOnClickListener {
            launchPackage(PKG_WHATSAPP, "WHATSAPP")
        }
        findViewById<View>(R.id.btnDeck2).setOnClickListener {
            launchPackage(PKG_INSTAGRAM, "INSTAGRAM")
        }
        findViewById<View>(R.id.btnDeck3).setOnClickListener {
            launchPackage(PKG_YOUTUBE, "YOUTUBE")
        }
        findViewById<View>(R.id.textSwipeHint).setOnClickListener {
            openDrawer()
        }
    }

    private fun setupAppDrawer() {
        appAdapter = AppAdapter { app ->
            closeDrawer()
            launchPackage(app.packageName, app.label)
        }

        recyclerApps.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            setHasFixedSize(true)
            setItemViewCacheSize(24)
            adapter = appAdapter
        }

        findViewById<View>(R.id.btnCloseDrawer).setOnClickListener {
            closeDrawer()
        }

        editSearch.setOnFocusChangeListener { _, hasFocus ->
            dividerSearch.setBackgroundColor(if (hasFocus) COLOR_ICE else COLOR_BORDER)
        }

        editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                filterApps(s?.toString().orEmpty())
            }
        })

        // Tekan tombol Go/Enter untuk langsung membuka hasil paling atas
        editSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                val first = appAdapter.firstItemOrNull()
                if (first != null) {
                    closeDrawer()
                    launchPackage(first.packageName, first.label)
                }
                true
            } else {
                false
            }
        }
    }

    private fun setupGestures() {
        gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = false

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    val startEvent = e1 ?: return false
                    val diffY = e2.y - startEvent.y
                    val diffX = e2.x - startEvent.x

                    // Abaikan geseran horizontal
                    if (abs(diffY) <= abs(diffX)) return false
                    if (abs(diffY) < SWIPE_DISTANCE_PX || abs(velocityY) < SWIPE_VELOCITY_PX) {
                        return false
                    }

                    if (diffY < 0) {
                        // Swipe Up: buka App Drawer jika belum terbuka
                        if (!isDrawerOpen) {
                            openDrawer()
                            return true
                        }
                    } else {
                        // Swipe Down: turunkan notifikasi (Home) atau tutup drawer (di paling atas)
                        if (!isDrawerOpen) {
                            expandNotificationPanel()
                            return true
                        } else if (!recyclerApps.canScrollVertically(-1)) {
                            closeDrawer()
                            return true
                        }
                    }
                    return false
                }
            }
        )
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Deteksi fling global agar swipe tetap responsif meski jari mulai di atas tombol
        if (gestureDetector.onTouchEvent(ev)) {
            val cancelEvent = MotionEvent.obtain(ev)
            cancelEvent.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancelEvent)
            cancelEvent.recycle()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun setupBackNavigation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val callback = OnBackInvokedCallback {
                if (isDrawerOpen) {
                    closeDrawer()
                }
                // Sebagai launcher HOME, tombol Back tidak boleh menutup aplikasi
            }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback
            )
            backCallback = callback
        }
    }

    @Deprecated("Dipertahankan untuk kompatibilitas Android 8–12")
    override fun onBackPressed() {
        if (isDrawerOpen) {
            closeDrawer()
        }
        // Jangan panggil super.onBackPressed() agar Home Launcher tidak keluar
    }

    private fun openDrawer() {
        if (isDrawerOpen) return
        isDrawerOpen = true

        editSearch.setText("")
        filterApps("")
        recyclerApps.scrollToPosition(0)
        drawerContainer.visibility = View.VISIBLE

        // Fokus otomatis & munculkan keyboard terminal
        editSearch.requestFocus()
        editSearch.post {
            inputMethodManager.showSoftInput(editSearch, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun closeDrawer() {
        if (!isDrawerOpen) return
        isDrawerOpen = false

        inputMethodManager.hideSoftInputFromWindow(editSearch.windowToken, 0)
        editSearch.clearFocus()
        drawerContainer.visibility = View.GONE
    }

    private fun filterApps(rawQuery: String) {
        val query = rawQuery.trim()
        val filtered = if (query.isEmpty()) {
            cachedApps
        } else {
            cachedApps.filter { it.label.contains(query, ignoreCase = true) }
        }

        appAdapter.submitList(filtered)
        val countFormatted = filtered.size.toString().padStart(2, '0')
        textAppCount.text = "INDEX // $countFormatted MODULES"
        textEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun refreshAppCacheAsync() {
        val pm = packageManager
        val selfPkg = packageName

        Thread {
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }

            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    mainIntent,
                    android.content.pm.PackageManager.ResolveInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }

            val list = resolved
                .asSequence()
                .filter { it.activityInfo.packageName != selfPkg }
                .map { info ->
                    AppEntry(
                        label = info.loadLabel(pm).toString().trim(),
                        packageName = info.activityInfo.packageName
                    )
                }
                .distinctBy { it.packageName }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
                .toList()

            cachedApps = list

            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    val activeQuery = if (isDrawerOpen) editSearch.text?.toString().orEmpty() else ""
                    filterApps(activeQuery)
                }
            }
        }.start()
    }

    private fun launchPackage(packageName: String, displayLabel: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
        } else {
            Toast.makeText(this, "$displayLabel NOT INSTALLED", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("WrongConstant", "PrivateApi")
    private fun expandNotificationPanel() {
        try {
            val statusBarService = getSystemService("statusbar") ?: return
            val statusBarManager = Class.forName("android.app.StatusBarManager")
            val expandMethod = statusBarManager.getMethod("expandNotificationsPanel")
            expandMethod.invoke(statusBarService)
        } catch (_: Throwable) {
            // Abaikan dengan aman jika OEM membatasi reflection
        }
    }

    private fun registerReceivers() {
        val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryReceiver, batteryFilter, Context.RECEIVER_NOT_EXPORTED)
            registerReceiver(packageReceiver, packageFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(batteryReceiver, batteryFilter)
            registerReceiver(packageReceiver, packageFilter)
        }
        isBatteryReceiverRegistered = true
        isPackageReceiverRegistered = true
    }

    override fun onDestroy() {
        if (isBatteryReceiverRegistered) {
            unregisterReceiver(batteryReceiver)
            isBatteryReceiverRegistered = false
        }
        if (isPackageReceiverRegistered) {
            unregisterReceiver(packageReceiver)
            isPackageReceiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
            backCallback = null
        }
        super.onDestroy()
    }

    companion object {
        private const val PKG_WHATSAPP = "com.whatsapp"
        private const val PKG_INSTAGRAM = "com.instagram.android"
        private const val PKG_YOUTUBE = "com.google.android.youtube"

        private const val SWIPE_DISTANCE_PX = 120f
        private const val SWIPE_VELOCITY_PX = 350f

        private const val COLOR_BG = 0xFF050505.toInt()
        private const val COLOR_PRIMARY = 0xFFF2F2F2.toInt()
        private const val COLOR_BORDER = 0xFF222222.toInt()
        private const val COLOR_ICE = 0xFFD0E8F2.toInt()
    }
}