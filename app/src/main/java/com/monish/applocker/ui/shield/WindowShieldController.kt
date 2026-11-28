package com.monish.applocker.ui.shield

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap

/**
 * 全屏遮挡盾。
 *
 * 检测到被锁应用后第一时间 addView，纯 View 实现（预构建、无 Compose 首帧成本），
 * 保证在被锁应用内容上屏前尽可能快遮挡；随后 UnlockActivity 就绪后移除。
 * 需要 SYSTEM_ALERT_WINDOW 权限。
 */
class WindowShieldController(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var shieldView: ShieldView? = null

    @Volatile
    private var showing: Boolean = false

    fun isShowing(): Boolean = showing

    fun show(packageName: String, label: String, onClick: () -> Unit) {
        if (!Settings.canDrawOverlays(context) || windowManager == null) return
        runOnMain {
            if (showing && shieldView != null) {
                shieldView?.bind(packageName, label)
                shieldView?.setOnClickListener { onClick() }
                return@runOnMain
            }
            val view = ShieldView(context).apply {
                bind(packageName, label)
                setOnClickListener { onClick() }
            }
            val params = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.OPAQUE,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                alpha = 1f
            }
            runCatching {
                windowManager.addView(view, params)
                shieldView = view
                showing = true
            }
        }
    }

    fun updateIcon(icon: ImageBitmap) {
        runOnMain { shieldView?.setIcon(icon.asAndroidBitmap()) }
    }

    fun hide() {
        runOnMain {
            shieldView?.let { view ->
                runCatching { windowManager?.removeViewImmediate(view) }
            }
            shieldView = null
            showing = false
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    /** 盾的 View：纯色背景 + 圆角图标 + 「应用名」已上锁 + 提示。 */
    private class ShieldView(context: Context) : FrameLayout(context) {

        private val iconView: ImageView
        private val titleView: TextView
        private val hintView: TextView
        private val iconSizePx = dp(72f)
        private val cornerPx = dp(20f)

        init {
            val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            setBackgroundColor(if (isNight) Color.parseColor("#191C1C") else Color.parseColor("#FAFDFC"))

            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                    gravity = Gravity.CENTER
                }
                setPadding(dp(32f), dp(32f), dp(32f), dp(32f))
            }

            iconView = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerPx.toFloat())
                    }
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerPx.toFloat()
                    setColor(if (isNight) Color.parseColor("#2B3131") else Color.parseColor("#E3ECEB"))
                }
                visibility = View.INVISIBLE
            }
            column.addView(iconView)

            column.addView(space(dp(24f)))

            titleView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                setTextColor(if (isNight) Color.parseColor("#E0E3E2") else Color.parseColor("#191C1C"))
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            column.addView(titleView)

            column.addView(space(dp(12f)))

            hintView = TextView(context).apply {
                text = "正在保护中，点按继续解锁"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(if (isNight) Color.parseColor("#BEC9C8") else Color.parseColor("#3F4949"))
                gravity = Gravity.CENTER
            }
            column.addView(hintView)

            addView(column)
        }

        fun bind(packageName: String, label: String) {
            @Suppress("UNUSED_PARAMETER") val ignored = packageName
            titleView.text = "“$label”已上锁"
        }

        fun setIcon(bitmap: android.graphics.Bitmap) {
            iconView.setImageBitmap(bitmap)
            iconView.visibility = View.VISIBLE
        }

        private fun space(size: Int) = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(1, size)
        }

        private fun dp(value: Float): Int =
            (value * resources.displayMetrics.density + 0.5f).toInt()
    }
}
