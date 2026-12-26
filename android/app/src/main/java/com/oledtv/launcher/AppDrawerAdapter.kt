package com.oledtv.launcher

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Handler
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.oledtv.launcher.databinding.ItemAppTileBinding
import java.util.concurrent.ExecutorService
import kotlin.math.abs

/**
 * Adaptateur du tiroir « Toutes les applis » avec chargement paresseux (lazy) et asynchrone
 * des bannières/icônes Android uniquement pour les tuiles réellement affichées, et libération
 * immédiate du cache à la fermeture du tiroir.
 */
class AppDrawerAdapter(
    private val appContext: Context,
    private val iconExecutor: ExecutorService,
    private val mainHandler: Handler,
    private val onAppClick: (LauncherConfig.InstalledApp) -> Unit
) : RecyclerView.Adapter<AppDrawerAdapter.Holder>() {

    companion object {
        private const val MAX_CACHED_ICONS = 36
    }

    private var items: List<LauncherConfig.InstalledApp> = emptyList()
    private var cacheGeneration = 0

    private val iconCache = object : LinkedHashMap<String, Drawable>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Drawable>?): Boolean {
            return size > MAX_CACHED_ICONS
        }
    }
    private val missingIcons = HashSet<String>()
    private val waitingHolders = HashMap<String, MutableList<Holder>>()

    fun submit(list: List<LauncherConfig.InstalledApp>) {
        items = list
        notifyDataSetChanged()
    }

    /**
     * Libère tout le cache d'icônes décodées et vide le pool de vues à la fermeture du tiroir
     * pour restituer le Native Heap immédiatement.
     */
    fun releaseIconCache(recyclerView: RecyclerView? = null) {
        cacheGeneration++
        iconCache.clear()
        missingIcons.clear()
        waitingHolders.clear()
        if (recyclerView != null) {
            for (i in 0 until recyclerView.childCount) {
                val vh = recyclerView.getChildViewHolder(recyclerView.getChildAt(i)) as? Holder
                vh?.unbind()
            }
        }
        if (items.isNotEmpty()) {
            items = emptyList()
            notifyDataSetChanged()
        }
        recyclerView?.recycledViewPool?.clear()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemAppTileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    override fun onViewRecycled(holder: Holder) {
        super.onViewRecycled(holder)
        holder.unbind()
    }

    private fun requestLazyIcon(app: LauncherConfig.InstalledApp, holder: Holder) {
        val pkg = app.packageName
        if (pkg in missingIcons) return
        val existingWaiters = waitingHolders[pkg]
        if (existingWaiters != null) {
            existingWaiters.add(holder)
            return
        }
        waitingHolders[pkg] = mutableListOf(holder)
        val gen = cacheGeneration
        val actName = app.activityName
        iconExecutor.execute {
            if (gen != cacheGeneration) return@execute
            val visual = AppRepository.loadAppVisual(
                context = appContext,
                packageName = pkg,
                activityName = actName,
                computeDominantColor = false
            )
            mainHandler.post {
                val waiters = waitingHolders.remove(pkg) ?: return@post
                if (gen != cacheGeneration) return@post
                val drawable = visual.drawable
                if (drawable != null) {
                    iconCache[pkg] = drawable
                    for (h in waiters) {
                        if (h.boundPackage == pkg) {
                            h.applyThirdPartyDrawable(drawable)
                        }
                    }
                } else {
                    missingIcons.add(pkg)
                }
            }
        }
    }

    inner class Holder(private val b: ItemAppTileBinding) : RecyclerView.ViewHolder(b.root) {

        var boundPackage: String? = null
            private set

        fun unbind() {
            boundPackage = null
            b.tileIcon.setImageDrawable(null)
        }

        fun applyThirdPartyDrawable(drawable: Drawable) {
            val density = b.root.resources.displayMetrics.density
            b.tileWordmark.visibility = View.GONE
            b.tileIcon.visibility = View.VISIBLE
            b.tileIcon.setImageDrawable(drawable)
            val pad = (16 * density).toInt()
            b.tileIcon.setPadding(pad, pad, pad, pad)
        }

        fun bind(app: LauncherConfig.InstalledApp) {
            val density = b.root.resources.displayMetrics.density
            val radius = 11f * density
            val strokePx = (1f * density).toInt().coerceAtLeast(1)
            val lp = b.root.layoutParams as RecyclerView.LayoutParams
            lp.bottomMargin = (17f * density).toInt()
            lp.marginEnd = (22f * density).toInt()
            b.root.layoutParams = lp

            val lowGpu = UiMotion.lowGpuTileMode
            if (lowGpu) {
                b.tileBox.elevation = 0f
                b.tileLabel.setShadowLayer(0f, 0f, 0f, 0)
            }
            b.tileLabel.text = app.label
            val spec = app.matchedSpec
            if (spec != null) {
                boundPackage = null
                b.tileBox.background = spec.bg.toDrawable(radius, strokePx, opaqueLowGpu = lowGpu)
                if (spec.wordmark != null) {
                    b.tileIcon.setImageDrawable(null)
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
                boundPackage = app.packageName
                val hue = (abs(app.label.hashCode()) % 360).toFloat()
                val tintColor = Color.HSVToColor(floatArrayOf(hue, 0.42f, 0.72f))
                b.tileBox.background = LauncherConfig.TileBackground.Glass(tintColor)
                    .toDrawable(radius, strokePx, opaqueLowGpu = lowGpu)
                val cached = iconCache[app.packageName] ?: app.bannerOrIcon
                if (cached != null) {
                    applyThirdPartyDrawable(cached)
                } else {
                    b.tileIcon.setImageDrawable(null)
                    b.tileIcon.visibility = View.GONE
                    b.tileWordmark.visibility = View.VISIBLE
                    b.tileWordmark.text = app.label.take(2).uppercase()
                    requestLazyIcon(app, this)
                }
            }

            b.root.setOnClickListener { onAppClick(app) }
            b.root.setOnFocusChangeListener { _, hasFocus ->
                UiMotion.animateTileFocus(b.tileBox, hasFocus)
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
