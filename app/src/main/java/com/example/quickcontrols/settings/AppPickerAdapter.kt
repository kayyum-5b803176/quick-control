package com.example.quickcontrols.settings

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.quickcontrols.R

/** Multi-select list of installed apps. */
class AppPickerAdapter : RecyclerView.Adapter<AppPickerAdapter.ViewHolder>() {

    private val items = mutableListOf<AppEntry>()

    fun submit(entries: List<AppEntry>) {
        items.clear()
        items.addAll(entries)
        notifyDataSetChanged()
    }

    fun selectedPackages(): List<String> = items.filter { it.selected }.map { it.packageName }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_choice, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val icon: ImageView = view.findViewById(R.id.iv_app_icon)
        private val label: TextView = view.findViewById(R.id.tv_app_label)
        private val packageLabel: TextView = view.findViewById(R.id.tv_app_package)
        private val checkBox: CheckBox = view.findViewById(R.id.cb_app_selected)

        fun bind(entry: AppEntry) {
            label.text = entry.label
            packageLabel.text = entry.packageName
            if (entry.icon != null) {
                icon.setImageDrawable(entry.icon)
            } else {
                icon.setImageResource(R.drawable.ic_app_placeholder)
            }

            checkBox.setOnCheckedChangeListener(null)
            checkBox.isChecked = entry.selected
            checkBox.setOnCheckedChangeListener { _, checked -> entry.selected = checked }

            itemView.setOnClickListener { checkBox.isChecked = !checkBox.isChecked }
        }
    }
}
