package com.ncorti.kotlin.template.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.util.Size
import kotlinx.coroutines.*

object PopupOverlayUI {

    private var overlayView: View? = null
    private var progressBar: View? = null
    private var currentScreenshotUri: Uri? = null

    private val dismissHandler = Handler(Looper.getMainLooper())
    private val autoDismiss = Runnable { dismiss() }
    private data class Pending(
        val context: Context, val uri: Uri, val judgment: BubsModeManager.Judgment?,
        val terminal: () -> Unit, val release: () -> Unit
    )
    private val queue = ArrayDeque<Pending>()
    private var active: Pending? = null
    private var busy = false
    private var countText: TextView? = null
    private var generation = 0L
    private var folderFlow = false
    private var thumbnailJob: Job? = null
    private val thumbnailScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun enqueue(context: Context, uri: Uri, judgment: BubsModeManager.Judgment? = null,
                terminal: () -> Unit = {}, release: () -> Unit = {}) {
        if (active?.uri == uri || queue.any { it.uri == uri }) { release(); return }
        if (queue.size >= 32) { release(); return }
        queue.addLast(Pending(context.applicationContext, uri, judgment, terminal, release))
        if (active == null) next() else updateCount()
    }

    private fun updateCount() {
        countText?.text = if (busy) "SORTING…" else if (queue.isEmpty()) "SCREENSHOT READY" else "SCREENSHOT READY · ${queue.size} MORE"
    }

    private fun next() {
        active = queue.removeFirstOrNull()
        active?.let { render(it.context, it.uri, it.judgment) }
    }

    private fun completed(result: FileMover.Result, token: Long) {
        if (token != generation) return
        busy = false
        folderFlow = false
        val item = active ?: return
        if (result == FileMover.Result.MOVED || result == FileMover.Result.PARTIAL ||
            result == FileMover.Result.REVIEW) {
            item.terminal()
            hideWindow()
            active = null
            next()
        } else {
            hideWindow()
            render(item.context, item.uri, item.judgment)
        }
    }

    fun folderResult(token: Long, result: FileMover.Result?) {
        if (token != generation || !folderFlow) return
        if (result != null) completed(result, token)
        else {
            busy = false
            folderFlow = false
            active?.let { render(it.context, it.uri, it.judgment) }
        }
    }

