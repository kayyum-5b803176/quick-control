package com.example.quickcontrols.settings

import android.content.pm.PackageManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.quickcontrols.R

/** Shows the packages currently on the hide list, each with a remove button. */
class HiddenAppsAdapter(
    private val packageManager: PackageManager,
    private val onRemove: (String) -> Unit
) : RecyclerView.Adapter<HiddenAppsAdapter.ViewHolder>() {

    private val items = mutableListOf<String>()

    fun submit(packages: List<String>) {
        items.clear()
        items.addAll(packages)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_hidden_app, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val packageName = items[position]
        holder.bind(packageName)
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon: ImageView = view.findViewById(R.id.iv_app_icon)
        private val label: TextView = view.findViewById(R.id.tv_app_label)
        private val packageLabel: TextView = view.findViewById(R.id.tv_app_package)
        private val remove: ImageButton = view.findViewById(R.id.btn_remove_app)

        fun bind(packageName: String) {
            packageLabel.text = packageName
            try {
                val info = packageManager.getApplicationInfo(packageName, 0)
                label.text = packageManager.getApplicationLabel(info)
                icon.setImageDrawable(packageManager.getApplicationIcon(info))
            } catch (e: PackageManager.NameNotFoundException) {
                // The app was uninstalled while still on the hide list.
                label.text = packageName
                icon.setImageResource(R.drawable.ic_app_placeholder)
            }
            remove.setOnClickListener { onRemove(packageName) }
        }
    }
}
