package org.oricoprint.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.*
import kotlinx.serialization.json.Json
import org.oricoprint.model.*
import org.oricoprint.render.ImageFilter
import org.oricoprint.print.BluetoothSppTransport
import org.oricoprint.print.EscPosRasterProtocol
import org.oricoprint.render.LabelRenderer
import org.oricoprint.render.PageTransform
import kotlin.concurrent.thread

// "Thermal paper" identity: warm paper, black ink, one marker-yellow highlight, receipt-style monospace headings.
/** Dialogs shrink above the keyboard instead of being covered by it (needed with edge-to-edge on Android 15+). */
private fun AlertDialog.keyboardFriendly() {
    window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    window?.decorView?.setOnApplyWindowInsetsListener { v, insets ->
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val ime = insets.getInsets(android.view.WindowInsets.Type.ime() or android.view.WindowInsets.Type.systemBars())
            v.setPadding(0, 0, 0, ime.bottom)
        }
        v.onApplyWindowInsets(insets)
    }
}

private val BG = 0xFFF6F3EC.toInt()
private val INK = 0xFF121212.toInt()
private val MUTED = 0xFF7A756B.toInt()
private val ACCENT = 0xFF121212.toInt()
private val HILITE = 0xFFFFD43B.toInt()
private val MONO = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

