package com.example.quickcontrols.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.quickcontrols.R
import com.example.quickcontrols.util.ServiceUtils

/**
 * Plain single-Activity settings screen. Deliberately not part of the accessibility
 * service: the service should stay a thin, auditable surface.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var store: SettingsStore

    private lateinit var statusText: TextView
    private lateinit var writeSettingsStatus: TextView
    private lateinit var modeGroup: RadioGroup
    private lateinit var autoHideSwitch: SwitchCompat
    private lateinit var autoHideSpinner: Spinner
    private lateinit var dragSwitch: SwitchCompat
    private lateinit var edgeSpinner: Spinner
    private lateinit var hiddenAppsList: RecyclerView
    private lateinit var hiddenAppsEmpty: TextView
    private lateinit var adapter: HiddenAppsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        store = SettingsStore(this)

        statusText = findViewById(R.id.tv_service_status)
        writeSettingsStatus = findViewById(R.id.tv_write_settings_status)
        modeGroup = findViewById(R.id.rg_mode)
        autoHideSwitch = findViewById(R.id.sw_auto_hide)
        autoHideSpinner = findViewById(R.id.sp_auto_hide_timeout)
        dragSwitch = findViewById(R.id.sw_sidebar_drag)
        edgeSpinner = findViewById(R.id.sp_sidebar_edge)
        hiddenAppsList = findViewById(R.id.rv_hidden_apps)
        hiddenAppsEmpty = findViewById(R.id.tv_hidden_apps_empty)

        setUpPermissionButtons()
        setUpModeSelector()
        setUpAutoHide()
        setUpSidebarOptions()
        setUpFloatOptions()
        setUpHiddenApps()
    }

    override fun onResume() {
        super.onResume()
        refreshServiceStatus()
        refreshWriteSettingsStatus()
        refreshHiddenApps()
        refreshFloatPositions()
    }

    // ------------------------------------------------------------------ permissions

    private fun setUpPermissionButtons() {
        findViewById<Button>(R.id.btn_open_accessibility).setOnClickListener {
            // There is no API to enable an accessibility service programmatically.
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btn_grant_write_settings).setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun refreshServiceStatus() {
        val enabled = ServiceUtils.isAccessibilityServiceEnabled(this)
        statusText.setText(
            if (enabled) R.string.status_service_enabled else R.string.status_service_disabled
        )
        statusText.setTextColor(
            getColor(if (enabled) R.color.status_ok else R.color.status_warn)
        )
    }

    private fun refreshWriteSettingsStatus() {
        val granted = Settings.System.canWrite(this)
        writeSettingsStatus.setText(
            if (granted) R.string.status_write_granted else R.string.status_write_denied
        )
        writeSettingsStatus.setTextColor(
            getColor(if (granted) R.color.status_ok else R.color.status_warn)
        )
        findViewById<Button>(R.id.btn_grant_write_settings).isEnabled = !granted
    }

    // ------------------------------------------------------------------------ mode

    private fun setUpModeSelector() {
        modeGroup.check(
            when (store.mode) {
                Mode.SIDEBAR -> R.id.rb_mode_sidebar
                Mode.FLOAT -> R.id.rb_mode_float
                Mode.BUTTON -> R.id.rb_mode_button
            }
        )
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            store.mode = when (checkedId) {
                R.id.rb_mode_sidebar -> Mode.SIDEBAR
                R.id.rb_mode_float -> Mode.FLOAT
                else -> Mode.BUTTON
            }
            updateSectionVisibility()
        }
        updateSectionVisibility()
    }

    private fun updateSectionVisibility() {
        findViewById<View>(R.id.section_sidebar).visibility =
            if (store.mode == Mode.SIDEBAR) View.VISIBLE else View.GONE
        findViewById<View>(R.id.section_float).visibility =
            if (store.mode == Mode.FLOAT) View.VISIBLE else View.GONE
    }

    // ----------------------------------------------------------------- float bubble

    private fun setUpFloatOptions() {
        findViewById<Button>(R.id.btn_calibrate_portrait).setOnClickListener {
            startActivity(CalibrationActivity.intent(this, landscape = false))
        }
        findViewById<Button>(R.id.btn_calibrate_landscape).setOnClickListener {
            startActivity(CalibrationActivity.intent(this, landscape = true))
        }
        findViewById<Button>(R.id.btn_reset_portrait).setOnClickListener {
            store.clearFloatPosition(landscape = false)
            refreshFloatPositions()
        }
        findViewById<Button>(R.id.btn_reset_landscape).setOnClickListener {
            store.clearFloatPosition(landscape = true)
            refreshFloatPositions()
        }
    }

    private fun refreshFloatPositions() {
        bindFloatPosition(
            findViewById(R.id.tv_float_portrait),
            getString(R.string.orientation_portrait),
            landscape = false
        )
        bindFloatPosition(
            findViewById(R.id.tv_float_landscape),
            getString(R.string.orientation_landscape),
            landscape = true
        )
    }

    private fun bindFloatPosition(view: TextView, label: String, landscape: Boolean) {
        val position = store.floatPosition(landscape)
        view.text = if (position == null) {
            getString(R.string.float_position_unset, label)
        } else {
            getString(
                R.string.float_position_value,
                label,
                (position.xFraction * 100).toInt(),
                (position.yFraction * 100).toInt()
            )
        }
    }

    // -------------------------------------------------------------------- auto-hide

    private fun setUpAutoHide() {
        autoHideSwitch.isChecked = store.autoHide
        autoHideSpinner.isEnabled = store.autoHide

        autoHideSwitch.setOnCheckedChangeListener { _, checked ->
            store.autoHide = checked
            autoHideSpinner.isEnabled = checked
        }

        autoHideSpinner.adapter = ArrayAdapter.createFromResource(
            this,
            R.array.auto_hide_timeout_labels,
            android.R.layout.simple_spinner_item
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val index = SettingsStore.AUTO_HIDE_OPTIONS
            .indexOfFirst { it == store.autoHideMillis }
            .let { if (it < 0) 1 else it }
        autoHideSpinner.setSelection(index)

        autoHideSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                store.autoHideMillis = SettingsStore.AUTO_HIDE_OPTIONS[pos]
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    // ---------------------------------------------------------------------- sidebar

    private fun setUpSidebarOptions() {
        dragSwitch.isChecked = store.sidebarDraggable
        dragSwitch.setOnCheckedChangeListener { _, checked -> store.sidebarDraggable = checked }

        edgeSpinner.adapter = ArrayAdapter.createFromResource(
            this,
            R.array.sidebar_edge_labels,
            android.R.layout.simple_spinner_item
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        edgeSpinner.setSelection(if (store.sidebarEdge == Edge.LEFT) 0 else 1)
        edgeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val edge = if (pos == 0) Edge.LEFT else Edge.RIGHT
                if (store.sidebarEdge != edge) {
                    store.sidebarEdge = edge
                    // Reset the saved vertical offset so the handle re-centres cleanly.
                    store.sidebarY = -1
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    // ------------------------------------------------------------------ hidden apps

    private fun setUpHiddenApps() {
        adapter = HiddenAppsAdapter(packageManager) { pkg ->
            store.removeHiddenApp(pkg)
            refreshHiddenApps()
        }
        hiddenAppsList.layoutManager = LinearLayoutManager(this)
        hiddenAppsList.adapter = adapter

        findViewById<Button>(R.id.btn_add_hidden_app).setOnClickListener {
            startActivity(Intent(this, AppPickerActivity::class.java))
        }
    }

    private fun refreshHiddenApps() {
        val packages = store.hiddenApps.sorted()
        adapter.submit(packages)
        hiddenAppsEmpty.visibility = if (packages.isEmpty()) View.VISIBLE else View.GONE
        hiddenAppsList.visibility = if (packages.isEmpty()) View.GONE else View.VISIBLE
    }
}
