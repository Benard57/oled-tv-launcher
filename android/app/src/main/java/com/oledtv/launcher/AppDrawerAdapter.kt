package com.oledtv.launcher

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.oledtv.launcher.databinding.ItemAppTileBinding
import kotlin.math.abs

class AppDrawerAdapter(
    private val onAppClick: (LauncherConfig.InstalledApp) -> Unit
) : RecyclerView.Adapter<AppDrawerAdapter.Holder>() {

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
            val radius = 11f * density
            val strokePx = (1f * density).toInt().coerceAtLeast(1)
            val lp = b.root.layoutParams as RecyclerView.LayoutParams
            lp.bottomMargin = (17f * density).toInt()
            lp.marginEnd = (22f * density).toInt()
            b.root.layoutParams = lp

            b.tileLabel.text = app.label
            val spec = app.matchedSpec
            if (spec != null) {
                b.tileBox.background = spec.bg.toDrawable(radius, strokePx)
                if (spec.wordmark != null) {
                    b.tileIcon.visibility = View.GONE
                    b.tileWordmark.visibility = View.VISIBLE
                    b.tileWordmark.text = formatWordmark(spec.wordmark, spec.wordmarkAccentColor)
                } else {
                    b.tileWordmark.visibility = View.GONE
                    b.tileIcon.visibility = View.VISIBLE
                    b.tileIcon.setImageResource(spec.iconRes)
                    val padH = if (spec.wideIcon) 18 else 30
                    val padV = if (spec.wideIcon) 15 else 27
                    b.tileIcon.setPadding(
                        (padH * density).toInt(), (padV * density).toInt(),
                        (padH * density).toInt(), (padV * density).toInt()
                    )
                }
            } else {
                val hue = (abs(app.label.hashCode()) % 360).toFloat()
                val tintColor = Color.HSVToColor(floatArrayOf(hue, 0.42f, 0.72f))
                b.tileBox.background = LauncherConfig.TileBackground.Glass(tintColor)
                    .toDrawable(radius, strokePx)
                if (app.bannerOrIcon != null) {
                    b.tileWordmark.visibility = View.GONE
                    b.tileIcon.visibility = View.VISIBLE
                    b.tileIcon.setImageDrawable(app.bannerOrIcon)
                    val pad = (16 * density).toInt()
                    b.tileIcon.setPadding(pad, pad, pad, pad)
                } else {
                    b.tileIcon.visibility = View.GONE
                    b.tileWordmark.visibility = View.VISIBLE
                    b.tileWordmark.text = app.label.take(2).uppercase()
                }
            }

            b.root.setOnClickListener { onAppClick(app) }
            b.root.setOnFocusChangeListener { _, hasFocus ->
                val scale = if (hasFocus) 1.05f else 1.0f
                b.tileBox.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
                b.tileLabel.setTextColor(if (hasFocus) 0xFFF4F5F7.toInt() else 0x8CF4F5F7.toInt())
                b.tileBox.isSelected = hasFocus
            }
        }

        private fun formatWordmark(wordmark: String, accentColor: Int?): CharSequence {
            if (accentColor == null) return wordmark
            val plusIdx = wordmark.indexOf('+')
            if (plusIdx < 0) return wordmark
            return SpannableString(wordmark).apply {
                setSpan(
                    ForegroundColorSpan(accentColor),
                    plusIdx,
                    plusIdx + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
    }
}