class MainActivity : Activity() {
    private val json = Json { prettyPrint = true; classDiscriminator = "kind"; ignoreUnknownKeys = true }
    private val store by lazy { TemplateStore(this, json) }
    private val editRenderer by lazy { LabelRenderer(this, 120) }
    private val printRenderer by lazy { LabelRenderer(this, 203) }
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    private var template = SampleTemplates.shippingLabel.lockLayout()
    private var sel = -1
    private var replaceImageAt = -1
    private lateinit var root: LinearLayout
    private lateinit var editor: EditorView
    private lateinit var props: LinearLayout
    private lateinit var propsScroll: ScrollView
    private var propsCollapsed = false

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        installCrashRecorder()
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 1)
        template = store.loadCurrent() ?: SampleTemplates.shippingLabel.lockLayout()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        // Android 15 draws apps edge-to-edge: pad the root by the system bars (and keyboard) so nothing hides under them.
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom); insets
        } else root.fitsSystemWindows = true
        if (Build.VERSION.SDK_INT >= 21) android.webkit.WebView.enableSlowWholeDocumentDraw()   // full-page web capture
        root.setBackgroundColor(BG)
        setContentView(root)
        loadPhotoFilter()
        showHome()
    }

    override fun onDestroy() { super.onDestroy(); if (isFinishing) thread { org.oricoprint.print.PrinterConnection.close() } }

    /** Writes any crash to Download/OricoPrint-crash.txt (and app storage) so it can be read without adb/logcat. */
    private fun installCrashRecorder() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val text = "${java.util.Date()}  thread=${t.name}\n" + android.util.Log.getStackTraceString(e)
            runCatching { java.io.File(filesDir, "last-crash.txt").writeText(text) }
            runCatching { java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                "OricoPrint-crash.txt").writeText(text) }
            prev?.uncaughtException(t, e)
        }
    }

    override fun onPause() { super.onPause(); store.saveCurrent(template) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------------------------------------------------------------- editor screen

    private fun showEditor() {
        screen = "editor"
        root.removeAllViews()
        root.addView(appBar())
        editor = EditorView(this, editRenderer).apply {
            onSelect = { sel = it; buildProps() }
            onMove = { i, e -> replace(i, e) }
            onMoveEnd = { buildProps() }
        }
        // The label canvas always fills the screen; the properties panel floats over its bottom part,
        // so selecting an element no longer shrinks / re-zooms the label.
        val stage = FrameLayout(this)
        stage.addView(editor, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        props = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(12)) }
        propsScroll = ScrollView(this).apply {
            addView(props); elevation = dp(8).toFloat()
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF7FFFFFF.toInt()); cornerRadii = floatArrayOf(dp(16).toFloat(), dp(16).toFloat(), dp(16).toFloat(), dp(16).toFloat(), 0f, 0f, 0f, 0f) }
        }
        stage.addView(propsScroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        sync(); buildProps()
    }

    private fun sync() {
        editor.template = template
        editor.values = editRenderer.defaults(template)
        editor.selected = sel
        editor.refresh()
    }

    private fun replace(i: Int, e: Element) {
        template = template.copy(elements = template.elements.toMutableList().also { it[i] = e }); sync()
    }

    private fun add(e: Element) {
        template = template.copy(elements = template.elements + e); sel = template.elements.lastIndex; sync(); buildProps()
    }

    /** Label canvas takes the whole screen; the properties panel is a small bottom strip that only grows while something is selected. */
    private fun sizeProps(expanded: Boolean) {
        propsScroll.layoutParams = FrameLayout.LayoutParams(MATCH_PARENT,
            if (expanded) (resources.displayMetrics.heightPixels * 0.34f).toInt() else WRAP_CONTENT, Gravity.BOTTOM)
    }

    private fun buildProps() {
        props.removeAllViews()
        val selectedNow = template.elements.getOrNull(sel) != null
        sizeProps(selectedNow && !propsCollapsed)
        if (selectedNow) props.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = template.elements[sel]::class.simpleName; setTypeface(null, Typeface.BOLD) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(Button(context).apply { text = if (propsCollapsed) "Show properties" else "Hide"; isAllCaps = false
                setOnClickListener { propsCollapsed = !propsCollapsed; buildProps() } })
        })
        if (selectedNow && propsCollapsed) return
        val e = template.elements.getOrNull(sel)
        if (e == null) {
            props.addView(TextView(this).apply {
                textSize = 12f
                text = "Tap to select, drag to move, blue dot resizes. Fields: " +
                    template.fields.joinToString { "{{${it.key}}}" }.ifEmpty { "none, add them with Fields" }
            })
            return
        }
        fun upd(f: (Element) -> Element) = replace(sel, f(template.elements[sel]))

        props.addView(check("Lock size and position", e.locked) { locked ->
            upd { it.withLocked(locked) }; buildProps()
        })
        if (e.locked) props.addView(TextView(this).apply {
            text = "Position, size and rotation locked. Unlock to change them."
        }) else props.addView(row(
            num("X mm", e.x) { v -> upd { it.withBounds(x = v) } },
            num("Y mm", e.y) { v -> upd { it.withBounds(y = v) } },
            num("W mm", e.w) { v -> upd { it.withBounds(w = v) } },
            num("H mm", e.h) { v -> upd { it.withBounds(h = v) } },
            num("Rot°", e.rotation) { v -> upd { it.withRotation(v) } },
        ))
        when (e) {
            is Element.Text -> {
                props.addView(text("Text", e.text, multiline = true) { s -> upd { (it as Element.Text).copy(text = s) } })
                props.addView(row(
                    num("Size pt", e.sizePt) { v -> upd { (it as Element.Text).copy(sizePt = v) } },
                    check("Bold", e.bold) { b -> upd { (it as Element.Text).copy(bold = b) } },
                    spinner(Align.entries, e.align) { a -> upd { (it as Element.Text).copy(align = a) } },
                ))
                props.addView(row(TextView(this).apply { text = "Font" },
                    spinner(TextFont.entries, e.font) { font -> upd { (it as Element.Text).copy(font = font) } }))
                props.addView(check("White text (use on a black background)", e.inverse) { white ->
                    upd { (it as Element.Text).copy(inverse = white) }
                })
            }
            is Element.Barcode -> {
                props.addView(text("Data", e.data) { s -> upd { (it as Element.Barcode).copy(data = s) } })
                props.addView(row(
                    spinner(BarcodeType.entries, e.type) { t -> upd { (it as Element.Barcode).copy(type = t) } },
                    check("Show text", e.showText) { b -> upd { (it as Element.Barcode).copy(showText = b) } },
                ))
            }
            is Element.Image -> {
                fun img(f: (Element.Image) -> Element.Image) = upd { f(it as Element.Image) }
                props.addView(row(
                    button("Change") { pickImage(sel) },
                    spinner(ImageFilter.entries, (if (!e.dither) ImageFilter.NONE else runCatching { ImageFilter.valueOf(e.filter) }.getOrDefault(ImageFilter.DITHER))) { f ->
                        img { it.copy(filter = f.name, dither = f != ImageFilter.NONE) } },
                    spinner(listOf("FIT", "FILL", "STRETCH"), e.fit) { f -> img { it.copy(fit = f) } },
                ))
                props.addView(slider("Brightness", e.brightness, -100f, 100f, 1f) { v -> img { it.copy(brightness = v) } })
                props.addView(slider("Contrast", e.contrast, -100f, 100f, 1f) { v -> img { it.copy(contrast = v) } })
                props.addView(slider("Gamma (mid-tones)", e.gamma, 0.2f, 3f, 0.05f) { v -> img { it.copy(gamma = v) } })
                props.addView(slider("Threshold", e.threshold.toFloat(), 1f, 254f, 1f) { v -> img { it.copy(threshold = v.toInt()) } })
                props.addView(slider("Sharpen", e.sharpen, 0f, 100f, 1f) { v -> img { it.copy(sharpen = v) } })
                props.addView(slider("Dither strength %", e.strength, 0f, 100f, 1f) { v -> img { it.copy(strength = v) } })
                props.addView(row(check("Invert", e.invert) { b -> img { it.copy(invert = b) } },
                    button("Reset image") { img { it.copy(brightness = 0f, contrast = 0f, gamma = 1f, threshold = 128, sharpen = 0f, strength = 100f, invert = false) }; buildProps() }))
            }
            is Element.Rect -> props.addView(row(
                num("Line mm", e.strokeMm) { v -> upd { (it as Element.Rect).copy(strokeMm = v) } },
                check("Filled", e.fill) { b -> upd { (it as Element.Rect).copy(fill = b) } },
            ))
            is Element.Table -> {
                props.addView(row(
                    num("Rows", e.rows.toFloat()) { v -> upd { (it as Element.Table).copy(rows = v.toInt().coerceIn(1, 50)) } },
                    num("Cols", e.cols.toFloat()) { v -> upd { (it as Element.Table).copy(cols = v.toInt().coerceIn(1, 20)) } },
                    num("Size pt", e.sizePt) { v -> upd { (it as Element.Table).copy(sizePt = v) } },
                    num("Line mm", e.strokeMm) { v -> upd { (it as Element.Table).copy(strokeMm = v) } },
                ))
                props.addView(check("Black header row", e.header) { b -> upd { (it as Element.Table).copy(header = b) } })
                props.addView(text("Cells: one line per row, separate cells with |", e.cells, multiline = true) { s ->
                    upd { (it as Element.Table).copy(cells = s) } })
            }
        }
        props.addView(row(
            button("Duplicate") { add(e.withLocked(false).withBounds(x = e.x + 2f, y = e.y + 2f)) },
            button("To front") {
                val l = template.elements.toMutableList(); l.removeAt(sel); l.add(e)
                template = template.copy(elements = l); sel = l.lastIndex; sync()
            },
            button("Delete") {
                template = template.copy(elements = template.elements.filterIndexed { i, _ -> i != sel })
                sel = -1; sync(); buildProps()
            },
        ))
    }

    // ---------------------------------------------------------------- dialogs

    private fun editFields() {
        // Stop editing the canvas properties before opening a separate input window.
        currentFocus?.let { focused ->
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
        data class FieldEditor(val container: LinearLayout, val key: EditText, val label: EditText,
                               val value: EditText, val numeric: CheckBox)
        val editors = mutableListOf<FieldEditor>()
        val fieldsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        content.addView(TextView(this).apply {
            text = "Use {{key}} in text or barcodes. Each default can contain multiple lines."
        })
        content.addView(fieldsBox)
        fun addField(field: Field) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(12), 0, dp(12))
            }
            fun input(hintText: String, value: String, multiline: Boolean = false) = EditText(this).apply {
                hint = hintText
                inputType = InputType.TYPE_CLASS_TEXT or if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else 0
                setText(value)
                if (multiline) { minLines = 2; gravity = Gravity.TOP }
            }
            val key = input("Key", field.key)
            val label = input("Field label", field.label)
            val defaultValue = input("Default value (multiple lines allowed)", field.default, true)
            val numeric = CheckBox(this).apply { text = "Number (auto-increment on sheets)"; isChecked = field.numeric }
            val editor = FieldEditor(card, key, label, defaultValue, numeric)
            card.addView(key); card.addView(label); card.addView(defaultValue); card.addView(numeric)
            card.addView(button("Remove field") { editors.remove(editor); fieldsBox.removeView(card) })
            editors.add(editor); fieldsBox.addView(card)
        }
        template.fields.forEach { addField(it) }
        content.addView(button("Add field") { addField(Field("", "")) })
        // Full screen instead of a popup: the root view already resizes above the keyboard (IME insets),
        // so every field stays reachable while typing.
        fun save() {
            val keys = editors.map { it.key.text.toString().trim() }
            if (keys.any { !it.matches(Regex("[A-Za-z0-9_]+")) } || keys.distinct().size != keys.size) {
                toast("Each field needs a unique key using letters, numbers or underscores"); return
            }
            val fields = editors.mapIndexed { i, editor ->
                Field(keys[i], editor.label.text.toString().trim().ifEmpty { keys[i] },
                    editor.value.text.toString(), editor.numeric.isChecked)
            }
            template = template.copy(fields = fields); showEditor()
        }
        screen = "fields"
        root.removeAllViews()
        root.addView(titleBar("Fill-in fields", "SAVE") { save() })
        root.addView(ScrollView(this).apply { isFillViewport = true; addView(padded(content)) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    }

    private fun editPage() {
        val g = template.grid
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun field(label: String, v: Float): EditText {
            val et = EditText(this).apply { setText(fmt(v)); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
            box.addView(row(TextView(this).apply { text = label }, et)); return et
        }
        box.addView(TextView(this).apply { text = "Paper format" })
        // Label and sheet formats.
        val labelSizes = listOf(55f to 15f, 55f to 30f, 55f to 40f, 55f to 50f, 55f to 60f, 55f to 70f,
            75f to 30f, 75f to 40f, 75f to 50f, 75f to 60f, 75f to 70f, 75f to 80f, 75f to 100f,
            100f to 30f, 100f to 50f, 100f to 60f, 100f to 70f, 100f to 80f)
        val formats = listOf("Custom", "100 × 150 mm", "A4 — 210 × 297 mm", "A5 — 148 × 210 mm", "Letter — 216 × 279.4 mm") +
            labelSizes.map { (w, h) -> "Label ${fmt(w)} × ${fmt(h)} mm" }
        val preset = Spinner(this).apply { adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, formats) }
        box.addView(preset)
        val pw = field("Page width mm", template.pageWidthMm); val ph = field("Page height mm", template.pageHeightMm)
        val formatSizes = listOf(null, 100f to 150f, 210f to 297f, 148f to 210f, 216f to 279.4f) + labelSizes
        preset.setSelection(formatSizes.indexOfFirst { it?.first == template.pageWidthMm && it.second == template.pageHeightMm }.coerceAtLeast(0))
        var firstSelection = true
        preset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (firstSelection) { firstSelection = false; return }
                formatSizes[position]?.let { (w, h) -> pw.setText(fmt(w)); ph.setText(fmt(h)) }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        box.addView(TextView(this).apply { text = "Page margins (mm): content is shifted from the top and left and clipped at all edges." })
        val marginLeft = field("Page left margin mm", template.margins.left)
        val marginTop = field("Page top margin mm", template.margins.top)
        val marginRight = field("Page right margin mm", template.margins.right)
        val marginBottom = field("Page bottom margin mm", template.margins.bottom)
        val useGrid = CheckBox(this).apply { text = "Sheet of several labels (grid)"; isChecked = g != null }; box.addView(useGrid)
        val cols = field("Columns", (g?.cols ?: 2).toFloat()); val rows = field("Rows", (g?.rows ?: 4).toFloat())
        val lw = field("Label width mm", g?.labelWidthMm ?: 99f); val lh = field("Label height mm", g?.labelHeightMm ?: 67f)
        val ml = field("Grid left offset mm", g?.marginLeftMm ?: 5f); val mt = field("Grid top offset mm", g?.marginTopMm ?: 15f)
        val gx = field("Gap X mm", g?.gapXMm ?: 2f); val gy = field("Gap Y mm", g?.gapYMm ?: 0f)
        fun EditText.f() = text.toString().toFloatOrNull() ?: 0f
        val dialog = AlertDialog.Builder(this).setTitle("Page setup").setView(ScrollView(this).apply { addView(padded(box)) })
            .setPositiveButton("OK", null).setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val w = pw.f(); val h = ph.f()
                val margins = PageMargins(marginLeft.f(), marginTop.f(), marginRight.f(), marginBottom.f())
                if (w <= 0f || h <= 0f || w > 216f || h > 2000f ||
                    listOf(margins.left, margins.top, margins.right, margins.bottom).any { it < 0f } ||
                    margins.left + margins.right >= w || margins.top + margins.bottom >= h ||
                    (useGrid.isChecked && (lw.f() <= 0f || lh.f() <= 0f))) {
                    toast("Check page size and margins (width up to 216 mm)")
                    return@setOnClickListener
                }
                template = template.copy(pageWidthMm = w, pageHeightMm = h, margins = margins,
                    grid = if (useGrid.isChecked) Grid(cols.f().toInt().coerceIn(1, 100), rows.f().toInt().coerceIn(1, 100),
                        lw.f(), lh.f(), ml.f(), mt.f(), gx.f(), gy.f()) else null)
                sync(); dialog.dismiss()
            }
        }
        dialog.show(); dialog.keyboardFriendly()
    }

    private fun saveDialog() {
        val name = EditText(this).apply { setText(template.name) }
        fun save(l: TemplateStore.Location) {
            template = template.copy(name = name.text.toString().ifBlank { "Untitled" })
            runCatching { store.save(template, l) }
                .onSuccess { showEditor(); toast("Saved to ${l.title}") }
                .onFailure { toast("Save failed: ${it.message}") }
        }
        AlertDialog.Builder(this).setTitle("Save template").setView(padded(name))
            .setPositiveButton("Internal") { _, _ -> save(TemplateStore.Location.INTERNAL) }
            .setNeutralButton("PrintLabels folder") { _, _ ->
                if (store.hasSharedAccess()) save(TemplateStore.Location.SHARED) else askSharedAccess()
            }
            .setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    /** /sdcard/PrintLabels needs "All files access" on Android 11+. */
    private fun askSharedAccess() {
        AlertDialog.Builder(this).setTitle("Allow /sdcard/PrintLabels")
            .setMessage("To keep templates in the shared PrintLabels folder, allow \"All files access\" for OricoPrint on the next screen, then come back.")
            .setPositiveButton("Open settings") { _, _ ->
                if (Build.VERSION.SDK_INT >= 30) runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:$packageName")))
                }.onFailure { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                else requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 4)
            }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    override fun onResume() {
        super.onResume()
        val added = runCatching { store.seedShared() }.getOrDefault(0)
        val imported = runCatching { store.importFromDownloads() }.getOrDefault(0)
        if (added + imported > 0) toast("Added ${added + imported} labels to ${store.sharedDir}")
    }

    /** All built-in templates, shown as a gallery with rendered previews. */
    private fun builtIns(): List<LabelTemplate> = listOf(
        SampleTemplates.calibration100x150,   // test page first: easy to find
        BuiltInTemplates.sackRouting, BuiltInTemplates.speedy, BuiltInTemplates.econt, BuiltInTemplates.dpd, BuiltInTemplates.acs, BuiltInTemplates.novaPost,
        SampleTemplates.shipping100x150, BuiltInTemplates.returnLabel, BuiltInTemplates.fragile, SampleTemplates.qr100x150,
        BuiltInTemplates.todoA4, BuiltInTemplates.weekPlanA4, BuiltInTemplates.linedA4, BuiltInTemplates.gridA4,
        BuiltInTemplates.address100x50, BuiltInTemplates.price50x30,
        BuiltInTemplates.asset60x40, BuiltInTemplates.shelf70x30, BuiltInTemplates.wifi50x50, SampleTemplates.shippingLabel,
        LabelTemplate(name = "Blank 100 × 150", pageWidthMm = 100f, pageHeightMm = 150f, elements = emptyList()),
        LabelTemplate(name = "Blank A4", elements = emptyList()),
    ).map { it.lockLayout() }

    private val thumbRenderer by lazy { LabelRenderer(this, 50) }

    private fun gallery(title: String, includeSaved: Boolean) {
        val items = builtIns().map { "" to it } +
            if (includeSaved) store.listAll().map { it.location.title to it.template } else emptyList()
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        val dialog = AlertDialog.Builder(this).setTitle(title)
            .setView(ScrollView(this).apply { addView(grid) })
            .setNegativeButton("Cancel", null)
            .apply { if (includeSaved && !store.hasSharedAccess()) setNeutralButton("Allow PrintLabels") { _, _ -> askSharedAccess() } }
            .create()
        val thumbH = dp(150)
        items.chunked(2).forEach { pair ->
            val r = LinearLayout(this)
            pair.forEach { (tag, t) ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(6), dp(6), dp(6), dp(10))
                    addView(ImageView(context).apply {
                        setImageBitmap(thumbRenderer.renderLabel(t, thumbRenderer.defaults(t)))
                        scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(0xFFDDDDDD.toInt()); setPadding(dp(2), dp(2), dp(2), dp(2))
                    }, LinearLayout.LayoutParams(MATCH_PARENT, thumbH))
                    addView(TextView(context).apply { text = (if (tag.isEmpty()) "" else "$tag: ") + t.name; textSize = 12f; gravity = Gravity.CENTER })
                    setOnClickListener { template = t; sel = -1; dialog.dismiss(); showEditor() }
                }
                r.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }
            if (pair.size == 1) r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            grid.addView(r)
        }
        dialog.show(); dialog.keyboardFriendly()
    }

    private fun openDialog() = gallery("Open template", includeSaved = true)

    private fun newTemplate() = gallery("New from template", includeSaved = false)

    /** + Barcode: scan an existing code with the camera (keeps its format) or type one in. */
    private fun barcodeDialog() {
        AlertDialog.Builder(this).setTitle("Add barcode")
            .setItems(arrayOf("Scan with camera", "Enter manually")) { _, i ->
                if (i == 0) scan() else manualBarcode("", BarcodeType.QR)
            }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    /** Field that receives the next scan; null = scan adds a new barcode element in the editor. */
    private var scanTarget: EditText? = null
    private var scanNumeric = false
    private var ocrUri: android.net.Uri? = null

    /** Take a photo of the printed number (e.g. under a damaged barcode) and read it with OCR. */
    private fun ocrPhoto() {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "oricoprint_ocr_${System.currentTimeMillis()}.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        }
        val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: run { toast("Cannot create photo file"); return }
        ocrUri = uri
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            runCatching { contentResolver.delete(uri, null, null) }; ocrUri = null
            afterCameraGrant = { ocrPhoto() }; requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 7); return
        }
        runCatching {
            startActivityForResult(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri), 6)
        }.onFailure { toast("No camera app: ${it.message}") }
    }

    private fun onOcrPhoto(ok: Boolean) {
        val uri = ocrUri ?: return; ocrUri = null
        val target = scanTarget; scanTarget = null
        if (!ok || target == null) { runCatching { contentResolver.delete(uri, null, null) }; return }
        toast("Reading number…")
        thread {
            val found = runCatching { DigitOcr.read(this, uri, scanNumeric) }.getOrElse { emptyList<String>() }
            runCatching { contentResolver.delete(uri, null, null) }   // the photo is only needed for OCR
            runOnUiThread {
                when {
                    found.isEmpty() -> toast("No number found, try closer and with more light")
                    found.size == 1 -> target.setText(found[0])
                    else -> AlertDialog.Builder(this).setTitle("Pick the number").setItems(found.take(8).toTypedArray()) { _, i ->
                        target.setText(found[i]) }.setNegativeButton("Cancel", null).show().keyboardFriendly()
                }
            }
        }
    }

    private fun scan() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 5); return
        }
        runCatching {
            com.google.zxing.integration.android.IntentIntegrator(this).apply {
                setPrompt("Point at a barcode or QR code"); setBeepEnabled(true); setOrientationLocked(false)
            }.initiateScan()
        }.onFailure { toast("Scanner failed: ${it.message}") }
    }

    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(req, perms, res)
        val granted = res.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (req == 5 && granted) scan()
        if (req == 7) { val next = afterCameraGrant; afterCameraGrant = null; if (granted) next?.invoke() else toast("Camera permission is needed") }
    }

    private fun onScanned(data: String, format: String?) {
        val type = org.oricoprint.render.BarcodeRenderer.fromScanned(format)
        if (type == null) toast("$format can be read but not printed; choose a type")
        manualBarcode(data, type ?: BarcodeType.CODE128, scannedFormat = format)
    }

    /** Confirm/edit data and type, then place the code with a size suitable for its kind. */
    private fun manualBarcode(data: String, type: BarcodeType, scannedFormat: String? = null) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (scannedFormat != null) box.addView(TextView(this).apply { text = "Scanned: $scannedFormat" })
        val input = EditText(this).apply { setText(data); hint = "Code content" }
        var chosen = type
        val types = BarcodeType.entries
        val spin = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, types)
            setSelection(types.indexOf(type))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { chosen = types[pos] }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        val showText = CheckBox(this).apply { text = "Show text under linear codes"; isChecked = true }
        box.addView(input); box.addView(spin); box.addView(showText)
        AlertDialog.Builder(this).setTitle("Barcode").setView(padded(box))
            .setPositiveButton("Add") { _, _ ->
                val square = chosen in setOf(BarcodeType.QR, BarcodeType.AZTEC, BarcodeType.DATA_MATRIX)
                val (w, h) = when {
                    square -> 30f to 30f
                    chosen == BarcodeType.PDF417 -> 60f to 20f
                    else -> 60f to 22f
                }
                add(Element.Barcode(5f, 5f, w, h, input.text.toString(), chosen, showText = !square && showText.isChecked))
            }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    private fun emojiDialog() {
        val emojis = "📦 ⚠️ ☂️ ⬆️ 🔥 ❄️ ♻️ ✅ ❌ ❤️ ⭐ 😀 😂 😎 🤔 😱 👍 👎 🎁 🎉 📬 🚚 ✈️ 🏠 📞 ✉️ 🔒 💡 ☕ 🍷 🍰 🐱 🐶 🌲 🌞 🌙".split(" ")
        AlertDialog.Builder(this).setTitle("Emoji").setItems(emojis.toTypedArray()) { _, i ->
            add(Element.Text(5f, 5f, 20f, 20f, emojis[i], 40f, align = Align.CENTER))
        }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    /** Graffiti: draw with a finger, saved as a picture element (no dithering, crisp lines). */
    private fun drawDialog() {
        val pad = DrawPadView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(pad, LinearLayout.LayoutParams(MATCH_PARENT, dp(320)))
        box.addView(row(
            button("Undo") { pad.undo() }, button("Clear") { pad.clear() },
            button("Thin") { pad.strokePx = 4f * resources.displayMetrics.density },
            button("Thick") { pad.strokePx = 12f * resources.displayMetrics.density },
        ))
        AlertDialog.Builder(this).setTitle("Drawing").setView(box)
            .setPositiveButton("Add") { _, _ ->
                if (pad.isEmpty()) return@setPositiveButton
                val f = java.io.File(java.io.File(filesDir, "drawings").apply { mkdirs() }, "draw_${System.currentTimeMillis()}.png")
                f.outputStream().use { pad.export().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                add(Element.Image(5f, 5f, 50f, 50f * pad.height / pad.width.coerceAtLeast(1), android.net.Uri.fromFile(f).toString(), dither = false))
            }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    private fun pickImage(replaceAt: Int) {
        replaceImageAt = replaceAt
        getImages(false) { list ->
            val uri = list[0]
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val cur = template.elements.getOrNull(replaceImageAt)
            if (cur is Element.Image) { replace(replaceImageAt, cur.copy(uri = uri.toString())); buildProps() }
            else add(Element.Image(5f, 5f, 30f, 30f, uri.toString()))
        }
    }

    /** Every picture input offers both sources: take a photo now, or pick from the gallery/files. */
    private fun getImages(multiple: Boolean, cb: (List<android.net.Uri>) -> Unit) {
        AlertDialog.Builder(this).setTitle("Picture from")
            .setItems(arrayOf("📷  Camera", "🖼  Gallery / files")) { _, i ->
                if (i == 0) takePhoto { cb(listOf(it)) } else pickFiles(arrayOf("image/*"), multiple, cb)
            }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    @Deprecated("Uses the legacy Android activity result API")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        pending.remove(req)?.let { it(res, data); return }
        com.google.zxing.integration.android.IntentIntegrator.parseActivityResult(req, res, data)?.let { r ->
            if (req == com.google.zxing.integration.android.IntentIntegrator.REQUEST_CODE) {
                val target = scanTarget; scanTarget = null
                if (r.contents != null) {
                    if (target != null) {
                        // Numeric fields keep only digits (e.g. a waybill from a scanned label).
                        target.setText(if (scanNumeric) r.contents.filter { it.isDigit() } else r.contents)
                        toast("Scanned ${r.formatName}")
                    } else onScanned(r.contents, r.formatName)
                }
                return
            }
        }
        if (req == 6) { onOcrPhoto(res == RESULT_OK); return }
        if (req == 3 && res == RESULT_OK) { afterPicker(); return }
        val uri = data?.data ?: return
        if (req != 2 || res != RESULT_OK) return
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val cur = template.elements.getOrNull(replaceImageAt)
        if (cur is Element.Image) { replace(replaceImageAt, cur.copy(uri = uri.toString())); buildProps() }
        else add(Element.Image(5f, 5f, 30f, 30f, uri.toString()))
    }

    // ---------------------------------------------------------------- print screen

    private fun showPrint() {
        screen = "print"
        root.removeAllViews()
        root.addView(titleBar("Print: ${template.name}", "SETTINGS") { printSettingsDialog() })
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(16)) }
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val inputs = template.fields.associate { f ->
            box.addView(TextView(this).apply { text = f.label })
            f.key to EditText(this).apply {
                setText(prefs.getString("field_${f.key}", f.default))
                if (f.numeric) inputType = InputType.TYPE_CLASS_NUMBER
            }.also { et ->
                // Scan button: fills this field from a barcode / QR read by the camera.
                box.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(et, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(Button(context).apply { text = "Scan"; isAllCaps = false
                        setOnClickListener { scanTarget = et; scanNumeric = f.numeric; scan() } })
                    addView(Button(context).apply { text = "123"; isAllCaps = false   // OCR: photo of the printed number
                        setOnClickListener { scanTarget = et; scanNumeric = f.numeric; ocrPhoto() } })
                })
            }
        }
        val cells = template.grid?.let { it.cols * it.rows } ?: 1
        val increment = CheckBox(this).apply { text = "Auto-increment numbers for each of the $cells labels"; isChecked = cells > 1 }
        if (cells > 1 && template.fields.any { it.numeric }) box.addView(increment)

        box.addView(TextView(this).apply { text = "Print side (paper sensor workaround)" })
        val side = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, PrintSide.entries.toTypedArray())
            setSelection(prefs.getInt("side", 0))
        }
        box.addView(side)
        box.addView(TextView(this).apply { text = "Paper position in the printer (for labels narrower than A4)" })
        val paperPos = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, org.oricoprint.render.PaperPosition.entries.toTypedArray())
            setSelection(prefs.getInt("paper_pos", 0))
        }
        val paperOffset = EditText(this).apply {
            hint = "Fine shift mm (+ right, - left)"
            setText(prefs.getFloat("paper_offset", 0f).let { if (it == 0f) "" else it.toString() })
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        box.addView(row(paperPos, paperOffset))
        val vShift = EditText(this).apply {
            hint = "Vertical shift mm (- up, + down)"
            setText(prefs.getFloat("v_shift", 0f).let { if (it == 0f) "" else it.toString() })
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        box.addView(vShift)
        val density = EditText(this).apply {
            hint = "Print density (experimental, empty = printer default, try 1 to 15)"
            setText(prefs.getInt("density", -1).let { if (it < 0) "" else it.toString() })
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        box.addView(density)
        val autoPosition = CheckBox(this).apply {
            text = "Automatic paper positioning before print (C80)"
            isChecked = prefs.getBoolean("auto_paper_position", true)
        }
        box.addView(autoPosition)
        val printerAddress = prefs.getString("mac", "").orEmpty()
        val printerName = prefs.getString("printer_name", "Printer").orEmpty()
        box.addView(TextView(this).apply { text = if (printerAddress.isEmpty()) "No printer selected" else "$printerName\n$printerAddress" })
        box.addView(button("Find or choose printer") {
            prefs.edit().putInt("side", side.selectedItemPosition).apply {
                inputs.forEach { (key, value) -> putString("field_$key", value.text.toString()) }
            }.apply()
            startActivityForResult(Intent(this, PrinterPickerActivity::class.java), 3)
        })
        val preview = ZoomPreviewView(this)

        fun values(): List<Map<String, String>> {
            val base = inputs.mapValues { it.value.text.toString() }
            return List(cells) { i ->
                if (!increment.isChecked) base else base.mapValues { (k, v) ->
                    val f = template.fields.first { it.key == k }
                    if (f.numeric) v.toLongOrNull()?.let { n -> (n + i).toString().padStart(v.length, '0') } ?: v else v
                }
            }
        }
        fun pos() = paperPos.selectedItem as org.oricoprint.render.PaperPosition
        fun off() = paperOffset.text.toString().toFloatOrNull() ?: 0f
        fun vOff() = vShift.text.toString().toFloatOrNull() ?: 0f
        fun page() = preparePageContent(printRenderer.renderPage(template, values()),
            side = side.selectedItem as PrintSide, shiftMm = vOff(),
            landscape = template.pageWidthMm > template.pageHeightMm)
        fun build() = placeOnHead(page(), pos(), off(), printRenderer.dpi)
        fun previewImage(): android.graphics.Bitmap { val p = page()
            return org.oricoprint.render.HeadPlacement.preview(placeOnHead(p, pos(), off(), printRenderer.dpi), p.width, pos(), off(), printRenderer.dpi) }
        fun remember() = prefs.edit().putBoolean("auto_paper_position", autoPosition.isChecked).putInt("side", side.selectedItemPosition).putInt("paper_pos", paperPos.selectedItemPosition).putFloat("paper_offset", off()).putFloat("v_shift", vOff()).putInt("density", density.text.toString().toIntOrNull() ?: -1).apply {
            inputs.forEach { (k, v) -> putString("field_$k", v.text.toString()) } }.apply()

        box.addView(row(
            button("Preview") { remember(); preview.setImageBitmap(previewImage()) },
            button("Print") {
                if (printerAddress.isBlank()) { toast("Choose a printer first"); return@button }
                remember()
                val page = build(); preview.setImageBitmap(previewImage())
                val printDensity = density.text.toString().toIntOrNull()
                val positionPaper = autoPosition.isChecked
                thread {
                    val r = runCatching {
                        org.oricoprint.print.PrinterConnection.print(printerAddress, EscPosRasterProtocol(density = printDensity, autoPosition = positionPaper).encode(page))
                    }
                    runOnUiThread { toast(r.exceptionOrNull()?.let { "Print failed: ${it.message}" } ?: "Sent to printer") }
                }
            },
        ))
        // Experimental paper feed tests. Forward ESC J is standard and used by the C80 app (1B 4A n).
        // Reverse feed has no known C80 command yet: try both common ESC/POS variants and see which moves paper back.
        fun feed(name: String, bytes: ByteArray) {
            if (printerAddress.isBlank()) { toast("Choose a printer first"); return }
            thread {
                val r = runCatching { org.oricoprint.print.PrinterConnection.print(printerAddress, bytes) }
                runOnUiThread { toast(r.exceptionOrNull()?.let { "$name failed: ${it.message}" } ?: "$name sent") }
            }
        }
        val n = (5 / 25.4f * 203).toInt().toByte()   // 5 mm in dots
        box.addView(TextView(this).apply { text = "Paper feed test (5 mm, experimental)" })
        box.addView(row(
            button("Back (ESC K)") { feed("ESC K", byteArrayOf(0x1B, 0x4B, n)) },
            button("Back (ESC e)") { feed("ESC e", byteArrayOf(0x1B, 0x65, 5)) },
            button("Forward") { feed("ESC J", byteArrayOf(0x1B, 0x4A, n)) },
        ))
        box.addView(TextView(this).apply { text = "Pinch to zoom preview; drag to pan." })
        box.addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, dp(420)))
        preview.setImageBitmap(previewImage())
        // Live preview: re-render shortly after any setting or field changes.
        val refresh = Runnable { runCatching { preview.setImageBitmap(previewImage()) } }
        fun schedule() { preview.removeCallbacks(refresh); preview.postDelayed(refresh, 300) }
        val spinListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = schedule()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        side.onItemSelectedListener = spinListener
        paperPos.onItemSelectedListener = spinListener
        paperOffset.onText { schedule() }
        vShift.onText { schedule() }
        inputs.values.forEach { it.onText { schedule() } }
        increment.setOnCheckedChangeListener { _, _ -> schedule() }
    }


    // ================================================================ home & whole-page modes

    private var screen = "home"
    private var afterPicker: () -> Unit = { showPrint() }
    private val pending = HashMap<Int, (Int, Intent?) -> Unit>()
    private var nextReq = 100

    private fun launch(i: Intent, cb: (Int, Intent?) -> Unit) {
        val r = nextReq++; pending[r] = cb
        runCatching { startActivityForResult(i, r) }.onFailure { pending.remove(r); toast("No app for this: ${it.message}") }
    }

    /** Pick one or more files of the given types. */
    private fun pickFiles(types: Array<String>, multiple: Boolean = false, cb: (List<android.net.Uri>) -> Unit) =
        launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = if (types.size == 1) types[0] else "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, types); putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }) { res, d ->
            if (res != RESULT_OK || d == null) return@launch
            val list = d.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(d.data)
            if (list.isNotEmpty()) cb(list)
        }

    /** Camera photo saved to MediaStore (full resolution); the photo stays in the gallery. */
    private var afterCameraGrant: (() -> Unit)? = null

    private fun takePhoto(cb: (android.net.Uri) -> Unit) {
        // The app declares CAMERA (for barcode scanning), so Android also requires it for the camera app intent.
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            afterCameraGrant = { takePhoto(cb) }
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 7); return
        }
        val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "oricoprint_${System.currentTimeMillis()}.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg") }) ?: run { toast("Cannot create photo"); return }
        launch(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)) { res, _ ->
            if (res == RESULT_OK) cb(uri) else runCatching { contentResolver.delete(uri, null, null) }
        }
    }

    @Deprecated("simple navigation")
    override fun onBackPressed() {
        when (screen) {
            "home" -> super.onBackPressed()
            "print", "fields" -> showEditor()
            else -> showHome()
        }
    }

    private fun rollMm() = prefs.getInt("roll_mm", 210)
    private fun paperPx() = (rollMm() / 25.4f * printRenderer.dpi).toInt()

    /** Home: a printed "receipt" — printer ticket, paper width, then numbered modes grouped by what you want to do. */
    private fun showHome() {
        screen = "home"
        root.removeAllViews()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(22), dp(20), dp(28)) }
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // wordmark with a marker highlight
        box.addView(TextView(this).apply {
            text = android.text.SpannableString(" ORICO/PRINT ").apply {
                setSpan(android.text.style.BackgroundColorSpan(HILITE), 0, length, 0) }
            textSize = 30f; setTextColor(INK); typeface = MONO; letterSpacing = 0.02f })
        box.addView(TextView(this).apply { text = "open-source driver · C80 · 203 dpi"; typeface = Typeface.MONOSPACE; textSize = 12f
            setTextColor(MUTED); setPadding(dp(4), dp(6), 0, dp(14)) })

        // printer ticket
        val addr = prefs.getString("mac", "").orEmpty()
        box.addView(card(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "PRINTER"; typeface = MONO; textSize = 11f; setTextColor(MUTED); letterSpacing = 0.15f })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL
                    addView(TextView(context).apply { text = if (addr.isEmpty()) "not connected" else prefs.getString("printer_name", "Printer")
                        textSize = 18f; setTextColor(INK); setTypeface(null, Typeface.BOLD) })
                    addView(TextView(context).apply { text = addr.ifEmpty { "— — : — — : — —" }; typeface = Typeface.MONOSPACE; setTextColor(MUTED); textSize = 12f })
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(button(if (addr.isEmpty()) "Connect" else "Change") { afterPicker = { showHome() }
                    startActivityForResult(Intent(this@MainActivity, PrinterPickerActivity::class.java), 3) })
            })
            // paper width as a row of chips
            addView(TextView(context).apply { text = "PAPER"; typeface = MONO; textSize = 11f; setTextColor(MUTED); letterSpacing = 0.15f; setPadding(0, dp(12), 0, dp(4)) })
            val chips = LinearLayout(context)
            fun paintChips() {
                for (i in 0 until chips.childCount) (chips.getChildAt(i) as TextView).let { c ->
                    val on = c.tag == rollMm()
                    c.setTextColor(INK)
                    c.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(4).toFloat()
                        setColor(if (on) HILITE else Color.TRANSPARENT); setStroke(dp(1), if (on) INK else 0x33121212) }
                }
            }
            listOf(210, 100, 80, 75, 58).forEach { mm ->
                chips.addView(TextView(context).apply {
                    tag = mm; text = if (mm == 210) "A4" else "$mm"; typeface = MONO; textSize = 13f; gravity = Gravity.CENTER
                    setPadding(0, dp(8), 0, dp(8))
                    setOnClickListener { prefs.edit().putInt("roll_mm", mm).apply(); paintChips() }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            }
            paintChips(); addView(chips)
            addView(TextView(context).apply { text = "PAPER POSITION"; typeface = MONO; textSize = 11f
                setTextColor(MUTED); letterSpacing = 0.15f; setPadding(0, dp(12), 0, dp(4)) })
            val positions = LinearLayout(context)
            fun paintPositions() {
                val selected = prefs.getInt("paper_pos", 0).coerceIn(0, org.oricoprint.render.PaperPosition.entries.lastIndex)
                for (i in 0 until positions.childCount) (positions.getChildAt(i) as TextView).let { chip ->
                    val active = chip.tag == selected
                    chip.setTextColor(INK)
                    chip.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(4).toFloat()
                        setColor(if (active) HILITE else Color.TRANSPARENT); setStroke(dp(1), if (active) INK else 0x33121212) }
                }
            }
            listOf("LEFT", "CENTER", "RIGHT").forEachIndexed { index, title ->
                positions.addView(TextView(context).apply {
                    tag = index; text = title; typeface = MONO; textSize = 13f; gravity = Gravity.CENTER
                    contentDescription = "Paper position $title"
                    setPadding(0, dp(8), 0, dp(8))
                    setOnClickListener { prefs.edit().putInt("paper_pos", index).apply(); paintPositions() }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            }
            paintPositions(); addView(positions)
        }))

        var n = 0
        fun section(title: String) = box.addView(TextView(this).apply {
            text = "— $title"; typeface = MONO; textSize = 12f; setTextColor(MUTED); letterSpacing = 0.15f; setPadding(dp(2), dp(22), 0, dp(4)) })
        fun mode(title: String, hint: String, action: () -> Unit) {
            n++
            box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(2), dp(12), dp(4), dp(12)); background = ripple()
                addView(TextView(context).apply { text = "%02d".format(n); typeface = MONO; textSize = 13f; setTextColor(MUTED) },
                    LinearLayout.LayoutParams(dp(40), WRAP_CONTENT))
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL
                    addView(TextView(context).apply { text = title; textSize = 19f; setTextColor(INK); setTypeface(null, Typeface.BOLD) })
                    addView(TextView(context).apply { text = hint; textSize = 13f; setTextColor(MUTED) })
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(TextView(context).apply { text = "→"; textSize = 20f; setTextColor(INK) })
                setOnClickListener { action() }
            })
            box.addView(View(this).apply { background = android.graphics.drawable.GradientDrawable().apply {
                setStroke(dp(1), 0x40121212, dp(3).toFloat(), dp(3).toFloat()) } }, LinearLayout.LayoutParams(MATCH_PARENT, dp(2)))
        }
        section("MAKE")
        mode("Label", "design with text, codes, tables, drawings") { showEditor() }
        mode("Templates", "couriers, planners, stickers, memes") { openDialog() }
        mode("Notes", "type it, print it") { showNotes("") }
        section("COPY")
        mode("Scan", "camera → clean photocopy") { scanDocument(mutableListOf()) }
        mode("ID copy", "card or passport, front + back") { idCopy() }
        mode("Text scanner", "photo → editable text") { textScanner() }
        section("PRINT FILES")
        mode("Document", "PDF or plain text") { openDocument() }
        mode("Photo", "dithered for thermal paper") { getImages(true) { showPages(Pages.images(this, it, "Photo", rollMm(), photo = true,
            photoLengthMm = { prefs.getFloat("sheet_mm", if (rollMm() >= 200) 297f else rollMm() * 1.5f) },
            photoMarginsMm = { listOf("pad_l", "pad_t", "pad_r", "pad_b").map { key -> prefs.getFloat(key, 0f) } })) } }
        mode("Website", "whole page, split into sheets") { showWeb() }
        section("SETUP")
        mode("Calibrate paper", "test prints: find width, position, top") { showCalibration() }
        mode("Print settings", "side · position · shift · density") { printSettingsDialog() }
        mode("Troubleshooting", "fix connection, alignment, image and barcode problems") { troubleshootingDialog() }
        box.addView(TextView(this).apply { text = "\n· · · · · · · · · · · · · · · · · · ·\nthank you for printing freely"; typeface = Typeface.MONOSPACE
            textSize = 11f; setTextColor(MUTED); gravity = Gravity.CENTER })
    }

    /** Symptom-based help. This reports settings, not live printer status. */
    private fun troubleshootingDialog() {
        val topics = arrayOf("Printer not found", "Print cut off or shifted", "Blank or faint print",
            "Photo too large or rotated", "Barcode won't scan", "Paper feed or top margin", "Label editing")
        AlertDialog.Builder(this).setTitle("What is the problem?").setItems(topics) { _, i ->
            if (i == 0) {
                AlertDialog.Builder(this).setTitle(topics[i])
                    .setMessage("1. Turn on the printer.\n2. Turn on Bluetooth and allow the requested permissions.\n3. Disconnect the official app if it is connected.\n4. Tap Find printer and select the printer.")
                    .setPositiveButton("Find printer") { _, _ -> afterPicker = { showHome() }; startActivityForResult(Intent(this, PrinterPickerActivity::class.java), 3) }
                    .setNegativeButton("Close", null).show()
            } else if (i == 6) {
                AlertDialog.Builder(this).setTitle(topics[i])
                    .setMessage("Tap an item to select it. If it will not move, switch off Lock size and position in its properties. Pinch to zoom; drag empty canvas to move the label. For fill-in values, open Print.")
                    .setPositiveButton("Open editor") { _, _ -> showEditor() }.setNegativeButton("Close", null).show()
            } else showTroubleshootingAdjustment(i, topics[i])
        }.setNegativeButton("Close", null).show()
    }

    /** Values shown are suggestions only; nothing is changed until Apply is pressed. */
    private fun showTroubleshootingAdjustment(topic: Int, title: String) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun explain(text: String) { box.addView(TextView(this).apply { this.text = text; setPadding(0, dp(8), 0, dp(4)) }) }
        fun number(label: String, current: Float, hintText: String, signed: Boolean = false): EditText {
            explain(label + " — " + hintText)
            return EditText(this).apply {
                setText(fmt(current)); hint = hintText
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    (if (signed) InputType.TYPE_NUMBER_FLAG_SIGNED else 0)
            }.also { box.addView(it) }
        }
        fun choices(label: String, names: List<String>, index: Int): Spinner {
            explain(label)
            return Spinner(this).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, names)
                setSelection(index.coerceIn(0, names.lastIndex))
            }.also { box.addView(it) }
        }
        val width: EditText?; val length: EditText?; val position: Spinner?; val shift: EditText?
        val density: EditText?; val photoMode: Spinner?; val rotate: CheckBox?
        when (topic) {
            1, 5 -> {
                explain("First measure your paper with a ruler. These values describe the paper, not the size of the picture. Print a test after applying.")
                width = number("Paper width, mm", rollMm().toFloat(), "example: 100")
                length = number("Paper length, mm", prefs.getFloat("sheet_mm", if (rollMm() >= 200) 297f else rollMm() * 1.5f), "example: 150")
                position = choices("Where is the paper in the printer? Select the guide it touches.", listOf("Left", "Center", "Right"), prefs.getInt("paper_pos", 0))
                shift = number("Move image up or down, mm", prefs.getFloat("v_shift", 0f), "try -2 to move up, +2 to move down", true)
                explain("If the image is 2 mm too low, subtract 2 from the current value. If it is 2 mm too high, add 2. Paper feed and sensor behavior can also affect the result.")
                density = null; photoMode = null; rotate = null
            }
            2 -> {
                explain("First verify that thermal paper faces the print head and the battery is charged. If the print is faint, try changing density one step at a time.")
                val old = prefs.getInt("density", -1)
                density = number("Density", if (old < 0) 3f else old.toFloat(), "try 3; -1 uses printer default", true)
                explain("Density is experimental and may behave differently by printer. Print a small test; use -1 to restore the printer default.")
                width = null; length = null; position = null; shift = null; photoMode = null; rotate = null
            }
            3 -> {
                explain("Fit without cropping keeps the entire picture. Crop to fill cuts its edges; Stretch may distort it. Turn off auto-rotate if a picture unexpectedly turns 90 degrees.")
                val mode = runCatching { Pages.PhotoFit.valueOf(prefs.getString("photo_fit", null)
                    ?: if (prefs.getBoolean("photo_fill", false)) "CROP" else "FIT") }.getOrDefault(Pages.PhotoFit.FIT)
                photoMode = choices("Suggested: Fit without cropping", listOf("Fit without cropping", "Crop to fill", "Stretch to fill"), 0)
                explain("Current: " + when (mode) { Pages.PhotoFit.FIT -> "Fit without cropping"; Pages.PhotoFit.CROP -> "Crop to fill"; Pages.PhotoFit.STRETCH -> "Stretch to fill" })
                rotate = CheckBox(this).apply { text = "Auto-rotate photos to match paper (suggested: off)"; isChecked = false }; box.addView(rotate)
                width = number("Paper width, mm", rollMm().toFloat(), "example: 100")
                length = number("Paper length, mm", prefs.getFloat("sheet_mm", if (rollMm() >= 200) 297f else rollMm() * 1.5f), "example: 150")
                position = null; shift = null; density = null
            }
            else -> {
                explain("Print a test barcode and scan it. Try increasing its width and height in the label editor; leave blank white space around it. Small bars may be unreadable at printer resolution.")
                explain("This assistant does not change barcode data or resize your existing label.")
                width = null; length = null; position = null; shift = null; density = null; photoMode = null; rotate = null
            }
        }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(padded(box)) })
            .setPositiveButton(if (topic == 4) "Close" else "Apply", null)
            .setNeutralButton("Calibrate") { _, _ -> showCalibration() }.setNegativeButton("Cancel", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (topic == 4) { dialog.dismiss(); return@setOnClickListener }
                val w = width?.text?.toString()?.toFloatOrNull(); val h = length?.text?.toString()?.toFloatOrNull()
                val v = shift?.text?.toString()?.toFloatOrNull(); val d = density?.text?.toString()?.toIntOrNull()
                if ((width != null && (w == null || w < 1f || w > 216f)) ||
                    (length != null && (h == null || h < 10f || h > 2000f)) ||
                    (shift != null && (v == null || v !in -100f..100f)) ||
                    (density != null && (d == null || d !in -1..255))) {
                    toast("Check values: width 1–216 mm, length 10–2000 mm, shift -100–100 mm, density -1–255")
                    return@setOnClickListener
                }
                val changes = prefs.edit()
                if (w != null) changes.putInt("roll_mm", Math.round(w))
                if (h != null) changes.putFloat("sheet_mm", h)
                if (position != null) changes.putInt("paper_pos", position.selectedItemPosition)
                if (v != null) changes.putFloat("v_shift", v)
                if (d != null) changes.putInt("density", d)
                if (photoMode != null) changes.putString("photo_fit", Pages.PhotoFit.entries[photoMode.selectedItemPosition].name)
                if (rotate != null) changes.putBoolean("photo_rotate", rotate.isChecked)
                changes.apply(); loadPhotoFilter(); dialog.dismiss(); showHome(); toast("Settings saved; print a test")
            }
        }
        dialog.show(); dialog.keyboardFriendly()
    }

    private fun openDocument(): Unit = pickFiles(arrayOf("application/pdf", "text/plain")) { list ->
        val uri = list[0]
        val type = contentResolver.getType(uri).orEmpty()
        if (type.startsWith("text")) {
            showNotes(runCatching { contentResolver.openInputStream(uri)!!.bufferedReader().readText() }.getOrDefault(""))
        } else runCatching { showPages(Pages.pdf(this, uri, "Document", rollMm())) }.onFailure { toast("Cannot open PDF: ${it.message}") }
    }

    /** Scan: one camera photo per page, cleaned up like a photocopy; add more pages before printing. */
    private fun scanDocument(pagesSoFar: MutableList<android.net.Uri>): Unit = getImages(true) { uris ->
        pagesSoFar += uris
        showPages(Pages.images(this, pagesSoFar.toList(), "Scan", rollMm(), transform = { Pages.enhanceDocument(it) }, dither = false),
            extra = button("＋ Add page") { scanDocument(pagesSoFar) })
    }

    private fun textScanner(): Unit = getImages(false) { uris -> val uri = uris[0]
        toast("Reading text…")
        thread {
            val text = runCatching { DigitOcr.readText(this, uri) }.getOrDefault("")
            runOnUiThread { if (text.isBlank()) toast("No text found") else showNotes(text) }
        }
    }

    private fun idCopy() {
        val kinds = listOf(Triple("ID card", 85.6f, 54f), Triple("Bank card", 85.6f, 54f), Triple("Passport page", 125f, 88f))
        AlertDialog.Builder(this).setTitle("ID copy").setItems(kinds.map { it.first }.toTypedArray()) { _, k ->
            val (name, w, h) = kinds[k]
            toast("Choose the FRONT side")
            getImages(false) { f ->
                AlertDialog.Builder(this).setTitle("Back side?").setMessage("Add the back side under the front?")
                    .setPositiveButton("Choose back") { _, _ ->
                        getImages(false) { b -> showPages(Pages.idCopy(this, f[0], b[0], w, h, name, rollMm())) } }
                    .setNegativeButton("Front only") { _, _ -> showPages(Pages.idCopy(this, f[0], null, w, h, name, rollMm())) }.show()
            }
        }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }

    private fun showNotes(initial: String) {
        screen = "notes"
        root.removeAllViews()
        root.addView(titleBar("Notes", "Preview") {}.also { bar ->
            (bar.getChildAt(bar.childCount - 1) as TextView).setOnClickListener {
                val t = (root.findViewWithTag<EditText>("notes")).text.toString()
                val size = root.findViewWithTag<EditText>("size").text.toString().toFloatOrNull() ?: 12f
                prefs.edit().putString("notes", t).apply()
                if (t.isNotBlank()) showPages(Pages.text(t, size, "Notes", rollMm()))
            }
        })
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        box.addView(row(TextView(this).apply { text = "Text size pt"; setTextColor(MUTED) },
            EditText(this).apply { tag = "size"; setText("12"); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }))
        box.addView(EditText(this).apply {
            tag = "notes"; gravity = Gravity.TOP; hint = "Type, paste or scan text…"
            setText(initial.ifEmpty { prefs.getString("notes", "") }); background = null
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    }

    private fun showWeb() {
        screen = "web"
        root.removeAllViews()
        root.addView(titleBar("Website", "") {})
        val web = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true; settings.loadWithOverviewMode = true; settings.useWideViewPort = true
            webViewClient = android.webkit.WebViewClient()
        }
        val url = EditText(this).apply { hint = "https://…"; setText(prefs.getString("web_url", "https://")); setSingleLine()
            inputType = InputType.TYPE_TEXT_VARIATION_URI }
        fun go() { val u = url.text.toString().let { if (it.startsWith("http")) it else "https://$it" }
            prefs.edit().putString("web_url", u).apply(); web.loadUrl(u) }
        url.setOnEditorActionListener { _, _, _ -> go(); true }
        root.addView(LinearLayout(this).apply { setPadding(dp(12), dp(4), dp(12), dp(4)); gravity = Gravity.CENTER_VERTICAL
            addView(url, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); addView(button("Go") { go() }) })
        root.addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(LinearLayout(this).apply { setPadding(dp(12), dp(6), dp(12), dp(10))
            addView(primary("Capture page for printing") {
                // draw the whole document, not only the visible part
                @Suppress("DEPRECATION") val h = (web.contentHeight * web.scale).toInt().coerceIn(1, 30000)
                val shot = android.graphics.Bitmap.createBitmap(web.width, h, android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(shot); c.drawColor(Color.WHITE); c.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat()); web.draw(c)
                showPages(Pages.split(shot, web.title ?: "Website", rollMm()))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) })
        if (url.text.length > 8) go()
    }

    /** Preview of a multi-page job with one big Print button. */
    private var lastPages: Pair<Pages.Source, View?>? = null

    private fun showPages(src: Pages.Source, extra: View? = null) {
        screen = "pages"; lastPages = src to extra
        root.removeAllViews()
        root.addView(titleBar(src.title, "SETTINGS") { printSettingsDialog() })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        list.addView(TextView(this).apply { text = "${src.count} page${if (src.count == 1) "" else "s"} · paper ${rollMm()} mm"; setTextColor(MUTED) })
        extra?.let { list.addView(it) }
        val thumbW = (resources.displayMetrics.widthPixels - dp(32)).coerceAtMost(dp(420))
        for (i in 0 until minOf(src.count, 40)) {
            val iv = ImageView(this).apply { adjustViewBounds = true; elevation = dp(2).toFloat(); setBackgroundColor(Color.WHITE) }
            list.addView(iv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(8), 0, dp(4)) })
            thread { val b = runCatching {
                if (!src.photo) src.render(i, thumbW) else {
                    val previewWidth = minOf(thumbW, paperPx())
                    val previewDpi = (printRenderer.dpi.toFloat() * previewWidth / paperPx()).toInt().coerceAtLeast(1)
                    val previewHeadDots = (1728f * previewWidth / paperPx()).toInt().coerceAtLeast(previewWidth)
                    val page = src.render(i, previewWidth)
                    val prepared = preparePage(page, photo = true, dpi = previewDpi, headDots = previewHeadDots)
                    val paperWidth = previewWidth.coerceAtMost(prepared.width)
                    val free = prepared.width - paperWidth
                    val base = when (org.oricoprint.render.PaperPosition.entries[prefs.getInt("paper_pos", 0).coerceIn(0, org.oricoprint.render.PaperPosition.entries.lastIndex)]) {
                        org.oricoprint.render.PaperPosition.LEFT -> 0
                        org.oricoprint.render.PaperPosition.CENTER -> free / 2
                        org.oricoprint.render.PaperPosition.RIGHT -> free
                    }
                    android.graphics.Bitmap.createBitmap(prepared, base, 0, paperWidth, prepared.height)
                }
            }.getOrNull(); runOnUiThread { b?.let(iv::setImageBitmap) } }
        }
        if (src.count > 40) list.addView(TextView(this).apply { text = "… ${src.count - 40} more pages"; setTextColor(MUTED) })
        val status = TextView(this).apply { setTextColor(MUTED); gravity = Gravity.CENTER }
        root.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(6), dp(16), dp(10)); setBackgroundColor(BG)
            addView(status)
            addView(primary("Print ${src.count} page${if (src.count == 1) "" else "s"}") { printPages(src, status) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
    }

    /** Shared page transform and print-head placement for labels and imported pages. */
    private fun preparePageContent(page: android.graphics.Bitmap, photo: Boolean = false,
                                   dpi: Int = printRenderer.dpi,
                                   side: PrintSide = PrintSide.entries[prefs.getInt("side", 0).coerceIn(0, PrintSide.entries.lastIndex)],
                                   shiftMm: Float = prefs.getFloat("v_shift", 0f),
                                   landscape: Boolean = false): android.graphics.Bitmap {
        // Photo margins are already inside the chosen paper dimensions in Pages.images.
        var result = if (photo) page else padded(page)
        if (landscape) result = PageTransform.rotate90(result)
        result = PageTransform.apply(result, side)
        return org.oricoprint.render.VerticalShift.apply(result, shiftMm, dpi)
    }

    private fun placeOnHead(page: android.graphics.Bitmap,
                            position: org.oricoprint.render.PaperPosition,
                            offsetMm: Float, dpi: Int, headDots: Int = 1728): android.graphics.Bitmap =
        org.oricoprint.render.HeadPlacement.apply(page, position, offsetMm, dpi, headDots)

    private fun preparePage(page: android.graphics.Bitmap, photo: Boolean = false,
                            dpi: Int = printRenderer.dpi, headDots: Int = 1728): android.graphics.Bitmap {
        val content = preparePageContent(page, photo, dpi)
        val position = org.oricoprint.render.PaperPosition.entries[
            prefs.getInt("paper_pos", 0).coerceIn(0, org.oricoprint.render.PaperPosition.entries.lastIndex)]
        return placeOnHead(content, position, prefs.getFloat("paper_offset", 0f), dpi, headDots)
    }

    private fun loadPhotoFilter() {
        Pages.photoAutoRotate = prefs.getBoolean("photo_rotate", true)
        Pages.photoFit = runCatching { Pages.PhotoFit.valueOf(prefs.getString("photo_fit", null)
            ?: if (prefs.getBoolean("photo_fill", false)) "CROP" else "FIT") }.getOrDefault(Pages.PhotoFit.FIT)
        Pages.photoFilter = org.oricoprint.render.FilterSettings(
            org.oricoprint.render.ImageFilter.entries[prefs.getInt("photo_filter", 0).coerceIn(0, org.oricoprint.render.ImageFilter.entries.lastIndex)],
            prefs.getFloat("photo_bright", 0f), prefs.getFloat("photo_contrast", 0f), prefs.getFloat("photo_threshold", 128f).toInt(),
            gamma = prefs.getFloat("photo_gamma", 1f), sharpen = prefs.getFloat("photo_sharpen", 0f), strength = prefs.getFloat("photo_strength", 100f))
    }

    /** Global page padding from Print settings, applied in every mode. */
    private fun padded(page: android.graphics.Bitmap): android.graphics.Bitmap {
        var p = org.oricoprint.render.PagePadding.apply(page,
            prefs.getFloat("pad_l", 0f), prefs.getFloat("pad_t", 0f), prefs.getFloat("pad_r", 0f), prefs.getFloat("pad_b", 0f), printRenderer.dpi)
        // "Fill remaining space with white": extend a small label to a full sheet so the printer feeds the whole page.
        if (prefs.getBoolean("fill_page", false)) {
            val full = (prefs.getFloat("sheet_mm", 297f) / 25.4f * printRenderer.dpi).toInt()
            if (p.height < full) p = org.oricoprint.render.PagePadding.apply(p, 0f, 0f, 0f,
                (full - p.height) * 25.4f / printRenderer.dpi, printRenderer.dpi)
        }
        return p
    }

    private fun printPages(src: Pages.Source, status: TextView) {
        val addr = prefs.getString("mac", "").orEmpty()
        if (addr.isBlank()) { toast("Choose a printer first"); afterPicker = { showHome() }
            startActivityForResult(Intent(this, PrinterPickerActivity::class.java), 3); return }
        val protocol = EscPosRasterProtocol(density = prefs.getInt("density", -1).takeIf { it >= 0 },
            autoPosition = prefs.getBoolean("auto_paper_position", true))
        thread {
            val r = runCatching {
                for (i in 0 until src.count) {
                    runOnUiThread { status.text = "Printing page ${i + 1} of ${src.count}…" }
                    org.oricoprint.print.PrinterConnection.print(addr, protocol.encode(preparePage(src.render(i, paperPx()), photo = src.photo)))
                }
            }
            runOnUiThread { status.text = r.exceptionOrNull()?.let { "Print failed: ${it.message}" } ?: "Sent ${src.count} page(s)" }
        }
    }

    /** Printer settings shared by every mode (also editable on the label print screen). */
    private fun printSettingsDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun label(t: String) = box.addView(TextView(this).apply { text = t; setTextColor(MUTED); setPadding(0, dp(8), 0, 0) })
        fun spin(items: Array<*>, key: String) = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, items); setSelection(prefs.getInt(key, 0)) }.also { box.addView(it) }
        fun numEdit(key: String, def: Float) = EditText(this).apply {
            setText(prefs.getFloat(key, def).let { if (it == 0f) "" else fmt(it) }); hint = "0"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED }.also { box.addView(it) }
        label("Print side"); val side = spin(PrintSide.entries.toTypedArray(), "side")
        label("Paper position"); val pos = spin(org.oricoprint.render.PaperPosition.entries.toTypedArray(), "paper_pos")
        label("Fine shift mm (+ right)"); val off = numEdit("paper_offset", 0f)
        label("Vertical shift mm (- up)"); val vs = numEdit("v_shift", 0f)
        label("Page padding mm: left · top · right · bottom")
        fun padEdit(key: String) = EditText(this).apply { setText(prefs.getFloat(key, 0f).let { if (it == 0f) "" else fmt(it) }); hint = "0"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
        val pl = padEdit("pad_l"); val pt = padEdit("pad_t"); val pr = padEdit("pad_r"); val pb = padEdit("pad_b")
        box.addView(row(pl, pt, pr, pb))
        val rot = CheckBox(this).apply { text = "Photos: auto-rotate to match the page (use the whole label)"; isChecked = prefs.getBoolean("photo_rotate", true) }
        box.addView(rot)
        label("Photo sizing")
        val photoModes = Pages.PhotoFit.entries
        val photoSizing = Spinner(this).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("Fit without cropping", "Crop to fill", "Stretch to fill"))
            val current = runCatching { Pages.PhotoFit.valueOf(prefs.getString("photo_fit", null)
                ?: if (prefs.getBoolean("photo_fill", false)) "CROP" else "FIT") }.getOrDefault(Pages.PhotoFit.FIT)
            setSelection(photoModes.indexOf(current))
        }
        box.addView(photoSizing)
        label("Photo filter (Photo, Scan-free modes, ID copy)")
        val pf = spin(org.oricoprint.render.ImageFilter.entries.toTypedArray(), "photo_filter")
        val pv = HashMap<String, Float>()
        fun ps(title: String, key: String, def: Float, mn: Float, mx: Float, st: Float) {
            pv[key] = prefs.getFloat(key, def); box.addView(slider(title, pv[key]!!, mn, mx, st) { pv[key] = it }) }
        ps("Brightness", "photo_bright", 0f, -100f, 100f, 1f); ps("Contrast", "photo_contrast", 0f, -100f, 100f, 1f)
        ps("Gamma", "photo_gamma", 1f, 0.2f, 3f, 0.05f); ps("Threshold", "photo_threshold", 128f, 1f, 254f, 1f)
        ps("Sharpen", "photo_sharpen", 0f, 0f, 100f, 1f); ps("Dither strength %", "photo_strength", 100f, 0f, 100f, 1f)
        val fill = CheckBox(this).apply { text = "Fill remaining space with white (print full sheet)"; isChecked = prefs.getBoolean("fill_page", false) }
        box.addView(fill)
        label("Paper length mm (used by Photo; A4 = 297)"); val sheet = numEdit("sheet_mm", if (rollMm() >= 200) 297f else rollMm() * 1.5f)
        label("Density (empty = printer default)")
        val dens = EditText(this).apply { setText(prefs.getInt("density", -1).let { if (it < 0) "" else "$it" }); inputType = InputType.TYPE_CLASS_NUMBER }.also { box.addView(it) }
        val auto = CheckBox(this).apply { text = "Automatic paper positioning (C80)"; isChecked = prefs.getBoolean("auto_paper_position", true) }.also { box.addView(it) }
        AlertDialog.Builder(this).setTitle("Print settings").setView(ScrollView(this).apply { addView(padded(box)) })
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putInt("side", side.selectedItemPosition).putInt("paper_pos", pos.selectedItemPosition)
                    .putFloat("paper_offset", off.text.toString().toFloatOrNull() ?: 0f).putFloat("v_shift", vs.text.toString().toFloatOrNull() ?: 0f)
                    .putInt("density", dens.text.toString().toIntOrNull() ?: -1).putBoolean("auto_paper_position", auto.isChecked)
                    .putFloat("pad_l", pl.text.toString().toFloatOrNull() ?: 0f).putFloat("pad_t", pt.text.toString().toFloatOrNull() ?: 0f)
                    .putFloat("pad_r", pr.text.toString().toFloatOrNull() ?: 0f).putFloat("pad_b", pb.text.toString().toFloatOrNull() ?: 0f)
                    .putBoolean("fill_page", fill.isChecked).putFloat("sheet_mm", sheet.text.toString().toFloatOrNull()?.takeIf { it > 0 } ?: 297f)
                    .putBoolean("photo_rotate", rot.isChecked).putString("photo_fit", photoModes[photoSizing.selectedItemPosition].name)
                    .putInt("photo_filter", pf.selectedItemPosition).apply { pv.forEach { (k, v) -> putFloat(k, v) } }.apply()
                loadPhotoFilter()
                // redraw whatever is on screen with the new settings
                when (screen) {
                    "pages" -> lastPages?.let { (src, extra) -> (extra?.parent as? android.view.ViewGroup)?.removeView(extra); showPages(src, extra) }
                    "print" -> showPrint()
                }
            }.setNegativeButton("Cancel", null).show().keyboardFriendly()
    }


    // ================================================================ calibration wizard

    private val HEAD_DOTS = 1728                       // C80 print head, about 216 mm at 203 dpi
    private fun mmPx(v: Float) = v / 25.4f * printRenderer.dpi

    /** Sends a bitmap that already spans the whole head, bypassing paper placement (used for calibration). */
    private fun printRaw(bmp: android.graphics.Bitmap, status: TextView) {
        val addr = prefs.getString("mac", "").orEmpty()
        if (addr.isBlank()) { toast("Choose a printer first"); return }
        val protocol = EscPosRasterProtocol(density = prefs.getInt("density", -1).takeIf { it >= 0 },
            autoPosition = prefs.getBoolean("auto_paper_position", true))
        status.text = "Printing…"
        thread {
            val r = runCatching { org.oricoprint.print.PrinterConnection.print(addr, protocol.encode(bmp)) }
            runOnUiThread { status.text = r.exceptionOrNull()?.let { "Print failed: ${it.message}" } ?: "Sent. Look at the paper." }
        }
    }

    /** Step 1: big numbers 1..21, one per 10 mm column across the whole head. */
    private fun coarseStrip(): android.graphics.Bitmap {
        val h = mmPx(45f).toInt()
        val b = android.graphics.Bitmap.createBitmap(HEAD_DOTS, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); c.drawColor(Color.WHITE)
        val line = android.graphics.Paint().apply { color = Color.BLACK; strokeWidth = 3f }
        val num = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; textSize = mmPx(8f); typeface = Typeface.DEFAULT_BOLD; textAlign = android.graphics.Paint.Align.CENTER }
        var i = 0
        while (mmPx(i * 10f) < HEAD_DOTS) {
            val x = mmPx(i * 10f)
            c.drawLine(x, 0f, x, h.toFloat(), line)
            c.drawText("${i + 1}", x + mmPx(5f), mmPx(14f), num)
            c.drawText("${i + 1}", x + mmPx(5f), mmPx(36f), num)
            i++
        }
        c.drawLine(0f, mmPx(22f), HEAD_DOTS.toFloat(), mmPx(22f), line)
        return b
    }

    /** Step 2: millimetre ruler across the head (numbers every 10 mm) and down the side (top offset). */
    private fun fineRuler(): android.graphics.Bitmap {
        val h = mmPx(70f).toInt()
        val b = android.graphics.Bitmap.createBitmap(HEAD_DOTS, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); c.drawColor(Color.WHITE)
        val p = android.graphics.Paint().apply { color = Color.BLACK; strokeWidth = 2f }
        val t = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; textSize = mmPx(3.2f); textAlign = android.graphics.Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        var mm = 0
        while (mmPx(mm.toFloat()) < HEAD_DOTS) {
            val x = mmPx(mm.toFloat()); val len = if (mm % 10 == 0) 9f else if (mm % 5 == 0) 6f else 3f
            for (y0 in listOf(0f, 30f)) c.drawLine(x, mmPx(y0), x, mmPx(y0 + len), p)   // two rulers: top and middle
            if (mm % 10 == 0) { c.drawText("$mm", x, mmPx(13f), t); c.drawText("$mm", x, mmPx(43f), t) }
            mm++
        }
        // vertical rulers every 50 mm: read the first visible mm from the top
        for (x0 in 0 until 220 step 50) {
            for (y in 0..69) { val len = if (y % 10 == 0) 7f else if (y % 5 == 0) 4.5f else 2.5f
                c.drawLine(mmPx(x0 + 2f), mmPx(y.toFloat()), mmPx(x0 + 2f + len), mmPx(y.toFloat()), p)
                if (y % 10 == 0 && y > 0) c.drawText("$y", mmPx(x0 + 14f), mmPx(y + 1.2f), t) }
        }
        return b
    }

    /** Step 3: frame + 10 mm grid of the calibrated paper, printed through the normal pipeline. */
    private fun checkFrame(): android.graphics.Bitmap {
        val w = paperPx()
        val lengthMm = prefs.getFloat("sheet_mm", if (rollMm() >= 200) 297f else rollMm() * 1.5f).coerceIn(10f, 2000f)
        val h = mmPx(lengthMm).toInt().coerceAtLeast(8)
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b); c.drawColor(Color.WHITE)
        val thin = android.graphics.Paint().apply { color = Color.BLACK; strokeWidth = 1f }
        val bold = android.graphics.Paint().apply { color = Color.BLACK; strokeWidth = 4f; style = android.graphics.Paint.Style.STROKE }
        var x = 0f; while (x < w) { c.drawLine(x, 0f, x, h.toFloat(), thin); x += mmPx(10f) }
        var y = 0f; while (y < h) { c.drawLine(0f, y, w.toFloat(), y, thin); y += mmPx(10f) }
        c.drawRect(2f, 2f, w - 2f, h - 2f, bold)
        c.drawRect(mmPx(3f), mmPx(3f), w - mmPx(3f), h - mmPx(3f), bold)
        val t = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = mmPx(4f); textAlign = android.graphics.Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        c.drawRect(w / 2f - mmPx(30f), h / 2f - mmPx(5f), w / 2f + mmPx(30f), h / 2f + mmPx(4f), android.graphics.Paint().apply { color = Color.WHITE })
        c.drawText("${rollMm()} mm · outer frame on the edge", w / 2f, h / 2f + mmPx(1.5f), t)
        return b
    }

    private fun showCalibration() {
        screen = "calib"
        root.removeAllViews()
        root.addView(titleBar("Calibrate paper", "") {})
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(24)) }
        root.addView(ScrollView(this).apply { addView(box) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val status = TextView(this).apply { setTextColor(MUTED); typeface = Typeface.MONOSPACE }
        fun step(n: String, title: String, text: String) {
            box.addView(TextView(this).apply { this.text = "$n  $title"; typeface = MONO; textSize = 16f; setTextColor(INK); setPadding(0, dp(18), 0, dp(4)) })
            box.addView(TextView(this).apply { this.text = text; setTextColor(MUTED) })
        }
        fun numField(hint: String, v: String = "") = EditText(this).apply { this.hint = hint; setText(v)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
        box.addView(TextView(this).apply { text = "Load the paper as you normally print. Measure its length with a ruler; for a 100 × 150 mm label enter 150 below. Test prints use the current printer connection." })
        val paperLength = numField("Paper length in mm, for example 150", fmt(prefs.getFloat("sheet_mm", if (rollMm() >= 200) 297f else rollMm() * 1.5f)))
        box.addView(paperLength)
        box.addView(button("Save paper length") {
            val value = paperLength.text.toString().toFloatOrNull()
            if (value == null || value !in 10f..2000f) { toast("Enter a paper length between 10 and 2000 mm"); return@button }
            prefs.edit().putFloat("sheet_mm", value).apply(); toast("Paper length saved: ${fmt(value)} mm")
        })
        box.addView(status)

        step("01", "Which numbers do you see?", "Prints big numbers 1, 2, 3… one every 10 mm across the whole print head. " +
            "On the printout, find the first and last complete numbers, reading left to right. Example: if you see 12 through 21, enter 12 and 21. This is only a rough estimate.")
        box.addView(primary("Print numbers") { printRaw(coarseStrip(), status) })
        box.addView(TextView(this).apply { text = "First complete number                     Last complete number" })
        val first = numField("e.g. 12"); val last = numField("e.g. 21")
        box.addView(row(first, last))
        box.addView(button("Apply rough width") {
            val f = first.text.toString().toFloatOrNull(); val l = last.text.toString().toFloatOrNull()
            val maxNumber = kotlin.math.ceil(HEAD_DOTS * 25.4f / printRenderer.dpi / 10f).toInt()
            if (f == null || l == null || f % 1f != 0f || l % 1f != 0f || f < 1f || l > maxNumber || l < f) {
                toast("Enter whole numbers between 1 and $maxNumber, first not greater than last"); return@button
            }
            val left = (f - 1) * 10f; val width = ((l - f + 1) * 10f).toInt()
            prefs.edit().putInt("paper_pos", 0).putFloat("paper_offset", left).putInt("roll_mm", width).apply()
            showCalibration()
            toast("Estimated $width mm wide; continue with step 02")
        })

        step("02", "Read the millimetres", "Prints a millimetre ruler across the head and down the side. " +
            "Read the horizontal ruler at the paper's left and right edges. Example: left 116, right 216 means 100 mm wide. On a vertical ruler, read the first visible mark from the top; if zero is visible, enter 0. Existing values below are estimates, not measurements.")
        box.addView(primary("Print ruler") { printRaw(fineRuler(), status) })
        val headWidthMm = HEAD_DOTS * 25.4f / printRenderer.dpi
        val freeMm = (headWidthMm - rollMm()).coerceAtLeast(0f)
        val paperPosition = org.oricoprint.render.PaperPosition.entries[
            prefs.getInt("paper_pos", 0).coerceIn(0, org.oricoprint.render.PaperPosition.entries.lastIndex)]
        val baseMm = when (paperPosition) {
            org.oricoprint.render.PaperPosition.LEFT -> 0f
            org.oricoprint.render.PaperPosition.CENTER -> freeMm / 2f
            org.oricoprint.render.PaperPosition.RIGHT -> freeMm
        }
        val currentLeft = baseMm + prefs.getFloat("paper_offset", 0f)
        val lmm = numField("left edge mm", fmt(currentLeft))
        val rmm = numField("right edge mm", fmt(currentLeft + rollMm()))
        val top = numField("top mm hidden", fmt((-prefs.getFloat("v_shift", 0f)).coerceAtLeast(0f)))
        box.addView(TextView(this).apply { text = "Left edge mm                 Right edge mm                 First visible top mm" })
        box.addView(row(lmm, rmm, top))
        box.addView(button("Apply exact values") {
            val l = lmm.text.toString().toFloatOrNull(); val r = rmm.text.toString().toFloatOrNull()
            val t = top.text.toString().toFloatOrNull()
            val maxMm = HEAD_DOTS * 25.4f / printRenderer.dpi
            if (l == null || r == null || t == null || l < 0f || r > maxMm || r <= l || t !in 0f..69f) {
                toast("Enter left and right within 0–${fmt(maxMm)} mm and top between 0 and 69 mm"); return@button
            }
            prefs.edit().putInt("paper_pos", 0).putFloat("paper_offset", l).putInt("roll_mm", Math.round(r - l))
                .putFloat("v_shift", -t).apply()
            status.text = "Saved: width ${Math.round(r - l)} mm, left ${fmt(l)} mm, top shift ${fmt(-t)} mm. Check with step 03."
            toast("Calibration saved. Print the check frame in step 03.")
        })

        step("03", "Check frame", "Prints a frame and 10 mm grid at the selected paper width and configured paper length. " +
            "Only paper position, fine shift and vertical shift are applied; page padding, print-side rotation and fill are ignored. " +
            "The outer line should sit on the paper edges and the inner line 3 mm inside should be visible.")
        box.addView(primary("Print check frame") {
            val shift = prefs.getFloat("v_shift", 0f)
            val position = org.oricoprint.render.PaperPosition.entries[
                prefs.getInt("paper_pos", 0).coerceIn(0, org.oricoprint.render.PaperPosition.entries.lastIndex)]
            val frame = org.oricoprint.render.VerticalShift.apply(checkFrame(), shift, printRenderer.dpi)
            printRaw(placeOnHead(frame, position, prefs.getFloat("paper_offset", 0f), printRenderer.dpi), status)
        })
    }

    // ---------------------------------------------------------------- small view helpers

    /**
     * Material-style top app bar: title + subtitle, "Add" menu, primary Print action and an overflow menu.
     */
    private fun appBar() = LinearLayout(this).apply {
        setBackgroundColor(BG); gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        addView(barIcon("‹", "Home") { showHome() }.apply { textSize = 30f })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = template.name; textSize = 17f; setTextColor(INK); typeface = MONO
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setTypeface(null, Typeface.BOLD) })
            val (w, h) = template.labelSizeMm()
            addView(TextView(context).apply { text = "${fmt(w)} × ${fmt(h)} mm · ${template.elements.size} items"
                textSize = 12f; setTextColor(MUTED) })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(barIcon("＋", "Add") { v -> menu(v, "Text" to { add(Element.Text(5f, 5f, 40f, 8f, "Text")) },
            "Barcode / QR" to { barcodeDialog() }, "Image" to { pickImage(-1) }, "Box / line" to { add(Element.Rect(2f, 2f, 30f, 20f)) },
            "Table" to { add(Element.Table(5f, 5f, 60f, 24f, 3, 3, "Item|Qty|Price\n|\n|", header = true)) },
            "Emoji" to { emojiDialog() }, "Drawing" to { drawDialog() }) })
        addView(TextView(context).apply {
            text = "PRINT"; textSize = 14f; setTextColor(INK); typeface = MONO; letterSpacing = 0.1f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(HILITE); setStroke(dp(2), INK) }
            setOnClickListener { showPrint() }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(4); marginEnd = dp(2) })
        addView(barIcon("⋮", "More") { v -> menu(v, "New from template…" to { newTemplate() }, "Open…" to { openDialog() },
            "Save…" to { saveDialog() }, "Fill-in fields…" to { editFields() }, "Page setup…" to { editPage() }) })
    }

    private fun barIcon(glyph: String, desc: String, color: Int = INK, onClick: (View) -> Unit) = TextView(this).apply {
        text = glyph; textSize = 22f; setTextColor(color); gravity = Gravity.CENTER; contentDescription = desc
        minWidth = dp(48); minHeight = dp(48)
        val ta = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
        background = ta.getDrawable(0); ta.recycle()
        setOnClickListener { onClick(it) }
    }

    private fun menu(anchor: View, vararg items: Pair<String, () -> Unit>) = PopupMenu(this, anchor).apply {
        items.forEachIndexed { i, (t, _) -> menu.add(0, i, i, t) }
        setOnMenuItemClickListener { items[it.itemId].second(); true }
    }.show()

    /** Minimal light header: back arrow, title, one text action. */
    private fun titleBar(title: String, action: String, onAction: () -> Unit) = LinearLayout(this).apply {
        setBackgroundColor(BG); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), dp(8), dp(4))
        addView(barIcon("‹", "Back", INK) { onBackPressed() }.apply { textSize = 30f })
        addView(TextView(context).apply { text = title.uppercase(); textSize = 16f; setTextColor(INK); maxLines = 1; letterSpacing = 0.06f
            ellipsize = android.text.TextUtils.TruncateAt.END; typeface = MONO },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (action.isNotEmpty()) addView(TextView(context).apply {
            text = action; textSize = 14f; setTextColor(INK); typeface = MONO; setPadding(dp(12), dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(HILITE) }
            setOnClickListener { onAction() } }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
    }

    private fun ripple() = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { val d = it.getDrawable(0); it.recycle(); d }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
    }

    private fun padded(v: View) = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(v) }

    private fun button(t: String, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(INK); stateListAnimator = null; minHeight = dp(44)
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22000000),
            android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(Color.WHITE); setStroke(dp(1), INK) }, null)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { f() } }

    private fun primary(t: String, f: () -> Unit) = button(t, f).apply {
        setTextColor(HILITE); typeface = MONO; minHeight = dp(54); letterSpacing = 0.08f
        text = text.toString().uppercase()
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
            android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(INK) }, null) }

    private fun card(v: View) = FrameLayout(this).apply {
        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(Color.WHITE)
            setStroke(dp(1), INK, dp(6).toFloat(), dp(4).toFloat()) }
        setPadding(dp(14), dp(12), dp(14), dp(12)); addView(v)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(6), 0, dp(6)) }
    }

    private fun fmt(v: Float) = if (v % 1f == 0f) v.toInt().toString() else v.toString()

    private fun num(label: String, value: Float, cb: (Float) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply { text = label; textSize = 11f })
        addView(EditText(context).apply {
            setText(fmt(value)); setSelectAllOnFocus(true)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            onText { it.toFloatOrNull()?.let(cb) }
        })
    }

    private fun text(label: String, value: String, multiline: Boolean = false, cb: (String) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply { text = label; textSize = 11f })
        addView(EditText(context).apply {
            setText(value)
            if (multiline) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            onText(cb)
        })
    }

    private fun check(label: String, value: Boolean, cb: (Boolean) -> Unit) = CheckBox(this).apply {
        text = label; isChecked = value; setOnCheckedChangeListener { _, b -> cb(b) }
    }

    /**
     * Precise slider: drag for coarse, − / + for one step. Changes are applied 120 ms after the last move,
     * so the label is re-filtered once instead of on every pixel of the drag.
     */
    private fun slider(label: String, value: Float, min: Float, max: Float, step: Float, cb: (Float) -> Unit): View {
        val steps = ((max - min) / step).toInt()
        var cur = value.coerceIn(min, max)
        val handler = android.os.Handler(mainLooper)
        val commit = Runnable { cb(cur) }
        fun show(v: Float) = if (step < 1f) "%.2f".format(v) else v.toInt().toString()
        val valueText = TextView(this).apply { text = show(cur); typeface = Typeface.MONOSPACE; setTextColor(INK) }
        val bar = SeekBar(this).apply { this.max = steps; progress = ((cur - min) / step).toInt() }
        fun set(v: Float, fromBar: Boolean) {
            cur = (Math.round((v.coerceIn(min, max) - min) / step) * step + min).coerceIn(min, max)
            valueText.text = show(cur); if (!fromBar) bar.progress = ((cur - min) / step).toInt()
            handler.removeCallbacks(commit); handler.postDelayed(commit, 120)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, user: Boolean) { if (user) set(min + p * step, true) }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        fun stepBtn(t: String, d: Float) = TextView(this).apply { text = t; textSize = 20f; setTextColor(INK); gravity = Gravity.CENTER
            minWidth = dp(40); background = ripple(); setOnClickListener { set(cur + d, false) } }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, 0)
            addView(LinearLayout(context).apply {
                addView(TextView(context).apply { text = label; textSize = 12f; setTextColor(MUTED) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(valueText) })
            addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL
                addView(stepBtn("−", -step)); addView(bar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); addView(stepBtn("+", step)) })
        }
    }

    private fun <T> spinner(items: List<T>, value: T, cb: (T) -> Unit) = Spinner(this).apply {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(items.indexOf(value))
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (items[pos] != value) cb(items[pos]) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun EditText.onText(cb: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { cb(s.toString()) }
    })

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

