package com.oledtv.launcher

import android.graphics.Color
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.oledtv.launcher.databinding.ItemSearchResultBinding
import kotlin.math.abs

/**
 * Adaptateur ultra-léger de la modale de recherche OLED :
 * filtre et affiche les apps exclusivement depuis la liste en mémoire sans jamais
 * décoder d'icônes Android ni appeler PackageManager sur le thread UI.
 */
class SearchResultsAdapter(
    private val onAppClick: (LauncherConfig.InstalledApp) -> Unit,
    private val onFocusUpFromTop: () -> Unit
) : RecyclerView.Adapter<SearchResultsAdapter.Holder>() {

    private var items: List<LauncherConfig.InstalledApp> = emptyList()

    fun submit(list: List<LauncherConfig.InstalledApp>) {
        items = list
        notifyDataSetChanged()
    }

    fun firstItemOrNull(): LauncherConfig.InstalledApp? = items.firstOrNull()

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemSearchResultBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position], position)
    }

    inner class Holder(private val b: ItemSearchResultBinding) : RecyclerView.ViewHolder(b.root) {

        fun bind(app: LauncherConfig.InstalledApp, position: Int) {
            val density = b.root.resources.displayMetrics.density
            val radius = 8f * density
            val strokePx = (1f * density).toInt().coerceAtLeast(1)

            val spec = app.matchedSpec
            b.searchItemLabel.text = spec?.label ?: app.label

            if (spec != null) {
                b.searchItemBadge.background = spec.bg.toDrawable(radius, strokePx)
                if (spec.wordmark != null) {
                    b.searchItemIcon.visibility = View.GONE
                    b.searchItemMonogram.visibility = View.VISIBLE
                    b.searchItemMonogram.text = spec.wordmark.take(3)
                } else {
                    b.searchItemMonogram.visibility = View.GONE
                    b.searchItemIcon.visibility = View.VISIBLE
                    b.searchItemIcon.setImageResource(spec.iconRes)
                }
            } else {
                val hue = (abs(app.label.hashCode()) % 360).toFloat()
                val tintColor = Color.HSVToColor(floatArrayOf(hue, 0.42f, 0.72f))
                b.searchItemBadge.background = LauncherConfig.TileBackground.Glass(tintColor)
                    .toDrawable(radius, strokePx)
                b.searchItemIcon.visibility = View.GONE
                b.searchItemMonogram.visibility = View.VISIBLE
                b.searchItemMonogram.text = app.label.take(2).uppercase()
            }

            b.root.setOnClickListener { onAppClick(app) }
            b.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN &&
                    keyCode == KeyEvent.KEYCODE_DPAD_UP &&
                    bindingAdapterPosition == 0
                ) {
                    onFocusUpFromTop()
                    true
                } else {
                    false
                }
            }
            b.root.setOnFocusChangeListener { _, hasFocus ->
                b.searchItemLabel.setTextColor(if (hasFocus) 0xFFFFFFFF.toInt() else 0xCCF4F5F7.toInt())
                b.searchItemAction.visibility = if (hasFocus) View.VISIBLE else View.INVISIBLE
            }
            // État initial propre sur recyclage
            val focused = b.root.isFocused
            b.searchItemLabel.setTextColor(if (focused) 0xFFFFFFFF.toInt() else 0xCCF4F5F7.toInt())
            b.searchItemAction.visibility = if (focused) View.VISIBLE else View.INVISIBLE
        }
    }
}
