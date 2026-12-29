package com.khoryz666.waypoint

import android.Manifest
import android.accounts.AccountManager
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.format.DateFormat
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.khoryz666.waypoint.core.*

class MainActivity : Activity() {
    private lateinit var view: SceneView
    private val app get() = hub.app

    /** Keeps the minutes on screen right. */
    private val minute = object : Runnable {
        override fun run() {
            view.redraw(false)
            hub.main.postDelayed(this, if (talking || app.state.tinyEnd != null) 1_000 else MINUTE - app.now % MINUTE + 50)
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        hub.activity = this
        view = SceneView(this, app)
        view.systemUiVisibility = view.systemUiVisibility or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        setContentView(view)
        if (saved == null) follow(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    private fun follow(i: Intent) {
        if (!app.state.welcomed) return
        when (i.getStringExtra("open")) {
            "week" -> { app.go(Route.Today); app.go(Route.Past(Span.WEEK, 0)) }
            "night" -> { app.go(Route.Today); app.fixNight(); Notes.clearNight(this) }
        }
        redraw()
    }

    override fun onResume() {
        super.onResume()
        hub.activity = this
        val found = Phone.apps(this, app.state.apps)
        if (found.toSet() != app.state.apps.toSet()) app.set(app.state.copy(apps = found))
        Beat.start(this)
        hub.beat()
        hub.main.post(minute)
    }

    override fun onPause() {
        hub.main.removeCallbacks(minute)
        super.onPause()
    }

    override fun onDestroy() {
        if (hub.activity === this) hub.activity = null
        super.onDestroy()
    }

    private val talking get() = app.toast.let { it != null && app.now < it.until }

    fun redraw() {
        view.redraw()
        if (talking) { hub.main.removeCallbacks(minute); hub.main.postDelayed(minute, 1_000) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (app.back()) redraw() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // Dialogs come from Android, so they look and read the way people know.

    fun pickTime(minute: Int, done: (Int) -> Unit) {
        TimePickerDialog(this, { _, h, m -> done(h * 60 + m); redraw() }, minute / 60, minute % 60, DateFormat.is24HourFormat(this)).show()
    }

    fun askText(title: String, done: (String) -> Unit) {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            hint = "Physics"
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(field) }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Add") { _, _ -> done(field.text.toString()); redraw() }
            .setNegativeButton("Cancel", null).create()
        field.setOnEditorActionListener { _, _, _ -> done(field.text.toString()); dialog.dismiss(); redraw(); true }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        field.requestFocus()
    }

    fun confirm(title: String, text: String, button: String, done: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text)
            .setPositiveButton(button) { _, _ -> done(); redraw() }
            .setNegativeButton("Cancel", null).show()
    }

    fun choose(title: String, all: List<String>, done: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(all.toTypedArray()) { _, i -> done(i); redraw() }
            .setNegativeButton("Cancel", null).show()
    }

    // Permissions: notifications first, then usage access

    fun askAccess() {
        val notes = "android.permission.POST_NOTIFICATIONS"
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(notes) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(notes), 1)
        else openUsage()
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, results: IntArray) {
        hub.show()
        openUsage()
    }

    /**
     * Android 13+ may keep usage access off for apps installed from a file. Allow restricted settings only shows up
     * in App info once someone tried the switch and saw Android's Restricted setting dialog, so usage access comes first.
     */
    private val sideloaded get() = Build.VERSION.SDK_INT >= 33 &&
        packageManager.getInstallSourceInfo(packageName).packageSource.let { it == PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE || it == PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE }

    private fun openUsage() {
        if (hub.hasAccess) askBattery() else openUsagePage()
    }

    /** Named again on the page itself, where people look for it. */
    private fun guide(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    @Suppress("DEPRECATION")
    private fun openUsagePage() {
        val page = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        try { startActivityForResult(Intent(page).setData(Uri.parse("package:$packageName")), USAGE) } catch (e: RuntimeException) {
            try { startActivityForResult(page, USAGE) } catch (e: RuntimeException) { app.say("Open usage access in Settings"); return redraw() }
        }
        guide("Turn on usage access for Waypoint")
    }

    @Suppress("DEPRECATION")
    private fun askRestricted() {
        AlertDialog.Builder(this).setTitle("Usage access is still off")
            .setMessage("If Android said Restricted setting, open App info, tap ⋮ at the top right, then Allow restricted settings. Then come back.")
            .setPositiveButton("Open App info") { _, _ ->
                try {
                    startActivityForResult(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")), RESTRICTED)
                    guide("Tap ⋮, then Allow restricted settings")
                } catch (e: RuntimeException) { openUsagePage() }
            }
            .setNegativeButton("Try again") { _, _ -> openUsagePage() }
            .show()
    }

    /** Last in line: without it, Android may not let the card and the nudges come back after it stopped the app. */
    private fun askBattery() {
        if (getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (e: RuntimeException) { /* Some phones lack the page. */ }
    }

    // Accounts and files

    fun chooseAccount() {
        @Suppress("DEPRECATION")
        startActivityForResult(AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null), ACCOUNT)
    }

    fun chooseExport() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, "waypoint.csv")
        try {
            @Suppress("DEPRECATION") startActivityForResult(i, EXPORT)
        } catch (e: RuntimeException) { app.say("No app can save files"); redraw() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        // Usage access answers with no result. Only go on once it was given.
        if (code == USAGE) { if (hub.hasAccess) askBattery() else if (sideloaded) askRestricted(); return }
        if (code == RESTRICTED) return openUsagePage()
        if (result != RESULT_OK || data == null) return
        if (code == ACCOUNT) {
            val name = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) ?: return
            Drive.begin(hub, this, name)
        } else if (code == EXPORT) {
            val uri = data.data ?: return
            val text = Csv.of(app.state.log, app.state.apps, app.zone())
            try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
                app.say("Exported")
            } catch (e: Exception) {
                app.say("Could not save the file")
            }
            redraw()
        }
    }

    private companion object {
        const val ACCOUNT = 1
        const val EXPORT = 2
        const val USAGE = 3
        const val RESTRICTED = 4
    }
}