object SampleTemplates {
    /**
     * Test sheet for the whole 100 x 150 mm area: border on the very edge, a second border 2 mm in,
     * millimetre rulers on all four edges (numbers every 10 mm), a 10 mm grid and a centre cross.
     * Print it and read on the rulers how many mm are cut off or shifted on each side.
     */
    val calibration100x150: LabelTemplate by lazy {
        val w = 100f; val h = 150f; val line = 0.25f
        val e = mutableListOf<Element>()
        fun hLine(x: Float, y: Float, len: Float, t: Float = line) { e += Element.Rect(x, y, len, t, fill = true) }
        fun vLine(x: Float, y: Float, len: Float, t: Float = line) { e += Element.Rect(x, y, t, len, fill = true) }
        val pad = 10f   // printable "safe" area starts here
        // OUTER AREA (0..10 mm from each edge): tiny lines only
        e += Element.Rect(0f, 0f, w, h, strokeMm = 0.12f)                       // hairline on the very edge
        e += Element.Rect(5f, 5f, w - 10f, h - 10f, strokeMm = 0.12f)          // hairline 5 mm in
        for (i in 0..w.toInt()) { val l = if (i % 10 == 0) 4f else if (i % 5 == 0) 2.5f else 1.2f
            vLine(i.toFloat(), 0f, l, 0.12f); vLine(i.toFloat(), h - l, l, 0.12f) }
        for (i in 0..h.toInt()) { val l = if (i % 10 == 0) 4f else if (i % 5 == 0) 2.5f else 1.2f
            hLine(0f, i.toFloat(), l, 0.12f); hLine(w - l, i.toFloat(), l, 0.12f) }
        for (i in 10..90 step 10) e += Element.Text(i - 3f, 6f, 6f, 3f, "$i", 5f, align = Align.CENTER)
        for (i in 20..130 step 10) e += Element.Text(5.5f, i - 1f, 5f, 3f, "$i", 5f)
        // PADDING: bold frame at 10 mm
        e += Element.Rect(pad, pad, w - 2 * pad, h - 2 * pad, strokeMm = 0.8f)
        // INSIDE: real label data
        e += Element.Text(14f, 14f, 72f, 9f, "{{name}}", 16f, bold = true)
        e += Element.Text(14f, 24f, 72f, 18f, "{{address}}", 10f)
        e += Element.Text(14f, 44f, 72f, 6f, "Order {{order}}", 11f)
        hLine(14f, 52f, 72f, 0.5f)
        e += Element.Barcode(14f, 56f, 72f, 24f, "{{order}}", BarcodeType.CODE128, showText = true)
        e += Element.Barcode(14f, 86f, 30f, 30f, "https://example.org/o/{{order}}", BarcodeType.QR)
        e += Element.Barcode(56f, 86f, 30f, 30f, "{{order}}", BarcodeType.AZTEC)
        hLine(w / 2 - 4f, h / 2, 8f, 0.2f); vLine(w / 2, h / 2 - 4f, 8f, 0.2f)  // small centre cross
        e += Element.Text(14f, 122f, 72f, 5f, "TOP edge = ruler 0. Pad 10 mm, hairline 5 mm", 7f, align = Align.CENTER)
        e += Element.Text(14f, 128f, 72f, 5f, "100 x 150 mm calibration", 7f, align = Align.CENTER)
        LabelTemplate(name = "TEST page 100 × 150 (calibration)", pageWidthMm = w, pageHeightMm = h, elements = e,
            fields = listOf(Field("name", "Recipient", "John Doe"), Field("address", "Address", "Main street 1\n12345 City"), Field("order", "Order #", "100001", numeric = true)))
    }

