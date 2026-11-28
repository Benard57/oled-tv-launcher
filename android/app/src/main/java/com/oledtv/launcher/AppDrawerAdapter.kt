package com.oledtv.launcher

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.oledtv.launcher.databinding.ItemAppTileBinding

class AppDrawerAdapter(
    private val onAppClick: (LauncherConfig.InstalledApp) -> Unit
) : RecyclerView.Adapter<AppDrawerAdapter.Holder>() {

    companion object {
        const val CARD_CORNER_DP = 14f
        const val CARD_FILL_COLOR = 0xCC161822.toInt()
        const val CARD_BORDER_COLOR = 0x26FFFFFF

        fun createUniformCardDrawable(density: Float): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = CARD_CORNER_DP * density
                setColor(CARD_FILL_COLOR)
                setStroke((1f * density).toInt().coerceAtLeast(1), CARD_BORDER_COLOR)
            }
    }

    private var items: List<LauncherConfig.InstalledApp> = emptyList()

    fun submit(list: List<LauncherConfig.InstalledApp>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemAppTileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    inner class Holder(private val b: ItemAppTileBinding) : RecyclerView.ViewHolder(b.root) {

        fun bind(app: LauncherConfig.InstalledApp) {
            val density = b.root.resources.displayMetrics.density
            val lp = b.root.layoutParams as RecyclerView.LayoutParams
            lp.bottomMargin = (17f * density).toInt()
            lp.marginEnd = (22f * density).toInt()
            b.root.layoutParams = lp

            // Carte uniforme sombre translucide #CC161822 + bordure #26FFFFFF + coins arrondis 14dp
            b.tileBox.background = createUniformCardDrawable(density)
            b.tileBox.clipToOutline = true
            b.tileLabel.text = app.label

            val spec = app.matchedSpec
            if (spec != null) {
                if (spec.wordmark != null) {
                    b.tileIcon.visibility = View.GONE
                    b.tileWordmark.visibility = View.VISIBLE
                    b.tileWordmark.text = spec.wordmark
                } else {
                    b.tileWordmark.visibility = View.GONE
                    b.tileIcon.visibility = View.VISIBLE
                    b.tileIcon.setImageResource(spec.iconRes)
                    val padH = if (spec.wideIcon) 18 else 28
                    val padV = if (spec.wideIcon) 15 else 24
                    b.tileIcon.setPadding(
                        (padH * density).toInt(), (padV * density).toInt(),
                        (padH * density).toInt(), (padV * density).toInt()
                    )
                }
            } else if (app.bannerOrIcon != null) {
                b.tileWordmark.visibility = View.GONE
                b.tileIcon.visibility = View.VISIBLE
                b.tileIcon.setImageDrawable(app.bannerOrIcon)
                val pad = (14 * density).toInt()
                b.tileIcon.setPadding(pad, pad, pad, pad)
            } else {
                b.tileIcon.visibility = View.GONE
                b.tileWordmark.visibility = View.VISIBLE
                b.tileWordmark.text = app.label.take(2).uppercase()
            }

            b.root.setOnClickListener { onAppClick(app) }
            b.root.setOnFocusChangeListener { _, hasFocus ->
                val scale = if (hasFocus) 1.05f else 1.0f
                b.tileBox.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
                b.tileLabel.setTextColor(if (hasFocus) 0xFFF4F5F7.toInt() else 0x8CF4F5F7.toInt())
                b.tileBox.isSelected = hasFocus
            }
        }
    }
}
