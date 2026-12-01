package com.example.quickcontrols.settings

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.quickcontrols.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Row model for the installed-apps picker. */
data class AppEntry(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    var selected: Boolean = false
)

/**
 * Lists launchable installed apps so the user can add them to the hide list.
 * Package visibility comes from the <queries> block in the manifest, not
 * QUERY_ALL_PACKAGES.
 */
class AppPickerActivity : AppCompatActivity() {

    private lateinit var store: SettingsStore
    private lateinit var adapter: AppPickerAdapter
    private lateinit var progress: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_picker)

        store = SettingsStore(this)
        progress = findViewById(R.id.pb_loading)

        adapter = AppPickerAdapter()
        findViewById<RecyclerView>(R.id.rv_apps).apply {
            layoutManager = LinearLayoutManager(this@AppPickerActivity)
            adapter = this@AppPickerActivity.adapter
        }

        findViewById<Button>(R.id.btn_save_apps).setOnClickListener {
            store.addHiddenApps(adapter.selectedPackages())
            finish()
        }

        loadApps()
    }

    private fun loadApps() {
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val alreadyHidden = store.hiddenApps
            val entries = withContext(Dispatchers.IO) { queryLaunchableApps(alreadyHidden) }
            progress.visibility = View.GONE
            adapter.submit(entries)
        }
    }

    private fun queryLaunchableApps(alreadyHidden: Set<String>): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)

        return resolved
            .asSequence()
            .map { it.activityInfo.applicationInfo }
            .filter { it.packageName != packageName }
            .distinctBy { it.packageName }
            .map { info ->
                AppEntry(
                    packageName = info.packageName,
                    label = packageManager.getApplicationLabel(info).toString(),
                    icon = runCatching { packageManager.getApplicationIcon(info) }.getOrNull(),
                    selected = alreadyHidden.contains(info.packageName)
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }
}