    val shipping100x150 = LabelTemplate(
        name = "Shipping 100 × 150", pageWidthMm = 100f, pageHeightMm = 150f,
        fields = listOf(Field("name", "Recipient", "John Doe"), Field("address", "Address", "Address"), Field("order", "Order #", "100001", numeric = true)),
        elements = listOf(
            Element.Text(5f, 6f, 90f, 12f, "{{name}}", 18f, bold = true),
            Element.Text(5f, 22f, 90f, 26f, "{{address}}", 12f),
            Element.Text(5f, 54f, 90f, 10f, "Order {{order}}", 12f),
            Element.Barcode(5f, 70f, 90f, 28f, "{{order}}", BarcodeType.CODE128, showText = true),
            Element.Barcode(32f, 108f, 36f, 36f, "{{order}}", BarcodeType.QR)
        )
    )
    val qr100x150 = LabelTemplate(
        name = "QR 100 × 150", pageWidthMm = 100f, pageHeightMm = 150f,
        fields = listOf(Field("title", "Title", "Label"), Field("data", "QR data", "https://example.org")),
        elements = listOf(Element.Text(5f, 10f, 90f, 15f, "{{title}}", 18f, bold = true, align = Align.CENTER),
            Element.Barcode(15f, 35f, 70f, 70f, "{{data}}", BarcodeType.QR),
            Element.Text(5f, 115f, 90f, 20f, "{{data}}", 10f, align = Align.CENTER))
    )
    /** 2x4 grid of 99x67mm labels; user types only order number + name. */
    val shippingLabel = LabelTemplate(
        name = "Shipping 2x4",
        grid = Grid(cols = 2, rows = 4, labelWidthMm = 99f, labelHeightMm = 67f, marginLeftMm = 5f, marginTopMm = 15f, gapXMm = 2f),
        fields = listOf(Field("order", "Order #", "100001", numeric = true), Field("name", "Recipient", "John Doe")),
        elements = listOf(
            Element.Rect(1f, 1f, 97f, 65f),
            Element.Text(4f, 4f, 60f, 10f, "{{name}}", 14f, bold = true),
            Element.Text(4f, 14f, 60f, 8f, "Order {{order}}", 11f),
            Element.Barcode(4f, 30f, 60f, 30f, "{{order}}", BarcodeType.CODE128, showText = true),
            Element.Barcode(70f, 6f, 25f, 25f, "https://example.org/o/{{order}}", BarcodeType.QR),
            Element.Barcode(70f, 36f, 25f, 25f, "{{order}}", BarcodeType.AZTEC),
        ),
    )
}

/** Built-in layouts start protected; saved templates retain their own lock settings. */
private fun LabelTemplate.lockLayout() = copy(elements = elements.map { it.withLocked(true) })