    fun isFolderFlowValid(token: Long): Boolean = folderFlow && token == generation && active != null


    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        screenshotUri: Uri,
        judgment: BubsModeManager.Judgment? = null
    ) {
        enqueue(context, screenshotUri, judgment)
    }

    @Suppress("DEPRECATION")
    private fun render(context: Context, screenshotUri: Uri, judgment: BubsModeManager.Judgment?) {
        val renderStart = SystemClock.elapsedRealtime()
        generation++
        currentScreenshotUri = screenshotUri

        val windowManager =
            context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val folders = FolderManager.getFolders(context)

        val blurOn = runCatching {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                windowManager.isCrossWindowBlurEnabled
        }.getOrDefault(false)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(context, 16),
                dp(context, 16),
                dp(context, 16),
                dp(context, 14)
            )
            background = roundedWithStroke(
                context,
                22,
                if (blurOn) GLASS_BLURRED else GLASS_SOLID,
                GLASS_EDGE
            )
            elevation = dp(context, 10).toFloat()
        }

        if (judgment != null) {
            val reactionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    dp(context, 10),
                    dp(context, 8),
                    dp(context, 10),
                    dp(context, 8)
                )
                background = roundedWithStroke(
                    context,
                    16,
                    Color.parseColor("#18FFFFFF"),
                    GLASS_EDGE
                )
            }

            val bubs = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
            }

            BubsMascotFrames.setReaction(
                context,
                bubs,
                judgment.reaction
            )

            reactionRow.addView(
                bubs,
                LinearLayout.LayoutParams(
                    dp(context, 52),
                    dp(context, 58)
                )
            )

            reactionRow.addView(
                TextView(context).apply {
                    text = judgment.message
                    setTextColor(TEXT)
                    textSize = 12.5f
                    typeface = Typeface.create(
                        Typeface.DEFAULT,
                        Typeface.BOLD
                    )
                    maxLines = 2
                    setPadding(dp(context, 10), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                }
            )

            container.addView(reactionRow)
            container.addView(spacer(context, 10))
        }

        container.addView(
            TextView(context).apply {
                countText = this
                text = if (queue.isEmpty()) "SCREENSHOT READY" else "SCREENSHOT READY · ${queue.size} MORE"
                setTextColor(TEXT)
                textSize = 10f
                letterSpacing = 0.10f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(
                    dp(context, 10),
                    dp(context, 6),
                    dp(context, 10),
                    dp(context, 6)
                )
                background = rounded(context, 18, LILAC)
            }
        )

        container.addView(
            TextView(context).apply {
                text = "Where should this go?"
                setTextColor(TEXT)
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(context, 14), 0, 0)
            }
        )

        container.addView(
            TextView(context).apply {
                text = "One tap and it’s sorted."
                setTextColor(MUTED)
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(0, dp(context, 4), 0, dp(context, 14))
            }
        )

        val preview = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(context, 112), dp(context, 70)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            visibility = View.GONE
        }
        container.addView(preview)
        val previewToken = generation
        thumbnailJob = thumbnailScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.loadThumbnail(screenshotUri, Size(224, 140), null) }.getOrNull()
            }
            if (previewToken == generation && bitmap != null && overlayView === container) {
                preview.setImageBitmap(bitmap)
                preview.visibility = View.VISIBLE
            }
        }

        if (folders.isEmpty()) {
            container.addView(
                TextView(context).apply {
                    text = "No sorting folders yet."
                    setTextColor(MUTED)
                    textSize = 12f
                    gravity = Gravity.CENTER
                    minimumHeight = dp(context, 48)
                    background = rounded(context, 14, SURFACE_ALT)
                }
            )
        } else {
            val folderList = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            folders.forEachIndexed { index, folder ->
                folderList.addView(
                    folderRow(
                        context,
                        folder,
                        ACCENTS[index % ACCENTS.size]
                    )
                )

                if (index != folders.lastIndex) {
                    folderList.addView(spacer(context, 8))
                }
            }

            val rowHeight = dp(context, 52)
            val rowGap = dp(context, 8)
            val maxVisibleRows = when {
                context.resources.configuration.screenWidthDp >= 600 -> 6
                context.resources.configuration.orientation ==
                    android.content.res.Configuration.ORIENTATION_LANDSCAPE -> 4
                else -> 5
            }

            val visibleRows = minOf(folders.size, maxVisibleRows)
            val targetHeight =
                (visibleRows * rowHeight) +
                    ((visibleRows - 1).coerceAtLeast(0) * rowGap)

            val folderScroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = folders.size > maxVisibleRows
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                isFillViewport = false
                clipToPadding = false
                addView(folderList)

                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    targetHeight
                )
            }

            container.addView(folderScroll)
        }

        container.addView(spacer(context, 12))

        container.addView(
            TextView(context).apply {
                text = "＋  New folder"
                setTextColor(DARK)
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                minimumHeight = dp(context, 48)
                background = roundedWithStroke(
                    context,
                    14,
                    LAVENDER,
                    LAVENDER
                )
                setOnClickListener {
                    if (busy) return@setOnClickListener
                    busy = true
                    folderFlow = true
                    val token = generation
                    val intent = Intent(
                        context,
                        NewFolderActivity::class.java
                    ).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        putExtra("screenshot_uri", screenshotUri.toString())
                        putExtra("queue_token", token)
                    }
                    hideWindow()
                    try { context.startActivity(intent) }
                    catch (_: Exception) { folderResult(token, null) }
                }
            }
        )

        container.addView(
            TextView(context).apply {
                text = "Dismiss"
                setTextColor(MUTED)
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(
                    dp(context, 12),
                    dp(context, 12),
                    dp(context, 12),
                    dp(context, 2)
                )
                setOnClickListener { dismiss() }
            }
        )

        val bar = View(context).apply {
            background = rounded(context, 2, LAVENDER)
            pivotX = 0f
            scaleX = 1f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 3)
            ).apply {
                topMargin = dp(context, 10)
            }
        }
        progressBar = bar
        container.addView(bar)

        val metrics = context.resources.displayMetrics
        val screenWidth = metrics.widthPixels
        val screenHeight = metrics.heightPixels
        val shortSide = minOf(screenWidth, screenHeight)
        val longSide = maxOf(screenWidth, screenHeight)

        val desiredWidth = when {
            context.resources.configuration.screenWidthDp >= 600 -> dp(context, 420)
            longSide > shortSide * 1.35f -> dp(context, 400)
            else -> dp(context, 380)
        }

        val availableWidth =
            (screenWidth - dp(context, 24)).coerceAtLeast(dp(context, 280))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(context, 48)
            width = minOf(desiredWidth, availableWidth)

            if (blurOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                blurBehindRadius = dp(context, 28)
            }
        }

        try {
            windowManager.addView(container, params)
            overlayView = container
            DiagnosticLog.add(context, "Popup shown; renderMs=${SystemClock.elapsedRealtime() - renderStart}")

            bar.animate().cancel()
            bar.scaleX = 1f
            bar.animate()
                .scaleX(0f)
                .setDuration(15_000L)
                .setInterpolator(LinearInterpolator())
                .start()

            dismissHandler.removeCallbacks(autoDismiss)
            dismissHandler.postDelayed(autoDismiss, 15_000L)
        } catch (e: SecurityException) {
            DiagnosticLog.add(context, "Popup permission error: " + e.message)
            Toast.makeText(
                context,
                "Scorg needs permission to display the sorting popup.",
                Toast.LENGTH_LONG
            ).show()
            clear()
        } catch (e: Exception) {
            DiagnosticLog.add(
                context,
                "Popup error: " + e.javaClass.simpleName + ": " + e.message
            )
            Toast.makeText(
                context,
                "Scorg couldn't show the sorting popup.",
                Toast.LENGTH_SHORT
            ).show()
            clear()
        }
    }

    private fun folderRow(
        context: Context,
        folder: String,
        accent: Int
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 52)
            setPadding(
                dp(context, 12),
                dp(context, 8),
                dp(context, 12),
                dp(context, 8)
            )
            background = roundedWithStroke(
                context,
                14,
                SURFACE_ALT,
                GLASS_EDGE
            )

            setOnClickListener {
                if (busy) return@setOnClickListener
                val uri = currentScreenshotUri ?: return@setOnClickListener
                val token = generation
                busy = true
                updateCount()
                alpha = 0.65f
                thumbnailJob?.cancel()
                dismissHandler.removeCallbacks(autoDismiss)
                progressBar?.animate()?.cancel()
                val item = active
                FileMover.moveToFolder(context, uri, folder) {
                    if (token != generation && (it == FileMover.Result.MOVED ||
                        it == FileMover.Result.PARTIAL || it == FileMover.Result.REVIEW)) item?.terminal?.invoke()
                    completed(it, token)
                }
            }

            addView(
                TextView(context).apply {
                    text =
                        folder.trim().firstOrNull()
                            ?.uppercaseChar()
                            ?.toString()
                            ?: "•"
                    setTextColor(DARK)
                    textSize = 12f
                    typeface = Typeface.create(
                        Typeface.DEFAULT,
                        Typeface.BOLD
                    )
                    gravity = Gravity.CENTER
                    background = rounded(context, 11, accent)
                    layoutParams = LinearLayout.LayoutParams(
                        dp(context, 36),
                        dp(context, 36)
                    )
                }
            )

            addView(
                TextView(context).apply {
                    text = folder
                    setTextColor(TEXT)
                    textSize = 13.5f
                    typeface = Typeface.create(
                        Typeface.DEFAULT,
                        Typeface.BOLD
                    )
                    setPadding(dp(context, 12), 0, dp(context, 8), 0)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                }
            )

            addView(
                TextView(context).apply {
                    text = "›"
                    setTextColor(MUTED)
                    textSize = 20f
                    gravity = Gravity.CENTER
                }
            )
        }
    }

    fun dismiss() {
        if (busy) return
        active?.terminal?.invoke()
        queue.forEach { it.terminal() }
        clear()
    }

    /** Stop/screen-off: release pending work for possible recent reconciliation. */
    fun clear() {
        active?.release?.invoke()
        queue.forEach { it.release() }
        queue.clear()
        active = null
        busy = false
        folderFlow = false
        generation++
        hideWindow()
    }

    private fun hideWindow() {
        thumbnailJob?.cancel()
        thumbnailJob = null
        countText = null
        dismissHandler.removeCallbacks(autoDismiss)

        progressBar?.animate()?.cancel()
        progressBar = null
        currentScreenshotUri = null

        overlayView?.let { view ->
            try {
                val windowManager =
                    view.context.getSystemService(
                        Context.WINDOW_SERVICE
                    ) as WindowManager
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
            overlayView = null
        }
    }

    private fun spacer(
        context: Context,
        heightDp: Int
    ): View =
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, heightDp)
            )
        }

    private fun rounded(
        context: Context,
        radiusDp: Int,
        color: Int
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    private fun roundedWithStroke(
        context: Context,
        radiusDp: Int,
        fill: Int,
        stroke: Int
    ): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1), stroke)
        }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private val TEXT = Color.parseColor("#EEEDFA")
    private val MUTED = Color.parseColor("#A9A8C4")
    private val DARK = Color.parseColor("#2A2540")
    private val SURFACE_ALT = Color.parseColor("#1FFFFFFF")
    private val LILAC = Color.parseColor("#33CBB8FF")
    private val LAVENDER = Color.parseColor("#CBB8FF")
    private val BLUE = Color.parseColor("#B9D1FA")
    private val TEAL = Color.parseColor("#9EDFD8")
    private val PINK = Color.parseColor("#F6D6DE")
    private val ACCENTS = listOf(BLUE, TEAL, PINK, LAVENDER)

    private val GLASS_BLURRED = Color.parseColor("#A6221F45")
    private val GLASS_SOLID = Color.parseColor("#EB1E1B3C")
    private val GLASS_EDGE = Color.parseColor("#38FFFFFF")
}
